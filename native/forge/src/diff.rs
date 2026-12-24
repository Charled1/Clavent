//! Unified-diff helpers for self-coding (ADR-0056 B3).
//!
//! Three pure operations over (path, content) targets:
//! - [diff_texts]: unified diff of two texts (LCS, 3 context lines)
//! - [apply_unified_diff]: parse a patch and apply it, verifying every
//!   context/deletion line against the current content
//! - [check_unified_diff]: the same application as a dry run, reported per file

use crate::image_ops::ForgeError;

fn invalid(message: String) -> ForgeError {
    ForgeError::InvalidArgument(message)
}

#[derive(Debug)]
pub struct DiffTargetData {
    pub path: String,
    pub content: String,
}

#[derive(Debug)]
pub struct DiffApplyData {
    pub files: Vec<DiffTargetData>,
    pub deleted: Vec<String>,
}

fn split_lines(text: &str) -> (Vec<String>, bool) {
    if text.is_empty() {
        return (Vec::new(), false);
    }
    let ends_with_newline = text.ends_with('\n');
    let mut lines: Vec<String> = text.lines().map(str::to_string).collect();
    if lines.is_empty() {
        lines.push(String::new());
    }
    (lines, ends_with_newline)
}

fn join_lines(
    lines: &[String],
    ends_with_newline: bool,
) -> String {
    if lines.is_empty() {
        return String::new();
    }
    let mut out = lines.join("\n");
    if ends_with_newline {
        out.push('\n');
    }
    out
}

// --------------------------------------------------------------- generation

#[derive(Clone, Copy, PartialEq)]
enum Op {
    Equal,
    Delete,
    Insert,
}

pub fn diff_texts(
    old: &str,
    new: &str,
    old_label: &str,
    new_label: &str,
) -> Result<String, ForgeError> {
    let (old_lines, old_nl) = split_lines(old);
    let (new_lines, new_nl) = split_lines(new);
    if old_lines == new_lines && old_nl == new_nl {
        return Ok(String::new());
    }
    let cells = old_lines
        .len()
        .checked_mul(new_lines.len())
        .ok_or_else(|| invalid("files are too large to diff".to_string()))?;
    if cells > 4_000_000 {
        return Err(invalid("files are too large to diff (keep both under ~2000 lines)".to_string()));
    }
    // LCS table over line suffixes.
    let (n, m) = (old_lines.len(), new_lines.len());
    let mut table = vec![vec![0u32; m + 1]; n + 1];
    for i in (0..n).rev() {
        for j in (0..m).rev() {
            table[i][j] = if old_lines[i] == new_lines[j] {
                table[i + 1][j + 1] + 1
            } else {
                table[i + 1][j].max(table[i][j + 1])
            };
        }
    }
    let mut ops: Vec<Op> = Vec::with_capacity(n + m);
    let (mut i, mut j) = (0usize, 0usize);
    while i < n && j < m {
        if old_lines[i] == new_lines[j] {
            ops.push(Op::Equal);
            i += 1;
            j += 1;
        } else if table[i + 1][j] >= table[i][j + 1] {
            ops.push(Op::Delete);
            i += 1;
        } else {
            ops.push(Op::Insert);
            j += 1;
        }
    }
    while i < n {
        ops.push(Op::Delete);
        i += 1;
    }
    while j < m {
        ops.push(Op::Insert);
        j += 1;
    }

    // Group changes into hunks with 3 lines of context.
    const CONTEXT: usize = 3;
    let change_positions: Vec<usize> = ops
        .iter()
        .enumerate()
        .filter(|(_, op)| **op != Op::Equal)
        .map(|(index, _)| index)
        .collect();
    if change_positions.is_empty() {
        return Ok(String::new());
    }
    let mut hunks: Vec<(usize, usize)> = Vec::new(); // (op range start, end exclusive)
    let mut start = change_positions[0].saturating_sub(CONTEXT);
    let mut end = (change_positions[0] + CONTEXT + 1).min(ops.len());
    for &pos in &change_positions[1..] {
        let next_end = (pos + CONTEXT + 1).min(ops.len());
        if pos.saturating_sub(CONTEXT) > end {
            hunks.push((start, end));
            start = pos.saturating_sub(CONTEXT);
        }
        end = next_end;
    }
    hunks.push((start, end));

    // Prefix counts of old/new lines consumed before each op index.
    let mut old_before = vec![0usize; ops.len() + 1];
    let mut new_before = vec![0usize; ops.len() + 1];
    for (index, op) in ops.iter().enumerate() {
        old_before[index + 1] = old_before[index] + if *op == Op::Insert { 0 } else { 1 };
        new_before[index + 1] = new_before[index] + if *op == Op::Delete { 0 } else { 1 };
    }

    let mut out = String::new();
    out.push_str(&format!("--- {old_label}\n+++ {new_label}\n"));
    for &(hunk_start, hunk_end) in &hunks {
        let old_count = old_before[hunk_end] - old_before[hunk_start];
        let new_count = new_before[hunk_end] - new_before[hunk_start];
        let old_start = if old_count == 0 { old_before[hunk_start] } else { old_before[hunk_start] + 1 };
        let new_start = if new_count == 0 { new_before[hunk_start] } else { new_before[hunk_start] + 1 };
        out.push_str(&format!("@@ -{old_start},{old_count} +{new_start},{new_count} @@\n"));
        let (mut oi, mut ni) = (old_before[hunk_start], new_before[hunk_start]);
        for op in &ops[hunk_start..hunk_end] {
            match op {
                Op::Equal => {
                    out.push(' ');
                    out.push_str(&old_lines[oi]);
                    out.push('\n');
                    if (oi + 1 == n && !old_nl) || (ni + 1 == m && !new_nl) {
                        out.push_str("\\ No newline at end of file\n");
                    }
                    oi += 1;
                    ni += 1;
                }
                Op::Delete => {
                    out.push('-');
                    out.push_str(&old_lines[oi]);
                    out.push('\n');
                    if oi + 1 == n && !old_nl {
                        out.push_str("\\ No newline at end of file\n");
                    }
                    oi += 1;
                }
                Op::Insert => {
                    out.push('+');
                    out.push_str(&new_lines[ni]);
                    out.push('\n');
                    if ni + 1 == m && !new_nl {
                        out.push_str("\\ No newline at end of file\n");
                    }
                    ni += 1;
                }
            }
        }
    }
    Ok(out)
}

