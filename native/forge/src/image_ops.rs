//! Pure image and chart operations for the media forge (ADR-0056).
//!
//! These functions know nothing about Android or UniFFI: bytes in, bytes out.
//! The UniFFI layer in `lib.rs` only adapts Kotlin calls to these.

use std::fmt;
use std::io::Cursor;

use image::codecs::jpeg::JpegEncoder;
use image::imageops::FilterType;
use image::{DynamicImage, ExtendedColorType, ImageEncoder, ImageFormat};

#[derive(Debug)]
pub enum ForgeError {
    Decode(String),
    Encode(String),
    InvalidArgument(String),
}

impl fmt::Display for ForgeError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            ForgeError::Decode(msg) => write!(f, "image decode failed: {msg}"),
            ForgeError::Encode(msg) => write!(f, "image encode failed: {msg}"),
            ForgeError::InvalidArgument(msg) => write!(f, "invalid argument: {msg}"),
        }
    }
}

impl std::error::Error for ForgeError {}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum OutputFormat {
    Png,
    Jpeg,
}

fn decode(bytes: &[u8]) -> Result<DynamicImage, ForgeError> {
    image::load_from_memory(bytes).map_err(|e| ForgeError::Decode(e.to_string()))
}

fn encode(
    img: &DynamicImage,
    format: OutputFormat,
    quality: u8,
) -> Result<Vec<u8>, ForgeError> {
    let mut out = Vec::new();
    let mut cursor = Cursor::new(&mut out);
    match format {
        OutputFormat::Png => img
            .write_to(&mut cursor, ImageFormat::Png)
            .map_err(|e| ForgeError::Encode(e.to_string()))?,
        OutputFormat::Jpeg => {
            let rgb = img.to_rgb8();
            let encoder = JpegEncoder::new_with_quality(&mut cursor, quality);
            encoder
                .write_image(
                    rgb.as_raw(),
                    rgb.width(),
                    rgb.height(),
                    ExtendedColorType::Rgb8,
                )
                .map_err(|e| ForgeError::Encode(e.to_string()))?;
        }
    }
    Ok(out)
}

/// Pixel dimensions of an encoded image (PNG/JPEG bytes in).
pub fn dimensions(bytes: &[u8]) -> Result<(u32, u32), ForgeError> {
    let img = decode(bytes)?;
    Ok((img.width(), img.height()))
}

/// Largest size that fits within `max_dim` x `max_dim` without upscaling.
/// Aspect ratio is preserved; the long side becomes exactly `max_dim`
/// when the image does not already fit.
pub fn fit_dimensions(width: u32, height: u32, max_dim: u32) -> (u32, u32) {
    if width <= max_dim && height <= max_dim {
        return (width, height);
    }
    if width >= height {
        let h = ((height as u64 * max_dim as u64) / width as u64).max(1) as u32;
        (max_dim, h)
    } else {
        let w = ((width as u64 * max_dim as u64) / height as u64).max(1) as u32;
        (w, max_dim)
    }
}

/// Decode, downscale so both sides fit `max_dim` (never upscale), re-encode as PNG.
pub fn resize_to_max_dim(bytes: &[u8], max_dim: u32) -> Result<Vec<u8>, ForgeError> {
    if max_dim == 0 {
        return Err(ForgeError::InvalidArgument(
            "max_dim must be positive".to_string(),
        ));
    }
    let img = decode(bytes)?;
    let (new_w, new_h) = fit_dimensions(img.width(), img.height(), max_dim);
    let resized = if (new_w, new_h) == (img.width(), img.height()) {
        img
    } else {
        img.resize_exact(new_w, new_h, FilterType::Triangle)
    };
    encode(&resized, OutputFormat::Png, 90)
}

