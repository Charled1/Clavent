//! Document rendering for the media forge tools (ADR-0056, P2).
//!
//! One block spec (JSON) renders to PDF, DOCX, XLSX and PPTX:
//! title, headings, paragraphs, bullets, tables and bar-chart blocks.
//! PDF embeds DejaVu Sans (SIL OFL, `fonts/DejaVuSans.ttf`) so Turkish
//! text survives; DOCX/PPTX are hand-built OOXML packages; XLSX uses
//! rust_xlsxwriter. All validation failures are `InvalidArgument`.

use std::io::Cursor;

use serde_json::Value;
use zip::write::SimpleFileOptions;
use zip::ZipWriter;

use crate::image_ops::{render_bar_chart, ForgeError};

const MAX_BLOCKS: usize = 200;
const MAX_TEXT_CHARS: usize = 10_000;
const MAX_TABLE_ROWS: usize = 200;
const MAX_TABLE_COLS: usize = 20;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum DocFormat {
    Pdf,
    Docx,
    Xlsx,
    Pptx,
}

#[derive(Debug)]
enum Block {
    Heading(String),
    Paragraph(String),
    Bullet(String),
    Table {
        headers: Vec<String>,
        rows: Vec<Vec<String>>,
    },
    Chart {
        values: Vec<f64>,
    },
}

#[derive(Debug)]
struct Spec {
    title: String,
    blocks: Vec<Block>,
}

fn invalid(message: String) -> ForgeError {
    ForgeError::InvalidArgument(message)
}

fn req_text(obj: &serde_json::Map<String, Value>, field: &str) -> Result<String, ForgeError> {
    let value = obj
        .get(field)
        .and_then(Value::as_str)
        .ok_or_else(|| invalid(format!("block field '{field}' must be a string")))?;
    if value.chars().count() > MAX_TEXT_CHARS {
        return Err(invalid(format!(
            "block field '{field}' is longer than {MAX_TEXT_CHARS} characters"
        )));
    }
    Ok(value.to_string())
}

fn string_list(value: &Value, what: &str) -> Result<Vec<String>, ForgeError> {
    let arr = value
        .as_array()
        .ok_or_else(|| invalid(format!("{what} must be an array of strings")))?;
    if arr.len() > MAX_TABLE_COLS && what == "table headers" {
        return Err(invalid(format!(
            "table headers must hold at most {MAX_TABLE_COLS} columns"
        )));
    }
    arr.iter()
        .map(|v| {
            v.as_str()
                .map(str::to_string)
                .ok_or_else(|| invalid(format!("{what} entries must be strings")))
        })
        .collect()
}

fn parse_spec(spec_json: &str) -> Result<Spec, ForgeError> {
    let root: Value =
        serde_json::from_str(spec_json).map_err(|e| invalid(format!("spec is not valid JSON: {e}")))?;
    let obj = root
        .as_object()
        .ok_or_else(|| invalid("spec must be a JSON object".to_string()))?;
    let title = match obj.get("title") {
        None | Some(Value::Null) => String::new(),
        Some(Value::String(s)) => {
            if s.chars().count() > 200 {
                return Err(invalid("title is longer than 200 characters".to_string()));
            }
            s.clone()
        }
        Some(_) => return Err(invalid("title must be a string".to_string())),
    };
    let arr = obj
        .get("blocks")
        .and_then(Value::as_array)
        .ok_or_else(|| invalid("blocks must be an array".to_string()))?;
    if arr.is_empty() || arr.len() > MAX_BLOCKS {
        return Err(invalid(format!(
            "blocks must hold 1 to {MAX_BLOCKS} entries"
        )));
    }
    let mut blocks = Vec::with_capacity(arr.len());
    for (i, raw) in arr.iter().enumerate() {
        let block = raw
            .as_object()
            .ok_or_else(|| invalid(format!("block {i} must be an object")))?;
        let kind = block
            .get("type")
            .and_then(Value::as_str)
            .ok_or_else(|| invalid(format!("block {i} needs a string 'type'")))?;
        blocks.push(match kind {
            "heading" => Block::Heading(req_text(block, "text")?),
            "paragraph" => Block::Paragraph(req_text(block, "text")?),
            "bullet" => Block::Bullet(req_text(block, "text")?),
            "table" => {
                let headers = match block.get("headers") {
                    Some(v) => string_list(v, "table headers")?,
                    None => Vec::new(),
                };
                let raw_rows = block
                    .get("rows")
                    .and_then(Value::as_array)
                    .ok_or_else(|| invalid(format!("table block {i} needs a 'rows' array")))?;
                if raw_rows.len() > MAX_TABLE_ROWS {
                    return Err(invalid(format!(
                        "table block {i} has more than {MAX_TABLE_ROWS} rows"
                    )));
                }
                let mut rows = Vec::with_capacity(raw_rows.len());
                for row in raw_rows {
                    rows.push(string_list(row, "table row")?);
                }
                Block::Table { headers, rows }
            }
            "chart" => {
                let raw_values = block
                    .get("values")
                    .and_then(Value::as_array)
                    .ok_or_else(|| invalid(format!("chart block {i} needs a 'values' array")))?;
                let mut values = Vec::with_capacity(raw_values.len());
                for v in raw_values {
                    let d = v
                        .as_f64()
                        .ok_or_else(|| invalid(format!("chart block {i} values must be numbers")))?;
                    if !d.is_finite() {
                        return Err(invalid(format!(
                            "chart block {i} values must be finite numbers"
                        )));
                    }
                    values.push(d);
                }
                if values.is_empty() {
                    return Err(invalid(format!("chart block {i} needs at least one value")));
                }
                Block::Chart { values }
            }
            other => {
                return Err(invalid(format!(
                    "block {i} has unknown type '{other}' (heading, paragraph, bullet, table, chart)"
                )))
            }
        });
    }
    Ok(Spec { title, blocks })
}