// ------------------------------------------------------------------- parsing

struct HunkLine {
    kind: u8, // b' ', b'-', b'+'
    text: String,
    no_newline_after: bool,
}

struct Hunk {
    old_start: i64,
    old_count: i64,
    new_start: i64,
    new_count: i64,
    lines: Vec<HunkLine>,
}

struct FilePatch {
    old_path: String,
    new_path: String,
    hunks: Vec<Hunk>,
}

fn header_path(line: &str) -> String {
    let rest = line[4..].trim_end();
    let path = rest.split('\t').next().unwrap_or(rest).trim();
    path.to_string()
}

fn parse_hunk_header(line: &str) -> Result<(i64, i64, i64, i64), ForgeError> {
    let bad = || invalid(format!("malformed hunk header: {line}"));
    let inner = line
        .strip_prefix("@@ -")
        .and_then(|s| s.split(" @@").next())
        .ok_or_else(bad)?;
    let (old_part, new_part) = inner.split_once(" +").ok_or_else(bad)?;
    let parse_range = |part: &str| -> Result<(i64, i64), ForgeError> {
        match part.split_once(',') {
            Some((start, count)) => Ok((
                start.parse().map_err(|_| bad())?,
                count.parse().map_err(|_| bad())?,
            )),
            None => Ok((part.parse().map_err(|_| bad())?, 1)),
        }
    };
    let (old_start, old_count) = parse_range(old_part)?;
    let (new_start, new_count) = parse_range(new_part)?;
    Ok((old_start, old_count, new_start, new_count))
}

fn parse_patch(patch: &str) -> Result<Vec<FilePatch>, ForgeError> {
    let mut files: Vec<FilePatch> = Vec::new();
    let mut lines = patch.lines().peekable();
    while let Some(line) = lines.next() {
        if let Some(old_path) = line.strip_prefix("--- ") {
            let _ = old_path;
            let new_line = lines.next().ok_or_else(|| invalid("patch ends after a '---' header".to_string()))?;
            let _new_path = new_line
                .strip_prefix("+++ ")
                .ok_or_else(|| invalid(format!("expected '+++' after '---', got: {new_line}")))?;
            files.push(FilePatch {
                old_path: header_path(line),
                new_path: header_path(new_line),
                hunks: Vec::new(),
            });
            continue;
        }
        if line.starts_with("@@ ") {
            let current = files
                .last_mut()
                .ok_or_else(|| invalid("hunk header outside a file patch".to_string()))?;
            let (old_start, old_count, new_start, new_count) = parse_hunk_header(line)?;
            let mut hunk = Hunk {
                old_start,
                old_count,
                new_start,
                new_count,
                lines: Vec::new(),
            };
            while let Some(next) = lines.peek() {
                let first = next.chars().next().unwrap_or(' ');
                if first == '\\' {
                    if let Some(last) = hunk.lines.last_mut() {
                        last.no_newline_after = true;
                    }
                    lines.next();
                    continue;
                }
                if !matches!(first, ' ' | '-' | '+') {
                    break;
                }
                let text = lines.next().expect("peeked line exists")[1..].to_string();
                hunk.lines.push(HunkLine {
                    kind: first as u8,
                    text,
                    no_newline_after: false,
                });
            }
            current.hunks.push(hunk);
        }
    }
    if files.is_empty() {
        return Err(invalid("the patch contains no file headers".to_string()));
    }
    Ok(files)
}

