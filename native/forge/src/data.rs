//! Tabular and log summaries for the data tools (ADR-0056 B2).
//!
//! `summarize_data` returns a JSON summary (never the raw rows): shape,
//! per-column inferred type with count/min/max/sum for numeric columns.
//! Formats: csv, tsv (quoted-field aware), xlsx (first sheet, manual
//! zip/XML read) and jsonl (line count, key frequency, error samples).

use std::io::Cursor;

use serde_json::{json, Value};
use zip::ZipArchive;

use crate::archive::{read_within, MAX_UNPACKED};
use crate::image_ops::ForgeError;

const MAX_ROWS: usize = 100_000;
const MAX_ERROR_SAMPLES: usize = 5;

fn invalid(message: String) -> ForgeError {
    ForgeError::InvalidArgument(message)
}

/// Summarize [bytes] in the given format ("csv" | "tsv" | "xlsx" | "jsonl") as JSON text.
pub fn summarize_data(
    bytes: &[u8],
    format: &str,
) -> Result<String, ForgeError> {
    match format {
        "csv" => summarize_table(&parse_delimited(bytes, b','), "csv"),
        "tsv" => summarize_table(&parse_delimited(bytes, b'\t'), "tsv"),
        "xlsx" => summarize_table(&parse_xlsx(bytes, MAX_UNPACKED)?, "xlsx"),
        "jsonl" => summarize_jsonl(bytes),
        other => Err(invalid(format!(
            "unknown data format '{other}' (csv, tsv, xlsx, jsonl)"
        ))),
    }
}

// ----------------------------------------------------------------- delimited

/// Quote-aware delimited parser: "..." fields may contain the delimiter and
/// newlines; "" inside a quoted field is an escaped quote.
fn parse_delimited(
    bytes: &[u8],
    delimiter: u8,
) -> Vec<Vec<String>> {
    let text = String::from_utf8_lossy(bytes);
    let mut rows: Vec<Vec<String>> = Vec::new();
    let mut row: Vec<String> = Vec::new();
    let mut field = String::new();
    let mut in_quotes = false;
    let mut chars = text.chars().peekable();
    let mut field_started = false;
    while let Some(c) = chars.next() {
        if in_quotes {
            if c == '"' {
                if chars.peek() == Some(&'"') {
                    field.push('"');
                    chars.next();
                } else {
                    in_quotes = false;
                }
            } else {
                field.push(c);
            }
            continue;
        }
        match c as u32 {
            x if x == delimiter as u32 => {
                row.push(std::mem::take(&mut field));
                field_started = false;
            }
            34 => {
                // '"' only opens a quoted field at the very start of a field.
                if field.is_empty() && !field_started {
                    in_quotes = true;
                    field_started = true;
                } else {
                    field.push(c);
                }
            }
            10 => {
                row.push(std::mem::take(&mut field));
                field_started = false;
                rows.push(std::mem::take(&mut row));
                if rows.len() >= MAX_ROWS {
                    break;
                }
            }
            13 => {}
            _ => {
                field.push(c);
                field_started = true;
            }
        }
    }
    if in_quotes || field_started || !field.is_empty() || !row.is_empty() {
        row.push(field);
        rows.push(row);
    }
    // Drop trailing fully-empty rows (final newline artefacts).
    while rows.last().map(|r| r.iter().all(|c| c.is_empty())).unwrap_or(false) {
        rows.pop();
    }
    rows
}

// --------------------------------------------------------------------- table