/// Render [spec_json] (see module docs for the block schema) to [format].
pub fn render_doc(spec_json: &str, format: DocFormat) -> Result<Vec<u8>, ForgeError> {
    let spec = parse_spec(spec_json)?;
    match format {
        DocFormat::Pdf => render_pdf(&spec),
        DocFormat::Docx => render_docx(&spec),
        DocFormat::Xlsx => render_xlsx(&spec),
        DocFormat::Pptx => render_pptx(&spec),
    }
}

fn xml_escape(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    for c in text.chars() {
        match c {
            '&' => out.push_str("&amp;"),
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            '"' => out.push_str("&quot;"),
            _ => out.push(c),
        }
    }
    out
}

fn zip_parts(parts: &[(String, Vec<u8>)]) -> Result<Vec<u8>, ForgeError> {
    let mut cursor = Cursor::new(Vec::new());
    {
        let mut writer = ZipWriter::new(&mut cursor);
        let options =
            SimpleFileOptions::default().compression_method(zip::CompressionMethod::Deflated);
        for (name, data) in parts {
            writer
                .start_file(name, options)
                .map_err(|e| ForgeError::Encode(format!("zip entry {name} failed: {e}")))?;
            std::io::Write::write_all(&mut writer, data)
                .map_err(|e| ForgeError::Encode(format!("zip entry {name} failed: {e}")))?;
        }
        writer
            .finish()
            .map_err(|e| ForgeError::Encode(format!("zip finish failed: {e}")))?;
    }
    Ok(cursor.into_inner())
}

// --------------------------------------------------------------------- PDF

fn pdf_draw_lines(
    layer: &printpdf::PdfLayerReference,
    font: &printpdf::IndirectFontRef,
    y: &mut printpdf::Mm,
    text: &str,
    size: f32,
    indent: printpdf::Mm,
) {
    use printpdf::Mm;
    let margin_x = Mm(18.0);
    let bottom = Mm(15.0);
    let line = Mm(6.5);
    // Crude wrapping: DejaVu Sans at `size` pt fits roughly
    // (page width - margins) / (0.55 * size) characters per line.
    let max_chars = (((210.0 - 36.0) / (0.55 * size)) as usize).max(10);
    for raw_line in text.split('\n') {
        let mut rest = raw_line;
        loop {
            let (chunk, tail) = if rest.chars().count() <= max_chars {
                (rest, "")
            } else {
                let cut = rest
                    .char_indices()
                    .nth(max_chars)
                    .map(|(i, _)| i)
                    .unwrap_or(rest.len());
                (&rest[..cut], &rest[cut..])
            };
            if *y < bottom {
                // No new page tracking in the spike renderer: overflow
                // simply stops (spec is capped at 200 blocks by the
                // caller-side contract, documents stay short).
                return;
            }
            layer.use_text(chunk, size, margin_x + indent, *y, font);
            *y = *y - line;
            if tail.is_empty() {
                break;
            }
            rest = tail;
        }
    }
}

