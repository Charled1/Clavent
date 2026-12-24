//! UniFFI exports for the media forge (ADR-0056, production binding).
//!
//! Kotlin calls these through the generated bindings (`uniffi.clavent_forge`);
//! every failure crosses as a [ForgeError] so the Kotlin side can turn it
//! into a tool result instead of crashing.

pub mod archive;
pub mod data;
pub mod diff;
pub mod doc;
pub mod image_ops;

uniffi::setup_scaffolding!();

use std::fmt;

/// Errors crossing the UniFFI boundary. The variant field is named
/// `detail`, not `message`: UniFFI-generated Kotlin subclasses would
/// otherwise declare both a `val message` property and an
/// `override val message`, which does not compile.
#[derive(Debug, uniffi::Error)]
pub enum ForgeError {
    Decode { detail: String },
    Encode { detail: String },
    InvalidArgument { detail: String },
}

impl fmt::Display for ForgeError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            ForgeError::Decode { detail } => write!(f, "image decode failed: {detail}"),
            ForgeError::Encode { detail } => write!(f, "image encode failed: {detail}"),
            ForgeError::InvalidArgument { detail } => {
                write!(f, "invalid argument: {detail}")
            }
        }
    }
}

impl std::error::Error for ForgeError {}

impl From<image_ops::ForgeError> for ForgeError {
    fn from(err: image_ops::ForgeError) -> Self {
        match err {
            image_ops::ForgeError::Decode(detail) => ForgeError::Decode { detail },
            image_ops::ForgeError::Encode(detail) => ForgeError::Encode { detail },
            image_ops::ForgeError::InvalidArgument(detail) => {
                ForgeError::InvalidArgument { detail }
            }
        }
    }
}

/// Pixel dimensions of an image.
#[derive(uniffi::Record)]
pub struct Dimensions {
    pub width: u32,
    pub height: u32,
}

/// Encoded output format.
#[derive(uniffi::Enum)]
pub enum OutputFormat {
    Png,
    Jpeg,
}

impl From<OutputFormat> for image_ops::OutputFormat {
    fn from(format: OutputFormat) -> Self {
        match format {
            OutputFormat::Png => image_ops::OutputFormat::Png,
            OutputFormat::Jpeg => image_ops::OutputFormat::Jpeg,
        }
    }
}

/// Liveness probe: generation succeeds only if the library loaded.
#[uniffi::export]
pub fn forge_ping() -> bool {
    true
}

#[uniffi::export]
pub fn image_dimensions(bytes: Vec<u8>) -> Result<Dimensions, ForgeError> {
    let (width, height) = image_ops::dimensions(&bytes)?;
    Ok(Dimensions { width, height })
}

#[uniffi::export]
pub fn resize_to_max_dim(bytes: Vec<u8>, max_dim: u32) -> Result<Vec<u8>, ForgeError> {
    Ok(image_ops::resize_to_max_dim(&bytes, max_dim)?)
}

#[uniffi::export]
pub fn crop_image(
    bytes: Vec<u8>,
    x: u32,
    y: u32,
    width: u32,
    height: u32,
) -> Result<Vec<u8>, ForgeError> {
    Ok(image_ops::crop(&bytes, x, y, width, height)?)
}

#[uniffi::export]
pub fn rotate_image(bytes: Vec<u8>, quarter_turns: i32) -> Result<Vec<u8>, ForgeError> {
    Ok(image_ops::rotate(&bytes, quarter_turns)?)
}

#[uniffi::export]
pub fn convert_image(
    bytes: Vec<u8>,
    format: OutputFormat,
    quality: u8,
) -> Result<Vec<u8>, ForgeError> {
    Ok(image_ops::convert(&bytes, format.into(), quality)?)
}

#[uniffi::export]
pub fn render_bar_chart(
    values: Vec<f64>,
    width: u32,
    height: u32,
) -> Result<Vec<u8>, ForgeError> {
    Ok(image_ops::render_bar_chart(&values, width, height)?)
}

/// Document output format for [render_doc].
#[derive(uniffi::Enum)]
pub enum DocFormat {
    Pdf,
    Docx,
    Xlsx,
    Pptx,
}

