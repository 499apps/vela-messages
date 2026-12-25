//! GSMA HTTP File Transfer XML codec (`application/vnd.gsma.rcs-ft-http+xml`)
//! and async HTTP upload/download helpers using `reqwest` (`rustls`).

use quick_xml::events::Event;
use quick_xml::Reader;
use reqwest::multipart::{Form, Part};
use serde::{Deserialize, Serialize};

use crate::error::RcsError;
use crate::imdn::xml_escape;

pub const HTTP_FT_CONTENT_TYPE: &str = "application/vnd.gsma.rcs-ft-http+xml";
pub const HTTP_FT_NAMESPACE: &str = "urn:gsma:params:xml:ns:rcs:rcs:fthttp";

/// Single `<file-info type="file|thumbnail">` entry inside a GSMA FT-HTTP descriptor.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct HttpFtFileInfo {
    pub file_size: u64,
    pub file_name: Option<String>,
    pub content_type: String,
    pub url: String,
    /// ISO-8601 / RFC 3339 validity expiry timestamp (`until` attribute on `<data>`).
    pub until: Option<String>,
    /// Optional audio/video duration in seconds (`am:playing-length`).
    pub playing_length: Option<u32>,
}

/// Complete `<file>` descriptor for GSMA HTTP File Transfer.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct HttpFtDescriptor {
    pub file_info: HttpFtFileInfo,
    pub thumbnail: Option<HttpFtFileInfo>,
}

/// Serializes an [`HttpFtDescriptor`] into GSMA `application/vnd.gsma.rcs-ft-http+xml`.
pub fn build_http_ft_xml(desc: &HttpFtDescriptor) -> String {
    let mut out = format!(
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?><file xmlns=\"{HTTP_FT_NAMESPACE}\">"
    );
    if let Some(ref thumb) = desc.thumbnail {
        out.push_str(&render_file_info("thumbnail", thumb));
    }
    out.push_str(&render_file_info("file", &desc.file_info));
    out.push_str("</file>");
    out
}

fn render_file_info(kind: &str, info: &HttpFtFileInfo) -> String {
    let mut out = format!("<file-info type=\"{kind}\">");
    out.push_str(&format!("<file-size>{}</file-size>", info.file_size));
    if let Some(ref name) = info.file_name {
        out.push_str(&format!("<file-name>{}</file-name>", xml_escape(name)));
    }
    out.push_str(&format!(
        "<content-type>{}</content-type>",
        xml_escape(&info.content_type)
    ));
    if let Some(len) = info.playing_length {
        out.push_str(&format!("<playing-length>{len}</playing-length>"));
    }
    match info.until {
        Some(ref until) => out.push_str(&format!(
            "<data url=\"{}\" until=\"{}\"/>",
            xml_escape(&info.url),
            xml_escape(until)
        )),
        None => out.push_str(&format!("<data url=\"{}\"/>", xml_escape(&info.url))),
    }
    out.push_str("</file-info>");
    out
}

/// Parses a GSMA `application/vnd.gsma.rcs-ft-http+xml` payload.
pub fn parse_http_ft_xml(xml: &str) -> Result<HttpFtDescriptor, RcsError> {
    let mut reader = Reader::from_str(xml);
    reader.config_mut().trim_text(true);

    let mut saw_root = false;
    let mut current_kind: Option<String> = None;
    let mut current_tag = String::new();
    let mut file_info: Option<HttpFtFileInfo> = None;
    let mut thumbnail: Option<HttpFtFileInfo> = None;

    // Scratch state for the active <file-info>.
    let mut file_size: Option<u64> = None;
    let mut file_name: Option<String> = None;
    let mut content_type: Option<String> = None;
    let mut url: Option<String> = None;
    let mut until: Option<String> = None;
    let mut playing_length: Option<u32> = None;

    loop {
        match reader.read_event() {
            Ok(Event::Start(e)) => {
                let tag = local_name(e.name().as_ref());
                if tag == "file" {
                    saw_root = true;
                } else if tag == "file-info" {
                    let kind = get_attr(&e, b"type", &reader)?.unwrap_or_else(|| "file".into());
                    current_kind = Some(kind.to_ascii_lowercase());
                    file_size = None;
                    file_name = None;
                    content_type = None;
                    url = None;
                    until = None;
                    playing_length = None;
                } else if tag == "data" {
                    url = get_attr(&e, b"url", &reader)?;
                    until = get_attr(&e, b"until", &reader)?;
                }
                current_tag = tag;
            }
            Ok(Event::Empty(e)) => {
                let tag = local_name(e.name().as_ref());
                if tag == "data" {
                    url = get_attr(&e, b"url", &reader)?;
                    until = get_attr(&e, b"until", &reader)?;
                }
            }
            Ok(Event::Text(t)) => {
                let text = t
                    .unescape()
                    .map_err(|e| RcsError::HttpFt(format!("XML unescape error: {e}")))?
                    .into_owned();
                if text.is_empty() {
                    continue;
                }
                match current_tag.as_str() {
                    "file-size" => {
                        file_size = Some(text.parse::<u64>().map_err(|e| {
                            RcsError::HttpFt(format!("invalid <file-size> '{text}': {e}"))
                        })?);
                    }
                    "file-name" => file_name = Some(text),
                    "content-type" => content_type = Some(text),
                    "playing-length" => playing_length = text.parse::<u32>().ok(),
                    _ => {}
                }
            }
            Ok(Event::End(e)) => {
                let tag = local_name(e.name().as_ref());
                if tag == "file-info" {
                    let kind = current_kind.take().unwrap_or_else(|| "file".into());
                    let entry = HttpFtFileInfo {
                        file_size: file_size.ok_or_else(|| {
                            RcsError::HttpFt(format!("file-info '{kind}' missing <file-size>"))
                        })?,
                        file_name: file_name.take(),
                        content_type: content_type.take().ok_or_else(|| {
                            RcsError::HttpFt(format!("file-info '{kind}' missing <content-type>"))
                        })?,
                        url: url.take().ok_or_else(|| {
                            RcsError::HttpFt(format!("file-info '{kind}' missing <data url=...>"))
                        })?,
                        until: until.take(),
                        playing_length: playing_length.take(),
                    };
                    if kind == "thumbnail" {
                        thumbnail = Some(entry);
                    } else {
                        file_info = Some(entry);
                    }
                }
                current_tag.clear();
            }
            Ok(Event::Eof) => break,
            Err(e) => return Err(RcsError::HttpFt(format!("invalid HTTP FT XML: {e}"))),
            _ => {}
        }
    }

    if !saw_root {
        return Err(RcsError::HttpFt("missing <file> root element".into()));
    }

    Ok(HttpFtDescriptor {
        file_info: file_info
            .ok_or_else(|| RcsError::HttpFt("missing <file-info type=\"file\">".into()))?,
        thumbnail,
    })
}