fn summarize_table(
    rows: &[Vec<String>],
    format: &str,
) -> Result<String, ForgeError> {
    if rows.is_empty() {
        return Err(invalid("the file contains no rows".to_string()));
    }
    let width = rows.iter().map(Vec::len).max().unwrap_or(0);
    if width == 0 {
        return Err(invalid("the file contains no columns".to_string()));
    }
    // A header row is one whose cells are not all numeric/empty.
    let first_numeric = |row: &[String]| row.iter().all(|c| c.trim().is_empty() || parse_number(c).is_some());
    let (headers, data): (Vec<String>, &[Vec<String>]) = if rows.len() > 1 && !first_numeric(&rows[0]) {
        (
            (0..width)
                .map(|i| rows[0].get(i).cloned().unwrap_or_default().trim().to_string())
                .collect(),
            &rows[1..],
        )
    } else {
        ((0..width).map(|i| format!("col{}", i + 1)).collect(), rows)
    };
    let mut columns = Vec::with_capacity(width);
    for col in 0..width {
        let mut non_empty = 0usize;
        let mut all_int = true;
        let mut all_numeric = true;
        let mut min = f64::INFINITY;
        let mut max = f64::NEG_INFINITY;
        let mut sum = 0.0f64;
        for row in data {
            let cell = row.get(col).map(|s| s.trim()).unwrap_or("");
            if cell.is_empty() {
                continue;
            }
            non_empty += 1;
            match parse_number(cell) {
                Some(n) => {
                    if n.fract() != 0.0 {
                        all_int = false;
                    }
                    min = min.min(n);
                    max = max.max(n);
                    sum += n;
                }
                None => {
                    all_numeric = false;
                    all_int = false;
                }
            }
        }
        let kind = if non_empty == 0 {
            "empty"
        } else if all_int {
            "integer"
        } else if all_numeric {
            "decimal"
        } else {
            "text"
        };
        let mut entry = json!({
            "name": headers[col],
            "type": kind,
            "nonEmpty": non_empty,
        });
        if all_numeric && non_empty > 0 {
            entry["min"] = json!(trim_number(min));
            entry["max"] = json!(trim_number(max));
            entry["sum"] = json!(trim_number(sum));
        }
        columns.push(entry);
    }
    Ok(json!({
        "format": format,
        "rows": data.len(),
        "totalRows": rows.len(),
        "columns": columns,
    })
    .to_string())
}

fn parse_number(cell: &str) -> Option<f64> {
    let cleaned: String = cell.chars().filter(|c| *c != ',' && *c != '_' && *c != ' ').collect();
    // Comma-decimal numbers such as "12,5" would have lost their comma above;
    // that is fine for a summary: they read as thousands-grouped integers
    // only when the comma was a group separator, a documented heuristic.
    let n: f64 = cleaned.parse().ok()?;
    if n.is_finite() { Some(n) } else { None }
}

fn trim_number(n: f64) -> serde_json::Number {
    if n.fract() == 0.0 && n.abs() <= 9_007_199_254_740_992.0 {
        serde_json::Number::from(n as i64)
    } else {
        serde_json::Number::from_f64(n).unwrap_or_else(|| serde_json::Number::from(0))
    }
}

// ----------------------------------------------------------------------- xlsx

fn parse_xlsx(
    bytes: &[u8],
    mut left: usize,
) -> Result<Vec<Vec<String>>, ForgeError> {
    let mut archive =
        ZipArchive::new(Cursor::new(bytes)).map_err(|e| invalid(format!("not an xlsx file: {e}")))?;
    let shared: Vec<String> = match archive.by_name("xl/sharedStrings.xml") {
        Ok(file) => {
            let xml = String::from_utf8(read_within(file, &mut left)?)
                .map_err(|e| invalid(format!("cannot read shared strings: {e}")))?;
            parse_shared_strings(&xml)
        }
        Err(_) => Vec::new(),
    };
    let workbook_rels = read_zip_part(&mut archive, "xl/_rels/workbook.xml.rels", &mut left)
        .unwrap_or_default();
    let rels = parse_relationships(&workbook_rels);
    let workbook = read_zip_part(&mut archive, "xl/workbook.xml", &mut left).unwrap_or_default();
    let first_target = rels
        .iter()
        .find(|(_, kind, _)| kind.ends_with("/worksheet"))
        .map(|(_, _, target)| {
            if let Some(stripped) = target.strip_prefix("worksheets/") {
                format!("xl/worksheets/{stripped}")
            } else if target.starts_with('/') {
                target.trim_start_matches('/').to_string()
            } else {
                format!("xl/{target}")
            }
        });
    // Sheets are addressed by the workbook's first <sheet> r:id when possible.
    let sheet_path = first_sheet_path(&workbook, &rels).or(first_target)
        .ok_or_else(|| invalid("xlsx workbook has no sheets".to_string()))?;
    let sheet_xml = read_zip_part(&mut archive, &sheet_path, &mut left)
        .ok_or_else(|| invalid(format!("xlsx sheet part {sheet_path} is missing")))?;
    Ok(parse_sheet(&sheet_xml, &shared))
}