/// Crop the rectangle ([x], [y], [width] x [height]) out of an image; PNG out.
/// The rectangle must lie fully inside the image.
pub fn crop(
    bytes: &[u8],
    x: u32,
    y: u32,
    width: u32,
    height: u32,
) -> Result<Vec<u8>, ForgeError> {
    if width == 0 || height == 0 {
        return Err(ForgeError::InvalidArgument(
            "crop width and height must be positive".to_string(),
        ));
    }
    let img = decode(bytes)?;
    let right = x
        .checked_add(width)
        .ok_or_else(|| ForgeError::InvalidArgument("crop rectangle overflows".to_string()))?;
    let bottom = y
        .checked_add(height)
        .ok_or_else(|| ForgeError::InvalidArgument("crop rectangle overflows".to_string()))?;
    if right > img.width() || bottom > img.height() {
        return Err(ForgeError::InvalidArgument(format!(
            "crop ({x},{y} {width}x{height}) is outside the {}x{} image",
            img.width(),
            img.height()
        )));
    }
    let cropped = img.crop_imm(x, y, width, height);
    encode(&cropped, OutputFormat::Png, 90)
}

/// Rotate clockwise by `quarter_turns` * 90 degrees (normalised mod 4); PNG out.
pub fn rotate(bytes: &[u8], quarter_turns: i32) -> Result<Vec<u8>, ForgeError> {
    let turns = ((quarter_turns % 4) + 4) % 4;
    let img = decode(bytes)?;
    let rotated = match turns {
        0 => img,
        1 => img.rotate90(),
        2 => img.rotate180(),
        _ => img.rotate270(),
    };
    encode(&rotated, OutputFormat::Png, 90)
}

/// Re-encode an image as PNG or JPEG. JPEG quality must be within 1..=100.
pub fn convert(
    bytes: &[u8],
    format: OutputFormat,
    quality: u8,
) -> Result<Vec<u8>, ForgeError> {
    if !(1..=100).contains(&quality) {
        return Err(ForgeError::InvalidArgument(
            "jpeg quality must be within 1..=100".to_string(),
        ));
    }
    let img = decode(bytes)?;
    encode(&img, format, quality)
}

const MAX_CHART_DIM: u32 = 4096;
const MAX_CHART_VALUES: usize = 1000;

/// Bar chart of [values] rendered to PNG bytes of exactly [width] x [height].
/// Bars grow from the value-range minimum. Drawn pixel by pixel (no chart
/// library, no fonts): light gridlines, dark axes, filled blue bars. The
/// tool result text carries the title and the numbers.
pub fn render_bar_chart(
    values: &[f64],
    width: u32,
    height: u32,
) -> Result<Vec<u8>, ForgeError> {
    if !(16..=MAX_CHART_DIM).contains(&width) || !(16..=MAX_CHART_DIM).contains(&height) {
        return Err(ForgeError::InvalidArgument(format!(
            "chart size must be within 16..={MAX_CHART_DIM} px per side"
        )));
    }
    if values.is_empty() || values.len() > MAX_CHART_VALUES {
        return Err(ForgeError::InvalidArgument(format!(
            "chart needs 1..={MAX_CHART_VALUES} values"
        )));
    }
    if values.iter().any(|v| !v.is_finite()) {
        return Err(ForgeError::InvalidArgument(
            "chart values must be finite numbers".to_string(),
        ));
    }
    let mut ymin = f64::INFINITY;
    let mut ymax = f64::NEG_INFINITY;
    for v in values {
        ymin = ymin.min(*v);
        ymax = ymax.max(*v);
    }
    ymin = ymin.floor();
    ymax = ymax.ceil();
    if ymin == ymax {
        ymin -= 1.0;
        ymax += 1.0;
    }
    let span = ymax - ymin;

    let mut img: image::ImageBuffer<image::Rgb<u8>, Vec<u8>> =
        image::ImageBuffer::from_pixel(width, height, image::Rgb([255, 255, 255]));
    // Plot area inside margins (shrunk on tiny canvases so nothing underflows).
    let left = 36.min(width / 3).max(2);
    let right_inset = 12.min(width / 4);
    let top = 12.min(height / 4).max(1);
    let bottom_inset = 20.min(height / 3).max(2);
    let plot_w = width.saturating_sub(left + right_inset).max(1);
    let plot_h = height.saturating_sub(top + bottom_inset).max(1);
    let plot_right = left + plot_w - 1;
    let plot_bottom = top + plot_h - 1;

    let put = |img: &mut image::ImageBuffer<image::Rgb<u8>, Vec<u8>>, x: u32, y: u32, px: image::Rgb<u8>| {
        if x < width && y < height {
            img.put_pixel(x, y, px);
        }
    };
    // Horizontal gridlines (5 divisions of the value range).
    for i in 0..=4u32 {
        let y = top + plot_h * i / 4;
        for x in left..=plot_right {
            put(&mut img, x, y, image::Rgb([220, 220, 220]));
        }
    }
    // Axes: left vertical and bottom horizontal.
    for y in top..=plot_bottom {
        put(&mut img, left, y, image::Rgb([60, 60, 60]));
    }
    for x in left..=plot_right {
        put(&mut img, x, plot_bottom, image::Rgb([60, 60, 60]));
    }
    // Bars.
    let slot = plot_w as f64 / values.len() as f64;
    let bar_w = (slot * 0.7).max(1.0);
    let fill = image::Rgb([43, 101, 236]);
    let edge = image::Rgb([30, 70, 180]);
    for (i, v) in values.iter().enumerate() {
        let frac = ((*v - ymin) / span).clamp(0.0, 1.0);
        let bar_h = (frac * plot_h as f64).round() as u32;
        let x_start = left + (i as f64 * slot + (slot - bar_w) / 2.0).round() as u32;
        let x_end = bar_x_end(x_start, bar_w as u32).min(plot_right);
        for y in (plot_bottom - bar_h)..plot_bottom {
            for x in x_start..=x_end {
                let px = if x == x_start || x == x_end || y == plot_bottom - bar_h {
                    edge
                } else {
                    fill
                };
                put(&mut img, x, y, px);
            }
        }
    }
    encode(&DynamicImage::ImageRgb8(img), OutputFormat::Png, 90)
}