/// Uploads a file via GSMA HTTP File Transfer multipart POST and parses the returned XML descriptor.
pub async fn upload_file_http(
    client: &reqwest::Client,
    upload_url: &str,
    file_name: &str,
    content_type: &str,
    bytes: Vec<u8>,
    basic_auth: Option<(&str, &str)>,
) -> Result<HttpFtDescriptor, RcsError> {
    let part = Part::bytes(bytes)
        .file_name(file_name.to_string())
        .mime_str(content_type)
        .map_err(|e| RcsError::HttpFt(format!("invalid MIME type '{content_type}': {e}")))?;
    let form = Form::new().part("File", part);

    let mut req = client.post(upload_url).multipart(form);
    if let Some((user, pass)) = basic_auth {
        req = req.basic_auth(user, Some(pass));
    }

    let resp = req.send().await?;
    let status = resp.status();
    let body = resp.text().await?;
    if !status.is_success() {
        return Err(RcsError::HttpFt(format!(
            "HTTP FT upload failed ({status}): {body}"
        )));
    }
    parse_http_ft_xml(&body)
}

/// Downloads file bytes referenced by a GSMA HTTP File Transfer descriptor URL.
pub async fn download_file_http(
    client: &reqwest::Client,
    download_url: &str,
    basic_auth: Option<(&str, &str)>,
) -> Result<(Vec<u8>, Option<String>), RcsError> {
    let mut req = client.get(download_url);
    if let Some((user, pass)) = basic_auth {
        req = req.basic_auth(user, Some(pass));
    }
    let resp = req.send().await?;
    let status = resp.status();
    if !status.is_success() {
        let body = resp.text().await.unwrap_or_default();
        return Err(RcsError::HttpFt(format!(
            "HTTP FT download failed ({status}): {body}"
        )));
    }
    let content_type = resp
        .headers()
        .get(reqwest::header::CONTENT_TYPE)
        .and_then(|v| v.to_str().ok())
        .map(str::to_string);
    let data = resp.bytes().await?.to_vec();
    Ok((data, content_type))
}

fn local_name(raw: &[u8]) -> String {
    let s = String::from_utf8_lossy(raw);
    match s.rsplit_once(':') {
        Some((_, local)) => local.to_ascii_lowercase(),
        None => s.to_ascii_lowercase(),
    }
}

fn get_attr(
    e: &quick_xml::events::BytesStart<'_>,
    target: &[u8],
    reader: &Reader<&[u8]>,
) -> Result<Option<String>, RcsError> {
    for attr in e.attributes() {
        let attr = attr.map_err(|err| RcsError::HttpFt(err.to_string()))?;
        if attr.key.as_ref().eq_ignore_ascii_case(target) {
            let val = attr
                .decode_and_unescape_value(reader.decoder())
                .map_err(|err| RcsError::HttpFt(err.to_string()))?;
            return Ok(Some(val.into_owned()));
        }
    }
    Ok(None)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn http_ft_xml_roundtrip_with_thumbnail() {
        let desc = HttpFtDescriptor {
            thumbnail: Some(HttpFtFileInfo {
                file_size: 4096,
                file_name: Some("thumb.jpg".into()),
                content_type: "image/jpeg".into(),
                url: "https://ft.example.org/t/123".into(),
                until: Some("2027-01-01T00:00:00Z".into()),
                playing_length: None,
            }),
            file_info: HttpFtFileInfo {
                file_size: 204800,
                file_name: Some("photo.jpg".into()),
                content_type: "image/jpeg".into(),
                url: "https://ft.example.org/f/123".into(),
                until: Some("2027-01-01T00:00:00Z".into()),
                playing_length: None,
            },
        };
        let xml = build_http_ft_xml(&desc);
        let parsed = parse_http_ft_xml(&xml).unwrap();
        assert_eq!(parsed, desc);
    }
}