fn read_zip_part(
    archive: &mut ZipArchive<Cursor<&[u8]>>,
    name: &str,
    left: &mut usize,
) -> Option<String> {
    let file = archive.by_name(name).ok()?;
    String::from_utf8(read_within(file, left).ok()?).ok()
}

fn first_sheet_path(
    workbook: &str,
    rels: &[(String, String, String)],
) -> Option<String> {
    // rels entries are (Id, Type, Target); the first <sheet r:id="..."> wins.
    let sheet_tag = workbook.find("<sheet ")?;
    let rest = &workbook[sheet_tag..];
    let id_start = rest.find("r:id=\"")? + "r:id=\"".len();
    let id_end = rest[id_start..].find('"')? + id_start;
    let rid = &rest[id_start..id_end];
    let target = rels.iter().find(|(id, _, _)| id == rid).map(|(_, _, t)| t.clone())?;
    Some(if let Some(stripped) = target.strip_prefix("worksheets/") {
        format!("xl/worksheets/{stripped}")
    } else if target.starts_with('/') {
        target.trim_start_matches('/').to_string()
    } else {
        format!("xl/{target}")
    })
}

fn parse_relationships(xml: &str) -> Vec<(String, String, String)> {
    let mut out = Vec::new();
    let mut rest = xml;
    while let Some(start) = rest.find("<Relationship") {
        let tail = &rest[start..];
        let tag_end = tail.find('>').unwrap_or(tail.len());
        let tag = &tail[..tag_end];
        let attr = |name: &str| -> String {
            let key = format!("{name}=\"");
            let Some(i) = tag.find(&key) else { return String::new() };
            let from = i + key.len();
            let to = tag[from..].find('"').map(|e| from + e).unwrap_or(tag.len());
            tag[from..to].to_string()
        };
        out.push((attr("Id"), attr("Type"), attr("Target")));
        rest = &tail[tag_end..];
    }
    out
}

fn parse_shared_strings(xml: &str) -> Vec<String> {
    let mut strings = Vec::new();
    let mut rest = xml;
    while let Some(start) = rest.find("<si>") {
        let tail = &rest[start..];
        let Some(end) = tail.find("</si>") else { break };
        let block = &tail[..end];
        let mut text = String::new();
        let mut inner = block;
        while let Some(t_start) = inner.find("<t") {
            let after = &inner[t_start..];
            let Some(gt) = after.find('>') else { break };
            let content = &after[gt + 1..];
            let Some(close) = content.find("</t>") else { break };
            text.push_str(&xml_unescape(&content[..close]));
            inner = &content[close..];
        }
        strings.push(text);
        rest = &tail[end..];
    }
    strings
}

fn parse_sheet(
    xml: &str,
    shared: &[String],
) -> Vec<Vec<String>> {
    let mut rows: Vec<Vec<String>> = Vec::new();
    let mut rest = xml;
    while let Some(row_start) = rest.find("<row") {
        let row_tail = &rest[row_start..];
        let Some(row_end) = row_tail.find("</row>") else { break };
        let row_xml = &row_tail[..row_end];
        let mut cells: Vec<(usize, String)> = Vec::new();
        let mut cells_rest = row_xml;
        while let Some(c_start) = cells_rest.find("<c ") {
            let c_tail = &cells_rest[c_start..];
            let Some(gt) = c_tail.find('>') else { break };
            let open_tag = &c_tail[..gt];
            let col = column_index_of(open_tag).unwrap_or(cells.len());
            let cell_type = attribute(open_tag, "t").unwrap_or_default();
            let close = c_tail.find("</c>").unwrap_or(c_tail.len());
            let body = &c_tail[gt + 1..close.min(c_tail.len())];
            let value = cell_value(body, &cell_type, shared);
            cells.push((col, value));
            cells_rest = if close == 0 { "" } else { &c_tail[close..] };
            if cells_rest.is_empty() {
                break;
            }
        }
        let width = cells.iter().map(|(c, _)| *c + 1).max().unwrap_or(0);
        let mut row: Vec<String> = (0..width).map(|_| String::new()).collect();
        for (col, value) in cells {
            if col < width {
                row[col] = value;
            }
        }
        if row.iter().all(|c| c.is_empty()) {
            rest = &row_tail[row_end..];
            continue;
        }
        rows.push(row);
        if rows.len() >= MAX_ROWS {
            break;
        }
        rest = &row_tail[row_end..];
    }
    rows
}