fn bar_x_end(start: u32, bar_w: u32) -> u32 {
    start.saturating_add(bar_w.saturating_sub(1))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn make_png(width: u32, height: u32) -> Vec<u8> {
        let buf: image::ImageBuffer<image::Rgb<u8>, Vec<u8>> =
            image::ImageBuffer::from_pixel(width, height, image::Rgb([200u8, 30, 90]));
        let img = DynamicImage::ImageRgb8(buf);
        let mut out = Vec::new();
        img.write_to(&mut Cursor::new(&mut out), ImageFormat::Png)
            .expect("test png encode");
        out
    }

    #[test]
    fn fit_dimensions_shrinks_long_side() {
        assert_eq!(fit_dimensions(8, 4, 4), (4, 2));
        assert_eq!(fit_dimensions(4, 8, 4), (2, 4));
        assert_eq!(fit_dimensions(100, 1, 10), (10, 1));
    }

    #[test]
    fn fit_dimensions_never_upscales() {
        assert_eq!(fit_dimensions(2, 2, 8), (2, 2));
        assert_eq!(fit_dimensions(4, 4, 4), (4, 4));
    }

    #[test]
    fn dimensions_reads_png_header() {
        let png = make_png(8, 4);
        assert_eq!(dimensions(&png).expect("dimensions"), (8, 4));
    }

    #[test]
    fn resize_reduces_dimensions() {
        let png = make_png(8, 4);
        let out = resize_to_max_dim(&png, 4).expect("resize");
        assert_eq!(dimensions(&out).expect("resized dimensions"), (4, 2));
    }

    #[test]
    fn resize_keeps_small_image_size() {
        let png = make_png(2, 2);
        let out = resize_to_max_dim(&png, 8).expect("resize");
        assert_eq!(dimensions(&out).expect("resized dimensions"), (2, 2));
    }

    #[test]
    fn resize_rejects_zero_max_dim() {
        let png = make_png(2, 2);
        let err = resize_to_max_dim(&png, 0).expect_err("must reject");
        assert!(matches!(err, ForgeError::InvalidArgument(_)));
    }

    #[test]
    fn invalid_bytes_are_decode_errors() {
        let err = resize_to_max_dim(b"not an image", 4).expect_err("must fail");
        assert!(matches!(err, ForgeError::Decode(_)));
    }

    #[test]
    fn crop_extracts_rectangle() {
        let png = make_png(8, 4);
        let out = crop(&png, 2, 1, 3, 2).expect("crop");
        assert_eq!(dimensions(&out).expect("cropped dimensions"), (3, 2));
    }

    #[test]
    fn crop_rejects_outside_and_zero() {
        let png = make_png(8, 4);
        assert!(matches!(
            crop(&png, 6, 0, 3, 1).expect_err("outside"),
            ForgeError::InvalidArgument(_)
        ));
        assert!(matches!(
            crop(&png, 0, 0, 0, 1).expect_err("zero width"),
            ForgeError::InvalidArgument(_)
        ));
        assert!(matches!(
            crop(&png, 0, 3, 1, 2).expect_err("outside bottom"),
            ForgeError::InvalidArgument(_)
        ));
    }

    #[test]
    fn rotate_quarter_turns_swap_dimensions() {
        let png = make_png(8, 4);
        assert_eq!(dimensions(&rotate(&png, 1).expect("rot90")).expect("dims"), (4, 8));
        assert_eq!(dimensions(&rotate(&png, 2).expect("rot180")).expect("dims"), (8, 4));
        assert_eq!(dimensions(&rotate(&png, 3).expect("rot270")).expect("dims"), (4, 8));
        assert_eq!(dimensions(&rotate(&png, 4).expect("rot360")).expect("dims"), (8, 4));
        assert_eq!(dimensions(&rotate(&png, -1).expect("rot-90")).expect("dims"), (4, 8));
    }

    #[test]
    fn convert_jpeg_has_jpeg_magic_and_same_dimensions() {
        let png = make_png(8, 4);
        let jpg = convert(&png, OutputFormat::Jpeg, 80).expect("jpeg");
        assert_eq!(&jpg[0..2], &[0xFF, 0xD8]);
        assert_eq!(dimensions(&jpg).expect("jpeg dimensions"), (8, 4));
        let png_out = convert(&png, OutputFormat::Png, 90).expect("png");
        assert_eq!(&png_out[0..4], &[0x89, b'P', b'N', b'G']);
    }

    #[test]
    fn convert_rejects_bad_quality() {
        let png = make_png(2, 2);
        assert!(matches!(
            convert(&png, OutputFormat::Jpeg, 0).expect_err("quality 0"),
            ForgeError::InvalidArgument(_)
        ));
        assert!(matches!(
            convert(&png, OutputFormat::Jpeg, 101).expect_err("quality 101"),
            ForgeError::InvalidArgument(_)
        ));
    }

    #[test]
    fn chart_renders_png_of_requested_size() {
        let out = render_bar_chart(&[1.0, 4.0, 2.0, 8.0], 320, 200).expect("chart");
        assert_eq!(&out[0..4], &[0x89, b'P', b'N', b'G']);
        assert_eq!(dimensions(&out).expect("chart dimensions"), (320, 200));
    }

    #[test]
    fn chart_rejects_bad_input() {
        assert!(matches!(
            render_bar_chart(&[], 320, 200).expect_err("empty"),
            ForgeError::InvalidArgument(_)
        ));
        assert!(matches!(
            render_bar_chart(&[1.0, f64::NAN], 320, 200).expect_err("nan"),
            ForgeError::InvalidArgument(_)
        ));
        assert!(matches!(
            render_bar_chart(&[1.0], 8, 200).expect_err("too small"),
            ForgeError::InvalidArgument(_)
        ));
        assert!(matches!(
            render_bar_chart(&[1.0], 320, 8192).expect_err("too tall"),
            ForgeError::InvalidArgument(_)
        ));
    }

    #[test]
    fn chart_handles_equal_and_negative_values() {
        let flat = render_bar_chart(&[5.0, 5.0], 120, 90).expect("flat chart");
        assert_eq!(dimensions(&flat).expect("dims"), (120, 90));
        let neg = render_bar_chart(&[-3.0, 2.0, -1.0], 120, 90).expect("negative chart");
        assert_eq!(dimensions(&neg).expect("dims"), (120, 90));
    }
}
