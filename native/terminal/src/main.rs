//! The terminal only the model uses. There is no window and no emulator: Kotlin asks in lines, and the phone's own
//! `/system/bin/sh` does the work. Whether a command may run was decided before it comes here.
//!
//! in:  id \t verb \t a \t b     run <ms> <folder>\n<command> | read <n> | write <n> <text> | stop <n>
//! out: id \t state \t code \t bytes \t text      state: done, running:<n>, refused, error
use std::{
    collections::HashMap,
    fs::File,
    io::{BufRead, Read, Seek, SeekFrom, Write},
    os::unix::process::CommandExt,
    path::{Path, PathBuf},
    process::{Child, Command, Stdio},
    sync::{atomic::{AtomicU32, Ordering}, Mutex, OnceLock},
    thread::{sleep, spawn},
    time::{Duration, Instant},
};

const HEAD: usize = 6_000;
const TAIL: usize = 10_000;
const MOST: usize = 16;
const PEEK: u64 = 8_000;
const FILE_MOST: u64 = 64 << 20;

#[repr(C)]
struct Limit { now: u64, most: u64 }
extern "C" {
    fn setsid() -> i32;
    fn kill(process: i32, signal: i32) -> i32;
    fn setrlimit(what: i32, limit: *const Limit) -> i32;
}
const TERM: i32 = 15;
const KILL: i32 = 9;
const FILE_SIZE: i32 = 1;
const CORE: i32 = 4;

struct Job { child: Child, log: PathBuf, seen: u64 }

fn jobs() -> &'static Mutex<HashMap<u32, Job>> {
    static JOBS: OnceLock<Mutex<HashMap<u32, Job>>> = OnceLock::new();
    JOBS.get_or_init(Default::default)
}
static NEXT: AtomicU32 = AtomicU32::new(1);

fn escaped(s: &str) -> String { s.replace('\\', "\\\\").replace('\n', "\\n").replace('\t', "\\t").replace('\r', "") }
fn plain(s: &str) -> String {
    let mut out = String::new();
    let mut c = s.chars();
    while let Some(x) = c.next() {
        if x != '\\' { out.push(x); continue }
        match c.next() { Some('n') => out.push('\n'), Some('t') => out.push('\t'), Some(y) => out.push(y), None => {} }
    }
    out
}

/// What was written since `from`. Of a long text only the beginning and the end go to the model; all of it is in the file.
fn written(log: &Path, from: u64) -> (u64, String) {
    let Ok(mut f) = File::open(log) else { return (from, String::new()) };
    let end = f.metadata().map(|m| m.len()).unwrap_or(0);
    let many = end.saturating_sub(from) as usize;
    let mut last = vec![];
    if many <= HEAD + TAIL {
        let _ = f.seek(SeekFrom::Start(from)).and_then(|_| f.read_to_end(&mut last));
        return (end, String::from_utf8_lossy(&last).into());
    }
    let mut first = vec![0; HEAD];
    let _ = f.seek(SeekFrom::Start(from)).and_then(|_| f.read_exact(&mut first));
    let _ = f.seek(SeekFrom::Start(end - TAIL as u64)).and_then(|_| f.read_to_end(&mut last));
    let left = many - HEAD - TAIL;
    (end, format!("{}\n[... {left} bytes left out, all of it is in {} ...]\n{}", String::from_utf8_lossy(&first), log.display(), String::from_utf8_lossy(&last)))
}

fn start(command: &str, folder: &Path, log: &Path, home: &Path) -> std::io::Result<Child> {
    let out = File::create(log)?;
    let err = out.try_clone()?;
    let phone = Path::new("/system/bin/sh");
    let mut c = Command::new(if phone.exists() { phone } else { Path::new("/bin/sh") });
    // Nothing of the app's own surroundings goes along, so no key can be read from there.
    c.arg("-c").arg(command).current_dir(folder).env_clear().env("PATH", "/system/bin:/system/xbin:/usr/bin:/bin").env("HOME", home)
        .env("TMPDIR", home.join(".terminal")).env("TERM", "dumb").stdin(Stdio::piped()).stdout(out).stderr(err);
    unsafe {
        c.pre_exec(|| {
            setsid();
            setrlimit(FILE_SIZE, &Limit { now: FILE_MOST, most: FILE_MOST });
            setrlimit(CORE, &Limit { now: 0, most: 0 });
            Ok(())
        });
    }
    c.spawn()
}

/// The whole family goes, not only the shell.
fn stop(c: &mut Child) {
    let family = -(c.id() as i32);
    unsafe { kill(family, TERM) };
    for _ in 0..20 {
        if let Ok(Some(_)) = c.try_wait() { break }
        sleep(Duration::from_millis(10));
    }
    unsafe { kill(family, KILL) };
    let _ = c.wait();
}