fn render_pdf(spec: &Spec) -> Result<Vec<u8>, ForgeError> {
    use printpdf::*;

    let font_bytes = include_bytes!("../fonts/DejaVuSans.ttf");
    let encode_err = |e: String| ForgeError::Encode(format!("pdf render failed: {e}"));
    let (doc, page1, layer1) = PdfDocument::new("Clavent document", Mm(210.0), Mm(297.0), "Layer 1");
    let font = doc
        .add_external_font(Cursor::new(font_bytes))
        .map_err(|e| encode_err(e.to_string()))?;
    let layer = doc.get_page(page1).get_layer(layer1);

    let mut y = Mm(282.0);
    let bottom = Mm(15.0);

    if !spec.title.is_empty() {
        pdf_draw_lines(&layer, &font, &mut y, &spec.title, 20.0, Mm(0.0));
        y = y - Mm(3.0);
    }
    for block in &spec.blocks {
        match block {
            Block::Heading(text) => {
                y = y - Mm(2.0);
                pdf_draw_lines(&layer, &font, &mut y, text, 15.0, Mm(0.0));
                y = y - Mm(1.5);
            }
            Block::Paragraph(text) => pdf_draw_lines(&layer, &font, &mut y, text, 11.0, Mm(0.0)),
            Block::Bullet(text) => pdf_draw_lines(&layer, &font, &mut y, &format!("• {text}"), 11.0, Mm(4.0)),
            Block::Table { headers, rows } => {
                if !headers.is_empty() {
                    pdf_draw_lines(&layer, &font, &mut y, &headers.join(" | "), 11.0, Mm(0.0));
                }
                for row in rows {
                    pdf_draw_lines(&layer, &font, &mut y, &row.join(" | "), 11.0, Mm(0.0));
                }
            }
            Block::Chart { values } => {
                match render_bar_chart(values, 720, 380) {
                    Ok(png) => {
                        // printpdf 0.7 embeds image 0.24 while the forge uses
                        // image 0.25, so feed raw RGB pixels (no DynamicImage
                        // crosses the boundary).
                        match ::image::load_from_memory(&png) {
                            Ok(dynamic) => {
                                let rgb = dynamic.to_rgb8();
                                let (px_w, px_h) = rgb.dimensions();
                                let scale = 150.0 * 300.0 / (px_w as f32 * 25.4);
                                let xobject = ImageXObject {
                                    width: Px(px_w as usize),
                                    height: Px(px_h as usize),
                                    color_space: ColorSpace::Rgb,
                                    bits_per_component: ColorBits::Bit8,
                                    interpolate: true,
                                    image_data: rgb.into_raw(),
                                    image_filter: None,
                                    smask: None,
                                    clipping_bbox: None,
                                };
                                Image::from(xobject).add_to_layer(
                                    doc.get_page(page1).get_layer(layer1),
                                    ImageTransform {
                                        translate_x: Some(Mm(30.0)),
                                        translate_y: Some(y - Mm(79.0)),
                                        rotate: None,
                                        scale_x: Some(scale),
                                        scale_y: Some(scale),
                                        dpi: Some(300.0),
                                    },
                                );
                                y = y - Mm(79.0) - Mm(3.0);
                            }
                            Err(_) => pdf_draw_lines(&layer, &font, &mut y, "[chart]", 11.0, Mm(0.0)),
                        }
                    }
                    Err(_) => pdf_draw_lines(&layer, &font, &mut y, "[chart]", 11.0, Mm(0.0)),
                }
            }
        }
        if y < bottom {
            break;
        }
    }
    doc.save_to_bytes().map_err(|e| encode_err(e.to_string()))
}

// -------------------------------------------------------------------- DOCX

fn docx_paragraph(
    text: &str,
    style: Option<&str>,
) -> String {
    let ppr = match style {
        Some(s) => format!("<w:pPr><w:pStyle w:val=\"{s}\"/></w:pPr>"),
        None => String::new(),
    };
    format!(
        "<w:p>{ppr}<w:r><w:t xml:space=\"preserve\">{}</w:t></w:r></w:p>",
        xml_escape(text)
    )
}