fn normalized_target(path: &str) -> &str {
    path.strip_prefix("a/").or_else(|| path.strip_prefix("b/")).unwrap_or(path)
}

// ------------------------------------------------------------------ applying

fn apply_one(
    target_path: &str,
    old_content: &str,
    patch: &FilePatch,
) -> Result<DiffTargetData, ForgeError> {
    let (old_lines, old_nl) = split_lines(old_content);
    let mut result: Vec<String> = Vec::new();
    let mut pos = 0usize; // index into old_lines
    let mut new_ends_with_newline = true;
    for hunk in &patch.hunks {
        let expected_old = hunk.lines.iter().filter(|l| l.kind == b' ' || l.kind == b'-').count() as i64;
        let expected_new = hunk.lines.iter().filter(|l| l.kind == b' ' || l.kind == b'+').count() as i64;
        if expected_old != hunk.old_count || expected_new != hunk.new_count {
            return Err(invalid(format!(
                "hunk header counts mismatch in {target_path} at line {}: header -{},{} +{},{} but body has -{} +{}",
                hunk.old_start, hunk.old_start, hunk.old_count, hunk.new_start, hunk.new_count, expected_old, expected_new
            )));
        }
        let hunk_index = if hunk.old_count == 0 {
            hunk.old_start as usize
        } else {
            (hunk.old_start - 1).max(0) as usize
        };
        if hunk_index < pos || hunk_index > old_lines.len() {
            return Err(invalid(format!(
                "hunk starts out of order in {target_path} at line {}",
                hunk.old_start
            )));
        }
        while pos < hunk_index {
            result.push(old_lines[pos].clone());
            pos += 1;
        }
        for line in &hunk.lines {
            match line.kind {
                b' ' | b'-' => {
                    let found = old_lines.get(pos);
                    if found != Some(&line.text) {
                        return Err(invalid(format!(
                            "context mismatch in {target_path} at line {}: expected '{}' but found '{}'",
                            pos + 1,
                            line.text.chars().take(60).collect::<String>(),
                            found.map(|s| s.chars().take(60).collect::<String>()).unwrap_or_else(|| "<end of file>".to_string())
                        )));
                    }
                    if line.kind == b' ' {
                        result.push(line.text.clone());
                        new_ends_with_newline = !line.no_newline_after;
                    }
                    pos += 1;
                }
                b'+' => {
                    result.push(line.text.clone());
                    new_ends_with_newline = !line.no_newline_after;
                }
                _ => unreachable!("parser only produces space, minus and plus lines"),
            }
        }
    }
    while pos < old_lines.len() {
        result.push(old_lines[pos].clone());
        pos += 1;
    }
    // A patch that touches the last line decides the trailing newline itself;
    // otherwise the old file's ending is preserved.
    let touches_end = patch.hunks.last().map(|h| {
        h.lines.iter().any(|l| l.no_newline_after)
            || (h.old_start + h.old_count) as usize >= old_lines.len()
    }).unwrap_or(false);
    if !touches_end {
        new_ends_with_newline = old_nl;
    }
    Ok(DiffTargetData {
        path: target_path.to_string(),
        content: join_lines(&result, new_ends_with_newline && !result.is_empty()),
    })
}

pub fn apply_unified_diff(
    targets: &[DiffTargetData],
    patch: &str,
) -> Result<DiffApplyData, ForgeError> {
    let patches = parse_patch(patch)?;
    let mut files: Vec<DiffTargetData> = Vec::new();
    let mut deleted: Vec<String> = Vec::new();
    for file_patch in &patches {
        let is_delete = file_patch.new_path == "/dev/null";
        let is_create = file_patch.old_path == "/dev/null";
        let target_path = normalized_target(if is_delete { &file_patch.old_path } else { &file_patch.new_path }).to_string();
        if target_path.is_empty() || target_path == "/dev/null" {
            return Err(invalid("patch has an empty target path".to_string()));
        }
        let old_content = targets
            .iter()
            .find(|t| t.path == target_path)
            .map(|t| t.content.as_str())
            .unwrap_or("");
        if is_create && !old_content.is_empty() {
            return Err(invalid(format!("patch creates {target_path} but the file already has content")));
        }
        let applied = apply_one(&target_path, old_content, file_patch)?;
        if is_delete {
            deleted.push(target_path);
        } else {
            files.push(applied);
        }
    }
    Ok(DiffApplyData { files, deleted })
}