fn attribute(
    tag: &str,
    name: &str,
) -> Option<String> {
    let key = format!("{name}=\"");
    let i = tag.find(&key)?;
    let from = i + key.len();
    let to = tag[from..].find('"')? + from;
    Some(tag[from..to].to_string())
}

fn column_index_of(open_tag: &str) -> Option<usize> {
    let reference = attribute(open_tag, "r")?;
    let letters: String = reference.chars().take_while(|c| c.is_ascii_alphabetic()).collect();
    if letters.is_empty() {
        return None;
    }
    let mut index = 0usize;
    for c in letters.chars() {
        index = index * 26 + (c as usize - 'A' as usize + 1);
    }
    Some(index - 1)
}

fn cell_value(
    body: &str,
    cell_type: &str,
    shared: &[String],
) -> String {
    match cell_type {
        "s" => {
            let text = tag_content(body, "<v>");
            text.and_then(|t| t.trim().parse::<usize>().ok())
                .and_then(|i| shared.get(i))
                .cloned()
                .unwrap_or_default()
        }
        "inlineStr" => {
            let mut out = String::new();
            let mut rest = body;
            while let Some(start) = rest.find("<t") {
                let tail = &rest[start..];
                let Some(gt) = tail.find('>') else { break };
                let content = &tail[gt + 1..];
                let Some(close) = content.find("</t>") else { break };
                out.push_str(&xml_unescape(&content[..close]));
                rest = &content[close..];
            }
            out
        }
        "b" => {
            if tag_content(body, "<v>").map(|t| t.trim()) == Some("1") {
                "true".to_string()
            } else {
                "false".to_string()
            }
        }
        _ => tag_content(body, "<v>").map(|t| xml_unescape(t.trim())).unwrap_or_default(),
    }
}

fn tag_content<'a>(
    xml: &'a str,
    open: &str,
) -> Option<&'a str> {
    let start = xml.find(open)? + open.len();
    let close_tag = format!("</{}>", open.trim_start_matches('<').trim_end_matches('>'));
    let end = xml[start..].find(&close_tag)? + start;
    Some(&xml[start..end])
}

fn xml_unescape(text: &str) -> String {
    text.replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&amp;", "&")
}

// --------------------------------------------------------------------- jsonl