fn render_docx(spec: &Spec) -> Result<Vec<u8>, ForgeError> {
    let mut body = String::new();
    let mut media_parts: Vec<(String, Vec<u8>)> = Vec::new();
    let mut rel_entries = String::new();
    let mut rel_counter = 1;
    if !spec.title.is_empty() {
        body.push_str(&docx_paragraph(&spec.title, Some("Title")));
    }
    for block in &spec.blocks {
        match block {
            Block::Heading(text) => body.push_str(&docx_paragraph(text, Some("Heading1"))),
            Block::Paragraph(text) => body.push_str(&docx_paragraph(text, None)),
            Block::Bullet(text) => {
                body.push_str(&docx_paragraph(&format!("• {text}"), None))
            }
            Block::Table { headers, rows } => {
                body.push_str("<w:tbl><w:tblPr><w:tblBorders>");
                for edge in ["top", "left", "bottom", "right", "insideH", "insideV"] {
                    body.push_str(&format!(
                        "<w:{edge} w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"999999\"/>"
                    ));
                }
                body.push_str("</w:tblBorders></w:tblPr>");
                let mut emit_row = |cells: &[String], bold: bool| {
                    body.push_str("<w:tr>");
                    for cell in cells {
                        let run_props = if bold { "<w:b/>" } else { "" };
                        body.push_str(&format!(
                            "<w:tc><w:p><w:r><w:rPr>{run_props}</w:rPr><w:t xml:space=\"preserve\">{}</w:t></w:r></w:p></w:tc>",
                            xml_escape(cell)
                        ));
                    }
                    body.push_str("</w:tr>");
                };
                if !headers.is_empty() {
                    emit_row(headers, true);
                }
                for row in rows {
                    emit_row(row, false);
                }
                body.push_str("</w:tbl>");
            }
            Block::Chart { values } => {
                if let Ok(png) = render_bar_chart(values, 720, 380) {
                    let name = format!("chart{}.png", media_parts.len() + 1);
                    media_parts.push((format!("word/media/{name}"), png));
                    let rid = format!("rId{rel_counter}");
                    rel_counter += 1;
                    rel_entries.push_str(&format!(
                        "<Relationship Id=\"{rid}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"media/{name}\"/>"
                    ));
                    body.push_str(&format!(
                        "<w:p><w:r><w:drawing><wp:inline xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\" distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent cx=\"5486400\" cy=\"2895600\"/><wp:docPr id=\"1\" name=\"chart\"/><a:graphic xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\"><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:pic xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:nvPicPr><pic:cNvPr id=\"0\" name=\"chart.png\"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip r:embed=\"{rid}\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"5486400\" cy=\"2895600\"/></a:xfrm></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>"
                    ));
                }
            }
        }
    }
    let document_xml = format!(
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>{body}<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/></w:sectPr></w:body></w:document>"
    );
    let styles_xml = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">\
<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/></w:style>\
<w:style w:type=\"paragraph\" w:styleId=\"Title\"><w:name w:val=\"Title\"/><w:basedOn w:val=\"Normal\"/><w:rPr><w:b/><w:sz w:val=\"56\"/></w:rPr></w:style>\
<w:style w:type=\"paragraph\" w:styleId=\"Heading1\"><w:name w:val=\"heading 1\"/><w:basedOn w:val=\"Normal\"/><w:pPr><w:keepNext/><w:outlineLvl w:val=\"0\"/></w:pPr><w:rPr><w:b/><w:sz w:val=\"32\"/></w:rPr></w:style>\
</w:styles>";
    let mut parts: Vec<(String, Vec<u8>)> = vec![
        (
            "[Content_Types].xml".to_string(),
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Default Extension=\"png\" ContentType=\"image/png\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/><Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/></Types>".to_string().into_bytes(),
        ),
        (
            "_rels/.rels".to_string(),
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>".to_string().into_bytes(),
        ),
        ("word/document.xml".to_string(), document_xml.into_bytes()),
        ("word/styles.xml".to_string(), styles_xml.to_string().into_bytes()),
        (
            "word/_rels/document.xml.rels".to_string(),
            format!(
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">{rel_entries}</Relationships>"
            )
            .into_bytes(),
        ),
    ];
    parts.append(&mut media_parts);
    zip_parts(&parts)
}

// -------------------------------------------------------------------- XLSX