struct Answer { state: String, code: i32, bytes: u64, text: String }
fn answer(state: &str, code: i32, bytes: u64, text: String) -> Answer { Answer { state: state.into(), code, bytes, text } }

fn run(home: &Path, wait: u64, what: &str) -> Answer {
    let (folder, command) = what.split_once('\n').unwrap_or(("", what));
    let folder = match std::fs::canonicalize(home.join(folder)) {
        Ok(f) if f.starts_with(home) && f.is_dir() => f,
        _ => return answer("refused", 1, 0, "that folder is outside the workspace or not there".into()),
    };
    let n = NEXT.fetch_add(1, Ordering::Relaxed);
    let log = home.join(".terminal").join(format!("{n}.log"));
    {
        let mut all = jobs().lock().unwrap();
        if all.values_mut().map(|x| matches!(x.child.try_wait(), Ok(None)) as usize).sum::<usize>() >= MOST {
            return answer("refused", 1, 0, format!("{MOST} commands already run; stop one first"));
        }
        match start(command, &folder, &log, home) {
            Ok(child) => { all.insert(n, Job { child, log, seen: 0 }); }
            Err(e) => return answer("error", 127, 0, e.to_string()),
        }
    }
    let since = Instant::now();
    let mut nap = 1;
    let mut code = None;
    while since.elapsed() < Duration::from_millis(wait) {
        if let Some(x) = jobs().lock().unwrap().get_mut(&n) {
            if let Ok(Some(s)) = x.child.try_wait() { code = Some(s.code().unwrap_or(-1)); break }
        } else { break }
        sleep(Duration::from_millis(nap));
        nap = (nap * 2).min(25);
    }
    look(n, code)
}

/// What a command wrote since the last look; one that has ended is forgotten.
fn look(n: u32, ended: Option<i32>) -> Answer {
    let mut all = jobs().lock().unwrap();
    let Some(x) = all.get_mut(&n) else { return answer("error", 1, 0, "no such command".into()) };
    let code = ended.or_else(|| x.child.try_wait().ok().flatten().map(|s| s.code().unwrap_or(-1)));
    let (end, text) = written(&x.log, x.seen);
    x.seen = end;
    match code {
        Some(code) => {
            unsafe { kill(-(x.child.id() as i32), KILL) };
            all.remove(&n);
            answer("done", code, end, text)
        }
        None => answer(&format!("running:{n}"), 0, end, text),
    }
}

/// The last of what a command wrote; nothing is marked as seen and nothing is forgotten.
fn peek(n: u32) -> Answer {
    let mut all = jobs().lock().unwrap();
    let Some(x) = all.get_mut(&n) else { return answer("error", 1, 0, "no such command".into()) };
    let size = std::fs::metadata(&x.log).map(|m| m.len()).unwrap_or(0);
    let (end, text) = written(&x.log, size.saturating_sub(PEEK));
    match x.child.try_wait().ok().flatten() {
        Some(s) => answer("done", s.code().unwrap_or(-1), end, text),
        None => answer(&format!("running:{n}"), 0, end, text),
    }
}

fn done(home: &Path, verb: &str, a: &str, b: &str) -> Answer {
    let number = a.parse().unwrap_or(0u64);
    let n = number as u32;
    match verb {
        "run" => run(home, number, b),
        "read" => look(n, None),
        "peek" => peek(n),
        "write" => {
            if let Some(i) = jobs().lock().unwrap().get_mut(&n).and_then(|x| x.child.stdin.as_mut()) { let _ = i.write_all(b.as_bytes()).and_then(|_| i.flush()); }
            sleep(Duration::from_millis(80));
            look(n, None)
        }
        "stop" => {
            if let Some(x) = jobs().lock().unwrap().get_mut(&n) { stop(&mut x.child) }
            look(n, None)
        }
        _ => answer("error", 1, 0, "unknown".into()),
    }
}

fn main() {
    let Some(home) = std::env::args().nth(1).and_then(|h| std::fs::canonicalize(h).ok()) else { std::process::exit(2) };
    let logs = home.join(".terminal");
    // Of the last time nothing is needed.
    let _ = std::fs::remove_dir_all(&logs);
    let _ = std::fs::create_dir_all(&logs);
    for line in std::io::stdin().lock().lines() {
        let Ok(line) = line else { break };
        let mut p = line.splitn(4, '\t').map(plain);
        let mut next = || p.next().unwrap_or_default();
        let (id, verb, a, b) = (next(), next(), next(), next());
        let home = home.clone();
        // One slow command holds up no other.
        spawn(move || {
            let x = done(&home, &verb, &a, &b);
            let line = format!("{id}\t{}\t{}\t{}\t{}\n", x.state, x.code, x.bytes, escaped(&x.text));
            let mut out = std::io::stdout().lock();
            let _ = out.write_all(line.as_bytes()).and_then(|_| out.flush());
        });
    }
    for (_, mut x) in jobs().lock().unwrap().drain() { stop(&mut x.child) }
}
