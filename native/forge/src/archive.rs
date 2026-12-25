//! Archive create/extract for the data tools (ADR-0056 B2): ZIP via the zip
//! crate, TAR via a small hand-written ustar reader/writer. Entry names are
//! validated here (no absolute paths, no `..` segments) so extraction can
//! never escape the destination folder.

use std::io::{Cursor, Read, Write};

use zip::write::SimpleFileOptions;
use zip::{ZipArchive, ZipWriter};

use crate::image_ops::ForgeError;

/// The most an archive may unpack to in memory. A few KB of zip can claim gigabytes, and running out of
/// memory here ends the whole app.
pub(crate) const MAX_UNPACKED: usize = 128 * 1024 * 1024;

/// Reads one packed entry, taking its size off `left`; a file that unpacks past it is refused.
pub(crate) fn read_within(
    entry: impl Read,
    left: &mut usize,
) -> Result<Vec<u8>, ForgeError> {
    let mut data = Vec::new();
    entry
        .take(*left as u64 + 1)
        .read_to_end(&mut data)
        .map_err(|e| ForgeError::Encode(format!("zip entry read failed: {e}")))?;
    if data.len() > *left {
        return Err(invalid("the archive unpacks to more than this phone can hold in memory".to_string()));
    }
    *left -= data.len();
    Ok(data)
}

#[derive(Debug)]
pub struct ArchiveEntryData {
    pub name: String,
    pub data: Vec<u8>,
}

fn invalid(message: String) -> ForgeError {
    ForgeError::InvalidArgument(message)
}

/// A safe relative entry name: non-empty, not absolute, no `..` segment.
fn validate_entry_name(name: &str) -> Result<(), ForgeError> {
    if name.trim().is_empty() {
        return Err(invalid("archive entry name is empty".to_string()));
    }
    if name.starts_with('/') || name.starts_with('\\') || name.contains(':') {
        return Err(invalid(format!("unsafe archive entry name: {name}")));
    }
    if name.split(['/', '\\']).any(|part| part == "..") {
        return Err(invalid(format!("archive entry escapes its folder: {name}")));
    }
    Ok(())
}

pub fn archive_create(
    entries: &[(String, Vec<u8>)],
    format: &str,
) -> Result<Vec<u8>, ForgeError> {
    if entries.is_empty() {
        return Err(invalid("no files to archive".to_string()));
    }
    for (name, _) in entries {
        validate_entry_name(name)?;
        if name.len() > 100 && format == "tar" {
            return Err(invalid(format!("tar entry name is too long: {name}")));
        }
    }
    match format {
        "zip" => create_zip(entries),
        "tar" => create_tar(entries),
        other => Err(invalid(format!("unknown archive format '{other}' (zip, tar)"))),
    }
}

pub fn archive_extract(
    bytes: &[u8],
    format: &str,
) -> Result<Vec<ArchiveEntryData>, ForgeError> {
    match format {
        "zip" => extract_zip(bytes, MAX_UNPACKED),
        "tar" => extract_tar(bytes),
        other => Err(invalid(format!("unknown archive format '{other}' (zip, tar)"))),
    }
}

fn create_zip(entries: &[(String, Vec<u8>)]) -> Result<Vec<u8>, ForgeError> {
    let mut cursor = Cursor::new(Vec::new());
    {
        let mut writer = ZipWriter::new(&mut cursor);
        let options =
            SimpleFileOptions::default().compression_method(zip::CompressionMethod::Deflated);
        for (name, data) in entries {
            writer
                .start_file(name, options)
                .map_err(|e| ForgeError::Encode(format!("zip entry {name} failed: {e}")))?;
            writer
                .write_all(data)
                .map_err(|e| ForgeError::Encode(format!("zip entry {name} failed: {e}")))?;
        }
        writer
            .finish()
            .map_err(|e| ForgeError::Encode(format!("zip finish failed: {e}")))?;
    }
    Ok(cursor.into_inner())
}

fn extract_zip(
    bytes: &[u8],
    mut left: usize,
) -> Result<Vec<ArchiveEntryData>, ForgeError> {
    let mut archive =
        ZipArchive::new(Cursor::new(bytes)).map_err(|e| invalid(format!("not a zip file: {e}")))?;
    let mut out = Vec::new();
    for i in 0..archive.len() {
        let file = archive
            .by_index(i)
            .map_err(|e| ForgeError::Encode(format!("zip entry read failed: {e}")))?;
        let name = file.name().to_string();
        if name.ends_with('/') {
            continue;
        }
        validate_entry_name(&name)?;
        let data = read_within(file, &mut left)?;
        out.push(ArchiveEntryData { name, data });
    }
    Ok(out)
}

// ------------------------------------------------------------------------ tar

fn tar_header(
    name: &str,
    size: usize,
) -> [u8; 512] {
    let mut header = [0u8; 512];
    let name_bytes = name.as_bytes();
    header[..name_bytes.len()].copy_from_slice(name_bytes);
    let mut put_octal = |at: usize, len: usize, value: u64| {
        let text = format!("{:0width$o}", value, width = len - 1);
        header[at..at + text.len()].copy_from_slice(text.as_bytes());
    };
    put_octal(100, 8, 0o644); // mode
    put_octal(108, 8, 0); // uid
    put_octal(116, 8, 0); // gid
    put_octal(124, 12, size as u64);
    put_octal(136, 12, 0); // mtime
    header[148..156].copy_from_slice(b"        "); // checksum placeholder
    header[156] = b'0'; // typeflag: regular file
    header[257..263].copy_from_slice(b"ustar\0");
    header[263..265].copy_from_slice(b"00");
    let sum: u32 = header.iter().map(|b| *b as u32).sum();
    let checksum = format!("{:06o}\0 ", sum);
    header[148..148 + checksum.len()].copy_from_slice(checksum.as_bytes());
    header
}