impl From<DocFormat> for doc::DocFormat {
    fn from(format: DocFormat) -> Self {
        match format {
            DocFormat::Pdf => doc::DocFormat::Pdf,
            DocFormat::Docx => doc::DocFormat::Docx,
            DocFormat::Xlsx => doc::DocFormat::Xlsx,
            DocFormat::Pptx => doc::DocFormat::Pptx,
        }
    }
}

/// Render a document spec (title + blocks, see the doc module) to bytes.
#[uniffi::export]
pub fn render_doc(spec_json: String, format: DocFormat) -> Result<Vec<u8>, ForgeError> {
    Ok(doc::render_doc(&spec_json, format.into())?)
}

/// One named file inside an archive (create input / extract output).
#[derive(uniffi::Record)]
pub struct ArchiveEntry {
    pub name: String,
    pub data: Vec<u8>,
}

impl From<archive::ArchiveEntryData> for ArchiveEntry {
    fn from(entry: archive::ArchiveEntryData) -> Self {
        ArchiveEntry {
            name: entry.name,
            data: entry.data,
        }
    }
}

/// Summarize CSV/TSV/XLSX table bytes or JSONL log bytes as JSON text (ADR-0056 B2).
#[uniffi::export]
pub fn summarize_data(bytes: Vec<u8>, format: String) -> Result<String, ForgeError> {
    Ok(data::summarize_data(&bytes, &format)?)
}

/// Pack named files into a ZIP or TAR archive (path-safe names only).
#[uniffi::export]
pub fn archive_create(
    entries: Vec<ArchiveEntry>,
    format: String,
) -> Result<Vec<u8>, ForgeError> {
    let owned: Vec<(String, Vec<u8>)> = entries.into_iter().map(|e| (e.name, e.data)).collect();
    Ok(archive::archive_create(&owned, &format)?)
}

/// Unpack a ZIP or TAR archive in memory; entry names are validated path-safe.
#[uniffi::export]
pub fn archive_extract(bytes: Vec<u8>, format: String) -> Result<Vec<ArchiveEntry>, ForgeError> {
    Ok(archive::archive_extract(&bytes, &format)?.into_iter().map(ArchiveEntry::from).collect())
}

/// One file a diff applies to (path + current content; empty content = new file).
#[derive(uniffi::Record)]
pub struct DiffTarget {
    pub path: String,
    pub content: String,
}

/// The outcome of applying a patch: new contents plus deleted paths.
#[derive(uniffi::Record)]
pub struct DiffApplyResult {
    pub files: Vec<DiffTarget>,
    pub deleted: Vec<String>,
}

/// Unified diff (3 context lines) between two texts; empty when identical.
#[uniffi::export]
pub fn diff_texts(
    old_text: String,
    new_text: String,
    old_label: String,
    new_label: String,
) -> Result<String, ForgeError> {
    diff::diff_texts(&old_text, &new_text, &old_label, &new_label).map_err(ForgeError::from)
}

/// Apply a unified diff to the given file contents, verifying every context line.
#[uniffi::export]
pub fn apply_unified_diff(
    targets: Vec<DiffTarget>,
    patch: String,
) -> Result<DiffApplyResult, ForgeError> {
    let owned: Vec<diff::DiffTargetData> = targets
        .into_iter()
        .map(|t| diff::DiffTargetData { path: t.path, content: t.content })
        .collect();
    let applied = diff::apply_unified_diff(&owned, &patch).map_err(ForgeError::from)?;
    Ok(DiffApplyResult {
        files: applied
            .files
            .into_iter()
            .map(|f| DiffTarget { path: f.path, content: f.content })
            .collect(),
        deleted: applied.deleted,
    })
}

/// Dry-run a unified diff: one OK/FAIL line per file, nothing is written.
#[uniffi::export]
pub fn check_unified_diff(
    targets: Vec<DiffTarget>,
    patch: String,
) -> Result<String, ForgeError> {
    let owned: Vec<diff::DiffTargetData> = targets
        .into_iter()
        .map(|t| diff::DiffTargetData { path: t.path, content: t.content })
        .collect();
    diff::check_unified_diff(&owned, &patch).map_err(ForgeError::from)
}