fn summarize_jsonl(bytes: &[u8]) -> Result<String, ForgeError> {
    let text = String::from_utf8_lossy(bytes);
    let mut lines = 0usize;
    let mut parsed = 0usize;
    let mut key_counts: Vec<(String, usize)> = Vec::new();
    let mut error_lines = 0usize;
    let mut error_samples: Vec<String> = Vec::new();
    let mut first_ts: Option<String> = None;
    let mut last_ts: Option<String> = None;
    for line in text.lines() {
        if line.trim().is_empty() {
            continue;
        }
        lines += 1;
        let Ok(value) = serde_json::from_str::<Value>(line) else { continue };
        parsed += 1;
        let Some(obj) = value.as_object() else { continue };
        for key in obj.keys() {
            match key_counts.iter_mut().find(|(k, _)| k == key) {
                Some((_, count)) => *count += 1,
                None => key_counts.push((key.clone(), 1)),
            }
        }
        for ts_key in ["timestamp", "time", "at", "ts"] {
            if let Some(ts) = obj.get(ts_key).and_then(Value::as_str) {
                if first_ts.is_none() {
                    first_ts = Some(ts.to_string());
                }
                last_ts = Some(ts.to_string());
                break;
            }
        }
        let level = obj.get("level").and_then(Value::as_str).unwrap_or("");
        let is_error = level.eq_ignore_ascii_case("error")
            || obj.get("error").is_some()
            || obj.get("isError").and_then(Value::as_bool) == Some(true);
        if is_error {
            error_lines += 1;
            if error_samples.len() < MAX_ERROR_SAMPLES {
                let message = obj
                    .get("error")
                    .and_then(|e| e.as_str().map(str::to_string))
                    .or_else(|| obj.get("error").and_then(|e| e.get("message")).and_then(Value::as_str).map(str::to_string))
                    .or_else(|| obj.get("message").and_then(Value::as_str).map(str::to_string))
                    .unwrap_or_else(|| line.chars().take(200).collect());
                error_samples.push(message.chars().take(200).collect());
            }
        }
    }
    if lines == 0 {
        return Err(invalid("the file contains no log lines".to_string()));
    }
    key_counts.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
    key_counts.truncate(20);
    Ok(json!({
        "format": "jsonl",
        "lines": lines,
        "parsed": parsed,
        "keys": key_counts.iter().map(|(k, c)| json!({"name": k, "count": c})).collect::<Vec<_>>(),
        "errorLines": error_lines,
        "errorSamples": error_samples,
        "firstTimestamp": first_ts,
        "lastTimestamp": last_ts,
    })
    .to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn csv_summary_types_and_sums() {
        let csv = "name,price,qty\napple,10,2\npear,2.5,4\nfig,,1\n";
        let out = summarize_data(csv.as_bytes(), "csv").expect("summary");
        let value: Value = serde_json::from_str(&out).expect("json");
        assert_eq!(value["rows"], 3);
        assert_eq!(value["columns"][0]["name"], "name");
        assert_eq!(value["columns"][0]["type"], "text");
        assert_eq!(value["columns"][1]["type"], "decimal");
        assert_eq!(value["columns"][1]["sum"], 12.5);
        assert_eq!(value["columns"][2]["type"], "integer");
        assert_eq!(value["columns"][2]["sum"], 7);
    }

    #[test]
    fn csv_quoted_fields() {
        let csv = "note,amount\n\"a,b\",3\n\"say \"\"hi\"\"\",4\n";
        let out = summarize_data(csv.as_bytes(), "csv").expect("summary");
        let value: Value = serde_json::from_str(&out).expect("json");
        assert_eq!(value["rows"], 2);
        assert_eq!(value["columns"][1]["sum"], 7);
    }

    #[test]
    fn tsv_without_header() {
        let out = summarize_data("1\t2\n3\t4\n".as_bytes(), "tsv").expect("summary");
        let value: Value = serde_json::from_str(&out).expect("json");
        assert_eq!(value["rows"], 2);
        assert_eq!(value["columns"][0]["name"], "col1");
        assert_eq!(value["columns"][1]["sum"], 6);
    }

    #[test]
    fn xlsx_roundtrip_through_our_writer() {
        use rust_xlsxwriter::Workbook;
        let mut workbook = Workbook::new_from_buffer();
        let sheet = workbook.add_worksheet();
        sheet.write_string_only(0, 0, "Kalem").expect("w");
        sheet.write_string_only(0, 1, "Tutar").expect("w");
        sheet.write_string_only(1, 0, "Kira").expect("w");
        sheet.write_number_only(1, 1, 12000.0).expect("w");
        sheet.write_string_only(2, 0, "Gida").expect("w");
        sheet.write_number_only(2, 1, 8500.0).expect("w");
        let bytes = workbook.close_to_buffer().expect("xlsx bytes");
        let out = summarize_data(&bytes, "xlsx").expect("summary");
        let value: Value = serde_json::from_str(&out).expect("json");
        assert_eq!(value["rows"], 2);
        assert_eq!(value["columns"][0]["name"], "Kalem");
        assert_eq!(value["columns"][1]["sum"], 20500);
    }

    #[test]
    fn jsonl_summary_counts_and_errors() {
        let log = concat!(
            "{\"timestamp\":\"2026-12-09T10:00:00Z\",\"level\":\"info\",\"message\":\"start\"}\n",
            "{\"timestamp\":\"2026-12-09T10:01:00Z\",\"level\":\"error\",\"message\":\"boom happened\"}\n",
            "not json at all\n",
            "{\"error\":{\"message\":\"second failure\"}}\n",
        );
        let out = summarize_data(log.as_bytes(), "jsonl").expect("summary");
        let value: Value = serde_json::from_str(&out).expect("json");
        assert_eq!(value["lines"], 4);
        assert_eq!(value["parsed"], 3);
        assert_eq!(value["errorLines"], 2);
        assert_eq!(value["errorSamples"][0], "boom happened");
        assert_eq!(value["errorSamples"][1], "second failure");
        assert_eq!(value["firstTimestamp"], "2026-12-09T10:00:00Z");
    }

    #[test]
    fn unknown_format_is_invalid() {
        let err = summarize_data(b"x", "parquet").expect_err("unknown");
        assert!(matches!(err, ForgeError::InvalidArgument(_)), "{err:?}");
    }
}