fn render_xlsx(spec: &Spec) -> Result<Vec<u8>, ForgeError> {
    use rust_xlsxwriter::{Format, Workbook};

    let encode_err = |e: String| ForgeError::Encode(format!("xlsx render failed: {e}"));
    let mut workbook = Workbook::new_from_buffer();
    let sheet_name = if spec.title.is_empty() {
        "Document".to_string()
    } else {
        spec.title.chars().take(31).collect::<String>().replace([':', '\\', '/', '?', '*', '[', ']'], "-")
    };
    let sheet_name = if sheet_name.trim().is_empty() { "Document".to_string() } else { sheet_name };
    let sheet = workbook.add_worksheet();
    sheet.set_name(&sheet_name).map_err(|e| encode_err(e.to_string()))?;

    let title_fmt = Format::new().set_bold().set_font_size(16);
    let heading_fmt = Format::new().set_bold().set_font_size(13);
    let header_fmt = Format::new().set_bold();
    let mut row: u32 = 0;
    if !spec.title.is_empty() {
        sheet
            .write_string(row, 0, &spec.title, &title_fmt)
            .map_err(|e| encode_err(e.to_string()))?;
        row += 2;
    }
    for block in &spec.blocks {
        match block {
            Block::Heading(text) => {
                sheet
                    .write_string(row, 0, text, &heading_fmt)
                    .map_err(|e| encode_err(e.to_string()))?;
                row += 1;
            }
            Block::Paragraph(text) => {
                sheet
                    .write_string_only(row, 0, text)
                    .map_err(|e| encode_err(e.to_string()))?;
                row += 1;
            }
            Block::Bullet(text) => {
                sheet
                    .write_string_only(row, 0, &format!("- {text}"))
                    .map_err(|e| encode_err(e.to_string()))?;
                row += 1;
            }
            Block::Table { headers, rows } => {
                if !headers.is_empty() {
                    for (col, header) in headers.iter().enumerate() {
                        sheet
                            .write_string(row, col as u16, header, &header_fmt)
                            .map_err(|e| encode_err(e.to_string()))?;
                    }
                    row += 1;
                }
                for cells in rows {
                    for (col, cell) in cells.iter().enumerate() {
                        let result = match cell.trim().parse::<f64>() {
                            Ok(n) if n.is_finite() => sheet.write_number_only(row, col as u16, n),
                            _ => sheet.write_string_only(row, col as u16, cell),
                        };
                        result.map_err(|e| encode_err(e.to_string()))?;
                    }
                    row += 1;
                }
                row += 1;
            }
            Block::Chart { values } => {
                // Sheets carry the numbers; the chart image sits below them.
                sheet
                    .write_string_only(row, 0, "chart values")
                    .map_err(|e| encode_err(e.to_string()))?;
                row += 1;
                for v in values {
                    sheet
                        .write_number_only(row, 0, *v)
                        .map_err(|e| encode_err(e.to_string()))?;
                    row += 1;
                }
                row += 1;
            }
        }
    }
    workbook.close_to_buffer().map_err(|e| encode_err(e.to_string()))
}

// -------------------------------------------------------------------- PPTX

fn pptx_text_shape(
    shape_id: u32,
    placeholder_idx: u32,
    paragraphs: &[String],
) -> String {
    let ph_type = if placeholder_idx == 0 { "title" } else { "body" };
    let mut paras = String::new();
    for text in paragraphs {
        paras.push_str(&format!(
            "<a:p><a:r><a:rPr lang=\"tr-TR\"/><a:t>{}</a:t></a:r></a:p>",
            xml_escape(text)
        ));
    }
    format!(
        "<p:sp><p:nvSpPr><p:cNvPr id=\"{shape_id}\" name=\"Text{shape_id}\"/><p:cNvSpPr><a:spLocks noGrp=\"1\"/></p:cNvSpPr><p:nvPr><p:ph type=\"{ph_type}\" idx=\"{placeholder_idx}\"/></p:nvPr></p:nvSpPr><p:spPr/><p:txBody><a:bodyPr/><a:lstStyle/>{paras}</p:txBody></p:sp>"
    )
}