pub fn check_unified_diff(
    targets: &[DiffTargetData],
    patch: &str,
) -> Result<String, ForgeError> {
    let patches = parse_patch(patch)?;
    let mut report = String::new();
    for file_patch in &patches {
        let is_delete = file_patch.new_path == "/dev/null";
        let target_path = normalized_target(if is_delete { &file_patch.old_path } else { &file_patch.new_path }).to_string();
        let old_content = targets
            .iter()
            .find(|t| t.path == target_path)
            .map(|t| t.content.as_str())
            .unwrap_or("");
        match apply_one(&target_path, old_content, file_patch) {
            Ok(_) => report.push_str(&format!(
                "{target_path}: OK ({} hunks)\n",
                file_patch.hunks.len()
            )),
            Err(e) => report.push_str(&format!("{target_path}: FAIL ({e})\n")),
        }
    }
    Ok(report.trim_end().to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn targets(pairs: &[(&str, &str)]) -> Vec<DiffTargetData> {
        pairs
            .iter()
            .map(|(path, content)| DiffTargetData {
                path: path.to_string(),
                content: content.to_string(),
            })
            .collect()
    }

    #[test]
    fn identical_texts_produce_empty_diff() {
        let diff = diff_texts("a\nb\n", "a\nb\n", "a.txt", "a.txt").expect("diff");
        assert!(diff.is_empty());
    }

    #[test]
    fn generated_diff_applies_back() {
        let old = "one\ntwo\nthree\nfour\nfive\nsix\nseven\n";
        let new = "one\ntwo\nTHREE\nfour\nfive\nsix\nseven\neight\n";
        let diff = diff_texts(old, new, "a.txt", "a.txt").expect("diff");
        assert!(diff.contains("--- a.txt"), "{diff}");
        assert!(diff.contains("-three"), "{diff}");
        assert!(diff.contains("+THREE"), "{diff}");
        let applied = apply_unified_diff(&targets(&[("a.txt", old)]), &diff).expect("apply");
        assert_eq!(applied.files[0].content, new);
        assert!(applied.deleted.is_empty());
    }

    #[test]
    fn check_reports_ok_and_mismatch() {
        let patch = "--- a/f.txt\n+++ b/f.txt\n@@ -1,2 +1,2 @@\n a\n-b\n+c\n";
        let ok = check_unified_diff(&targets(&[("f.txt", "a\nb\n")]), patch).expect("check");
        assert!(ok.contains("OK"), "{ok}");
        let fail = check_unified_diff(&targets(&[("f.txt", "a\nX\n")]), patch).expect("check");
        assert!(fail.contains("context mismatch"), "{fail}");
    }

    #[test]
    fn context_mismatch_is_an_error() {
        let patch = "--- a/f.txt\n+++ b/f.txt\n@@ -1,2 +1,2 @@\n a\n-b\n+c\n";
        let err = apply_unified_diff(&targets(&[("f.txt", "a\nX\n")]), patch).expect_err("mismatch");
        assert!(matches!(err, ForgeError::InvalidArgument(_)), "{err:?}");
    }

    #[test]
    fn create_and_delete_files() {
        let create = "--- /dev/null\n+++ b/new.txt\n@@ -0,0 +1,2 @@\n+hello\n+world\n";
        let applied = apply_unified_diff(&targets(&[]), create).expect("create");
        assert_eq!(applied.files[0].path, "new.txt");
        assert_eq!(applied.files[0].content, "hello\nworld\n");

        let delete = "--- a/old.txt\n+++ /dev/null\n@@ -1,1 +0,0 @@\n-bye\n";
        let applied = apply_unified_diff(&targets(&[("old.txt", "bye\n")]), delete).expect("delete");
        assert!(applied.files.is_empty());
        assert_eq!(applied.deleted, vec!["old.txt".to_string()]);
    }

    #[test]
    fn hunk_count_mismatch_is_an_error() {
        let patch = "--- a/f.txt\n+++ b/f.txt\n@@ -1,5 +1,5 @@\n a\n-b\n+c\n";
        let err = apply_unified_diff(&targets(&[("f.txt", "a\nb\n")]), patch).expect_err("count");
        assert!(matches!(err, ForgeError::InvalidArgument(_)), "{err:?}");
    }

    #[test]
    fn no_trailing_newline_roundtrip() {
        let diff = diff_texts("a\nb", "a\nc", "f.txt", "f.txt").expect("diff");
        assert!(diff.contains("\\ No newline at end of file"), "{diff}");
        let applied = apply_unified_diff(&targets(&[("f.txt", "a\nb")]), &diff).expect("apply");
        assert_eq!(applied.files[0].content, "a\nc");
    }
}