fn create_tar(entries: &[(String, Vec<u8>)]) -> Result<Vec<u8>, ForgeError> {
    let mut out = Vec::new();
    for (name, data) in entries {
        out.extend_from_slice(&tar_header(name, data.len()));
        out.extend_from_slice(data);
        let padding = (512 - data.len() % 512) % 512;
        out.extend(std::iter::repeat_n(0u8, padding));
    }
    out.extend(std::iter::repeat_n(0u8, 1024));
    Ok(out)
}

fn parse_octal(field: &[u8]) -> Option<u64> {
    let text = String::from_utf8_lossy(field);
    let trimmed = text.trim_matches(|c| c == '\0' || c == ' ');
    if trimmed.is_empty() {
        return Some(0);
    }
    u64::from_str_radix(trimmed, 8).ok()
}

fn extract_tar(bytes: &[u8]) -> Result<Vec<ArchiveEntryData>, ForgeError> {
    let mut out = Vec::new();
    let mut offset = 0usize;
    while offset + 512 <= bytes.len() {
        let header = &bytes[offset..offset + 512];
        if header.iter().all(|b| *b == 0) {
            break;
        }
        let name_raw = &header[0..100];
        let name_end = name_raw.iter().position(|b| *b == 0).unwrap_or(100);
        let name = String::from_utf8_lossy(&name_raw[..name_end]).to_string();
        let size =
            parse_octal(&header[124..136]).ok_or_else(|| invalid(format!("corrupt tar header for {name}")))?
                as usize;
        let data_start = offset + 512;
        let data_end = data_start + size;
        if data_end > bytes.len() {
            return Err(invalid(format!("tar entry {name} is truncated")));
        }
        let typeflag = header[156];
        if typeflag == b'0' || typeflag == 0 {
            validate_entry_name(&name)?;
            out.push(ArchiveEntryData {
                name,
                data: bytes[data_start..data_end].to_vec(),
            });
        }
        offset = data_start + ((size + 511) / 512) * 512;
    }
    if out.is_empty() {
        return Err(invalid("the tar archive contains no files".to_string()));
    }
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample() -> Vec<(String, Vec<u8>)> {
        vec![
            ("a.txt".to_string(), b"hello".to_vec()),
            ("sub/b.bin".to_string(), vec![0u8, 1, 2, 255]),
        ]
    }

    #[test]
    fn a_zip_that_unpacks_past_the_limit_is_refused() {
        let zeros = vec![("a".to_string(), vec![0u8; 60_000]), ("b".to_string(), vec![0u8; 60_000])];
        let zip = archive_create(&zeros, "zip").expect("zip");
        assert!(zip.len() < 2_000, "the packed file is small");
        assert!(extract_zip(&zip, 120_000).is_ok());
        assert!(extract_zip(&zip, 119_999).is_err(), "both entries count together");
    }

    #[test]
    fn zip_roundtrip() {
        let zip = archive_create(&sample(), "zip").expect("zip");
        let out = archive_extract(&zip, "zip").expect("extract");
        assert_eq!(out.len(), 2);
        assert_eq!(out[0].name, "a.txt");
        assert_eq!(out[0].data, b"hello");
        assert_eq!(out[1].data, vec![0u8, 1, 2, 255]);
    }

    #[test]
    fn tar_roundtrip() {
        let tar = archive_create(&sample(), "tar").expect("tar");
        let out = archive_extract(&tar, "tar").expect("extract");
        assert_eq!(out.len(), 2);
        assert_eq!(out[0].name, "a.txt");
        assert_eq!(out[1].name, "sub/b.bin");
        assert_eq!(out[1].data, vec![0u8, 1, 2, 255]);
    }

    #[test]
    fn traversal_names_are_rejected_on_create_and_extract() {
        for bad in ["../evil.txt", "/abs.txt", "a/../../evil.txt", ""] {
            let err = archive_create(&[(bad.to_string(), b"x".to_vec())], "zip").expect_err("create must reject");
            assert!(matches!(err, ForgeError::InvalidArgument(_)), "{bad}: {err:?}");
        }
        // Hand-built tar with a traversal entry (zip writer refuses such names,
        // the tar reader must still guard on extract).
        let mut tar = tar_header("../evil.txt", 1).to_vec();
        tar.extend_from_slice(b"x");
        tar.extend(std::iter::repeat_n(0u8, 511 + 1024));
        let err = archive_extract(&tar, "tar").expect_err("extract must reject");
        assert!(matches!(err, ForgeError::InvalidArgument(_)), "{err:?}");
    }

    #[test]
    fn unknown_format_is_invalid() {
        assert!(matches!(
            archive_create(&sample(), "rar").expect_err("format"),
            ForgeError::InvalidArgument(_)
        ));
        assert!(matches!(
            archive_extract(b"x", "7z").expect_err("format"),
            ForgeError::InvalidArgument(_)
        ));
    }
}