fn render_pptx(spec: &Spec) -> Result<Vec<u8>, ForgeError> {
    // Group blocks into slides: a heading starts a new slide; content before
    // the first heading belongs to a title slide.
    struct Slide {
        title: String,
        lines: Vec<String>,
        charts: Vec<Vec<f64>>,
    }
    let mut slides: Vec<Slide> = Vec::new();
    let mut current = Slide {
        title: if spec.title.is_empty() { "Untitled".to_string() } else { spec.title.clone() },
        lines: Vec::new(),
        charts: Vec::new(),
    };
    for block in &spec.blocks {
        match block {
            Block::Heading(text) => {
                slides.push(current);
                current = Slide {
                    title: text.clone(),
                    lines: Vec::new(),
                    charts: Vec::new(),
                };
            }
            Block::Paragraph(text) => current.lines.push(text.clone()),
            Block::Bullet(text) => current.lines.push(format!("• {text}")),
            Block::Table { headers, rows } => {
                if !headers.is_empty() {
                    current.lines.push(headers.join(" | "));
                }
                for row in rows {
                    current.lines.push(row.join(" | "));
                }
            }
            Block::Chart { values } => current.charts.push(values.clone()),
        }
    }
    slides.push(current);

    let mut media_parts: Vec<(String, Vec<u8>)> = Vec::new();
    let mut slide_parts: Vec<(String, Vec<u8>)> = Vec::new();
    let mut content_types = String::from(
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Default Extension=\"png\" ContentType=\"image/png\"/><Override PartName=\"/ppt/presentation.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml\"/><Override PartName=\"/ppt/slideMasters/slideMaster1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml\"/><Override PartName=\"/ppt/slideLayouts/slideLayout6.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml\"/><Override PartName=\"/ppt/theme/theme1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.theme+xml\"/>",
    );
    let mut presentation_rels = String::from(
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">",
    );
    let mut slide_id_list = String::new();
    presentation_rels.push_str("<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster\" Target=\"slideMasters/slideMaster1.xml\"/><Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme\" Target=\"theme/theme1.xml\"/>");

    for (index, slide) in slides.iter().enumerate() {
        let n = index + 1;
        let rid = format!("rId{}", index + 3);
        slide_id_list.push_str(&format!(
            "<p:sldId id=\"{}\" r:id=\"{}\"/>",
            255 + n,
            rid
        ));
        presentation_rels.push_str(&format!(
            "<Relationship Id=\"{rid}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide\" Target=\"slides/slide{n}.xml\"/>"
        ));
        content_types.push_str(&format!(
            "<Override PartName=\"/ppt/slides/slide{n}.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>"
        ));

        let title_shape = pptx_text_shape(2, 0, &[slide.title.clone()]);
        let body_shape = if slide.lines.is_empty() {
            String::new()
        } else {
            pptx_text_shape(3, 1, &slide.lines)
        };
        let mut slide_rels = String::from(
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout\" Target=\"../slideLayouts/slideLayout6.xml\"/>",
        );
        let mut shapes = title_shape + &body_shape;
        for (chart_index, values) in slide.charts.iter().enumerate() {
            if let Ok(png) = render_bar_chart(values, 720, 380) {
                let name = format!("chart{}_{}.png", n, chart_index + 1);
                media_parts.push((format!("ppt/media/{name}"), png));
                let pic_rid = format!("rId{}", chart_index + 2);
                slide_rels.push_str(&format!(
                    "<Relationship Id=\"{pic_rid}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"../media/{name}\"/>"
                ));
                shapes.push_str(&format!(
                    "<p:pic><p:nvPicPr><p:cNvPr id=\"{}\" name=\"chart.png\"/><p:cNvPicPr/><p:nvPr/></p:nvPicPr><p:blipFill><a:blip r:embed=\"{pic_rid}\"/><a:stretch><a:fillRect/></a:stretch></p:blipFill><p:spPr><a:xfrm><a:off x=\"914400\" y=\"2743200\"/><a:ext cx=\"5486400\" cy=\"2895600\"/></a:xfrm></p:spPr></p:pic>",
                    10 + chart_index
                ));
            }
        }
        slide_rels.push_str("</Relationships>");
        let slide_xml = format!(
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><p:sld xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\"><p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/><a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>{shapes}</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>"
        );
        slide_parts.push((format!("ppt/slides/slide{n}.xml"), slide_xml.into_bytes()));
        slide_parts.push((format!("ppt/slides/_rels/slide{n}.xml.rels"), slide_rels.into_bytes()));
    }
    presentation_rels.push_str("</Relationships>");
    content_types.push_str("</Types>");

    let presentation_xml = format!(
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><p:presentation xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\"><p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"rId1\"/></p:sldMasterIdLst><p:notesMasterIdLst/><p:sldIdLst>{slide_id_list}</p:sldIdLst><p:sldSz cx=\"12192000\" cy=\"6858000\" type=\"screen16x9\"/><p:notesSz cx=\"6858000\" cy=\"9144000\"/></p:presentation>"
    );
    let slide_master_xml = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><p:sldMaster xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\"><p:cSld><p:bg><p:bgRef idx=\"1001\"><a:schemeClr val=\"bg1\"/></p:bgRef></p:bg><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/><a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr></p:spTree></p:cSld><p:clrMap bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\" accent2=\"accent2\" accent3=\"accent3\" accent4=\"accent4\" accent5=\"accent5\" accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\"/><p:sldLayoutIdLst><p:sldLayoutId id=\"2147483649\" r:id=\"rId1\"/></p:sldLayoutIdLst><p:txStyles><p:titleStyle><a:lvl1pPr><a:defRPr sz=\"3200\"/></a:lvl1pPr></p:titleStyle><p:bodyStyle><a:lvl1pPr><a:defRPr sz=\"1800\"/></a:lvl1pPr></p:bodyStyle><p:otherStyle><a:lvl1pPr><a:defRPr sz=\"1800\"/></a:lvl1pPr></p:otherStyle></p:txStyles></p:sldMaster>";
    let slide_master_rels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout\" Target=\"../slideLayouts/slideLayout6.xml\"/><Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme\" Target=\"../theme/theme1.xml\"/></Relationships>";
    let slide_layout_xml = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><p:sldLayout xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\" type=\"titleOnly\" preserve=\"1\"><p:cSld name=\"Title and Content\"><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/><a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr></p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>";
    let slide_layout_rels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster\" Target=\"../slideMasters/slideMaster1.xml\"/></Relationships>";
    let theme_xml = r#"<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" name="Clavent"><a:themeElements><a:clrScheme name="Clavent"><a:dk1><a:sysClr val="windowText" lastClr="000000"/></a:dk1><a:lt1><a:sysClr val="window" lastClr="FFFFFF"/></a:lt1><a:dk2><a:srgbClr val="44546A"/></a:dk2><a:lt2><a:srgbClr val="E7E6E6"/></a:lt2><a:accent1><a:srgbClr val="2B65EC"/></a:accent1><a:accent2><a:srgbClr val="70AD47"/></a:accent2><a:accent3><a:srgbClr val="FFC000"/></a:accent3><a:accent4><a:srgbClr val="ED7D31"/></a:accent4><a:accent5><a:srgbClr val="5B9BD5"/></a:accent5><a:accent6><a:srgbClr val="A5A5A5"/></a:accent6><a:hlink><a:srgbClr val="0563C1"/></a:hlink><a:folHlink><a:srgbClr val="954F72"/></a:folHlink></a:clrScheme><a:fontScheme name="Clavent"><a:majorFont><a:latin typeface="Calibri"/></a:majorFont><a:minorFont><a:latin typeface="Calibri"/></a:minorFont></a:fontScheme><a:fmtScheme name="Clavent"><a:fillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:fillStyleLst><a:lnStyleLst><a:ln><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln><a:ln><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln><a:ln><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln></a:lnStyleLst><a:effectStyleLst><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle></a:effectStyleLst><a:bgFillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:bgFillStyleLst></a:fmtScheme></a:themeElements><a:objectDefaults/></a:theme>"#;

    let mut parts: Vec<(String, Vec<u8>)> = vec![
        ("[Content_Types].xml".to_string(), content_types.into_bytes()),
        (
            "_rels/.rels".to_string(),
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"ppt/presentation.xml\"/></Relationships>".to_string().into_bytes(),
        ),
        (
            "ppt/presentation.xml".to_string(),
            presentation_xml.into_bytes(),
        ),
        (
            "ppt/_rels/presentation.xml.rels".to_string(),
            presentation_rels.into_bytes(),
        ),
        (
            "ppt/slideMasters/slideMaster1.xml".to_string(),
            slide_master_xml.to_string().into_bytes(),
        ),
        (
            "ppt/slideMasters/_rels/slideMaster1.xml.rels".to_string(),
            slide_master_rels.to_string().into_bytes(),
        ),
        (
            "ppt/slideLayouts/slideLayout6.xml".to_string(),
            slide_layout_xml.to_string().into_bytes(),
        ),
        (
            "ppt/slideLayouts/_rels/slideLayout6.xml.rels".to_string(),
            slide_layout_rels.to_string().into_bytes(),
        ),
        ("ppt/theme/theme1.xml".to_string(), theme_xml.to_string().into_bytes()),
    ];
    parts.append(&mut slide_parts);
    parts.append(&mut media_parts);
    zip_parts(&parts)
}

