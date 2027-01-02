"""The terminal's own checks on this machine: python3 dene.py <program>"""
import os, subprocess, sys, tempfile, threading, time

home = tempfile.mkdtemp()
p = subprocess.Popen([sys.argv[1], home], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, bufsize=1, env={"SECRET": "sk-gizli"})
answers, ready, number = {}, threading.Condition(), 0


def listen():
    for line in p.stdout:
        i, *rest = line.rstrip("\n").split("\t", 4)
        with ready:
            answers[i] = (rest[0], int(rest[1]), int(rest[2]), rest[3].replace("\\n", "\n"))
            ready.notify_all()


threading.Thread(target=listen, daemon=True).start()


def send(verb, a="", b=""):
    global number
    number += 1
    p.stdin.write(f"{number}\t{verb}\t{a}\t" + b.replace("\\", "\\\\").replace("\n", "\\n") + "\n")
    p.stdin.flush()
    return str(number)


def wait(i):
    with ready:
        assert ready.wait_for(lambda: i in answers, 15), "no answer"
        return answers.pop(i)


def ask(*a):
    return wait(send(*a))


def run(command, ms=5000, folder=""):
    return ask("run", ms, f"{folder}\n{command}")


def check(name, ok, about=""):
    print("GEÇTİ" if ok else "KALDI", name, about)
    if not ok:
        sys.exit(1)


check("boru", run("echo merhaba | tr a-z A-Z") [3] == "MERHABA\n")
check("çıkış kodu", run("exit 3")[1] == 3)
check("anahtar kabuğa geçmez", "gizli" not in run("env")[3])
r = run("seq 1 200000")
check("uzun çıktı kısalır, tamamı dosyada", len(r[3]) < 16500 and r[2] > 1e6, f"{r[2]} -> {len(r[3])}")
slow = send("run", 3000, "\nsleep 1; echo yavaş")
t = time.time()
run("true")
check("yavaş iş ötekini bekletmez", time.time() - t < 0.5 and wait(slow)[3] == "yavaş\n")
r = run("sleep 98765 & sleep 98765", 100)
n = r[0].split(":")[1]
check("uzun iş arkada sürer", r[0].startswith("running"))
ask("stop", n)
left = [x for x in subprocess.run(["ps", "-eo", "args"], capture_output=True, text=True).stdout.splitlines() if x.startswith("sleep 98765")]
check("durunca torunları da ölür", not left, left)
n = run("read x; echo aldım:$x", 50)[0].split(":")[1]
check("yazı gider", "aldım:evet" in ask("write", n, "evet\n")[3])
os.mkdir(home + "/a b")
check("klasör", run("pwd", folder="a b")[3].endswith("/a b\n") and run("true", folder="..")[0] == "refused" and run("true", folder="/etc")[0] == "refused")
for _ in range(4):
    run("sleep 20", 10)
check("en çok dört iş", run("true")[0] == "refused")
rss = [x for x in open(f"/proc/{p.pid}/status") if x.startswith("VmRSS")][0].split()[1]
kids = open(f"/proc/{p.pid}/task/{p.pid}/children").read().split()
p.stdin.close()
p.wait(10)
check("kapanınca hepsi kapanır", not any(os.path.exists(f"/proc/{k}") for k in kids), f"bellek {rss} KB")