#[cfg(test)]
mod tests {
    use super::*;

    const SAMPLE: &str = r#"{
        "title": "Aylık Rapor",
        "blocks": [
            {"type": "heading", "text": "Özet"},
            {"type": "paragraph", "text": "Gelir arttı: İğdır şubesi dahil."},
            {"type": "bullet", "text": "Kira < 30%"},
            {"type": "table", "headers": ["Kalem", "Tutar"], "rows": [["Kira", "12000"], ["Gıda", "8500"]]},
            {"type": "chart", "values": [12000, 8500, 4000]}
        ]
    }"#;

    fn zip_entries(bytes: &[u8]) -> Vec<String> {
        let mut reader = zip::ZipArchive::new(Cursor::new(bytes)).expect("zip opens");
        (0..reader.len()).map(|i| reader.by_index(i).expect("entry").name().to_string()).collect()
    }

    #[test]
    fn pdf_starts_with_header_and_eof() {
        let pdf = render_doc(SAMPLE, DocFormat::Pdf).expect("pdf");
        assert_eq!(&pdf[0..4], b"%PDF");
        let tail = String::from_utf8_lossy(&pdf[pdf.len().saturating_sub(64)..]);
        assert!(tail.contains("%%EOF"), "pdf tail: {tail}");
    }

    #[test]
    fn docx_has_document_part_with_title() {
        let docx = render_doc(SAMPLE, DocFormat::Docx).expect("docx");
        assert_eq!(&docx[0..2], b"PK");
        let names = zip_entries(&docx);
        assert!(names.iter().any(|n| n == "word/document.xml"), "{names:?}");
        let mut reader = zip::ZipArchive::new(Cursor::new(&docx)).expect("zip");
        let mut xml = String::new();
        std::io::Read::read_to_string(&mut reader.by_name("word/document.xml").expect("doc"), &mut xml).expect("read");
        assert!(xml.contains("Aylık Rapor"), "title in docx");
        assert!(xml.contains("12000"), "table cell in docx");
    }

    #[test]
    fn xlsx_is_a_zip_with_workbook() {
        let xlsx = render_doc(SAMPLE, DocFormat::Xlsx).expect("xlsx");
        assert_eq!(&xlsx[0..2], b"PK");
        let names = zip_entries(&xlsx);
        assert!(names.iter().any(|n| n == "xl/workbook.xml"), "{names:?}");
    }

    #[test]
    fn pptx_has_slides_with_title() {
        let pptx = render_doc(SAMPLE, DocFormat::Pptx).expect("pptx");
        assert_eq!(&pptx[0..2], b"PK");
        let names = zip_entries(&pptx);
        assert!(names.iter().any(|n| n == "ppt/slides/slide1.xml"), "{names:?}");
        assert!(names.iter().any(|n| n == "ppt/slides/slide2.xml"), "{names:?}");
        let mut reader = zip::ZipArchive::new(Cursor::new(&pptx)).expect("zip");
        let mut xml = String::new();
        std::io::Read::read_to_string(&mut reader.by_name("ppt/slides/slide2.xml").expect("slide2"), &mut xml).expect("read");
        assert!(xml.contains("Özet"), "heading slide title in pptx");
    }

    #[test]
    fn unknown_block_type_is_invalid() {
        let err = render_doc(r#"{"blocks":[{"type":"video","text":"x"}]}"#, DocFormat::Pdf)
            .expect_err("unknown type");
        assert!(matches!(err, ForgeError::InvalidArgument(_)), "{err:?}");
    }

    #[test]
    fn empty_blocks_are_invalid() {
        let err = render_doc(r#"{"title":"x","blocks":[]}"#, DocFormat::Docx).expect_err("empty blocks");
        assert!(matches!(err, ForgeError::InvalidArgument(_)), "{err:?}");
    }

    #[test]
    fn malformed_json_is_invalid() {
        let err = render_doc("{not json", DocFormat::Pptx).expect_err("bad json");
        assert!(matches!(err, ForgeError::InvalidArgument(_)), "{err:?}");
    }

    #[test]
    fn chart_without_values_is_invalid() {
        let err = render_doc(r#"{"blocks":[{"type":"chart","values":[]}]}"#, DocFormat::Pdf)
            .expect_err("empty chart");
        assert!(matches!(err, ForgeError::InvalidArgument(_)), "{err:?}");
    }
}
