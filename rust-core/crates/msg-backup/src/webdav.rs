use std::fmt;
use std::time::Duration;

use quick_xml::events::Event;
use quick_xml::Reader;
use reqwest::{header, redirect, Client, Method, StatusCode};
use serde::{Deserialize, Serialize};

use crate::{BackupError, Result};

#[derive(Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct WebDavConfig {
    pub base_url: String,
    pub username: String,
    pub password: String,
}

impl fmt::Debug for WebDavConfig {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("WebDavConfig")
            .field("base_url", &self.base_url)
            .field("username", &self.username)
            .field("password", &"[REDACTED]")
            .finish()
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct WebDavEntry {
    pub href: String,
    pub display_name: Option<String>,
    pub content_length: Option<u64>,
    pub last_modified: Option<String>,
    pub is_collection: bool,
}

/// Pure-Rust WebDAV client (`reqwest` + `rustls`) for user-owned Nextcloud/WebDAV backup sync.
#[derive(Clone)]
pub struct WebDavClient {
    http: Client,
    config: WebDavConfig,
}

impl WebDavClient {
    pub fn new(config: WebDavConfig) -> Result<Self> {
        if !config.base_url.trim().to_ascii_lowercase().starts_with("https://") {
            return Err(BackupError::Http(
                "WebDAV requires an https:// URL so credentials are never sent in plaintext".to_string(),
            ));
        }
        let http = Client::builder()
            .use_rustls_tls()
            .connect_timeout(Duration::from_secs(15))
            .timeout(Duration::from_secs(60))
            .redirect(redirect::Policy::none())
            .build()
            .map_err(|e| BackupError::Http(e.to_string()))?;
        Ok(Self { http, config })
    }

    pub fn resolve_url(&self, remote_path: &str) -> String {
        let base = self.config.base_url.trim_end_matches('/');
        let rel = remote_path.trim_start_matches('/');
        if rel.is_empty() {
            base.to_string()
        } else {
            format!("{base}/{rel}")
        }
    }

    /// Uploads an encrypted backup archive via HTTP `PUT`.
    pub async fn put_backup(&self, remote_path: &str, data: &[u8]) -> Result<()> {
        let url = self.resolve_url(remote_path);
        let resp = self
            .http
            .put(&url)
            .basic_auth(&self.config.username, Some(&self.config.password))
            .header(header::CONTENT_TYPE, "application/octet-stream")
            .body(data.to_vec())
            .send()
            .await
            .map_err(|e| BackupError::Http(e.to_string()))?;

        if !resp.status().is_success() {
            return Err(BackupError::Http(format!(
                "WebDAV PUT {url} failed with HTTP {}",
                resp.status()
            )));
        }
        Ok(())
    }

    /// Downloads an encrypted backup archive via HTTP `GET`.
    pub async fn get_backup(&self, remote_path: &str) -> Result<Vec<u8>> {
        let url = self.resolve_url(remote_path);
        let resp = self
            .http
            .get(&url)
            .basic_auth(&self.config.username, Some(&self.config.password))
            .send()
            .await
            .map_err(|e| BackupError::Http(e.to_string()))?;

        if !resp.status().is_success() {
            return Err(BackupError::Http(format!(
                "WebDAV GET {url} failed with HTTP {}",
                resp.status()
            )));
        }
        let bytes = resp
            .bytes()
            .await
            .map_err(|e| BackupError::Http(e.to_string()))?;
        Ok(bytes.to_vec())
    }

    /// Lists files and collections under `remote_dir` via HTTP `PROPFIND` (`Depth: 1`).
    pub async fn list_backups(&self, remote_dir: &str) -> Result<Vec<WebDavEntry>> {
        let url = self.resolve_url(remote_dir);
        let method = Method::from_bytes(b"PROPFIND")
            .map_err(|e| BackupError::Http(format!("invalid PROPFIND method: {e}")))?;
        const PROPFIND_BODY: &str = r#"<?xml version="1.0" encoding="utf-8" ?>
<d:propfind xmlns:d="DAV:">
  <d:prop>
    <d:displayname/>
    <d:getcontentlength/>
    <d:getlastmodified/>
    <d:resourcetype/>
  </d:prop>
</d:propfind>"#;

        let resp = self
            .http
            .request(method, &url)
            .basic_auth(&self.config.username, Some(&self.config.password))
            .header("Depth", "1")
            .header(header::CONTENT_TYPE, "application/xml; charset=utf-8")
            .body(PROPFIND_BODY)
            .send()
            .await
            .map_err(|e| BackupError::Http(e.to_string()))?;

        if resp.status() != StatusCode::MULTI_STATUS && !resp.status().is_success() {
            return Err(BackupError::Http(format!(
                "WebDAV PROPFIND {url} failed with HTTP {}",
                resp.status()
            )));
        }
        let xml = resp
            .text()
            .await
            .map_err(|e| BackupError::Http(e.to_string()))?;
        parse_propfind_xml(&xml)
    }
}

/// Parses a WebDAV `207 Multi-Status` XML body into `WebDavEntry` items.
pub fn parse_propfind_xml(xml: &str) -> Result<Vec<WebDavEntry>> {
    let mut reader = Reader::from_str(xml);
    reader.config_mut().trim_text(true);

    let mut entries = Vec::new();
    let mut current: Option<WebDavEntry> = None;
    let mut current_tag: Option<String> = None;
    let mut buf = Vec::new();

    loop {
        match reader.read_event_into(&mut buf) {
            Ok(Event::Start(e)) => {
                let name = local_tag_name(e.name().as_ref());
                match name.as_str() {
                    "response" => {
                        current = Some(WebDavEntry {
                            href: String::new(),
                            display_name: None,
                            content_length: None,
                            last_modified: None,
                            is_collection: false,
                        });
                    }
                    "collection" => {
                        if let Some(ref mut entry) = current {
                            entry.is_collection = true;
                        }
                    }
                    "href" | "displayname" | "getcontentlength" | "getlastmodified" => {
                        current_tag = Some(name);
                    }
                    _ => {}
                }
            }
            Ok(Event::Empty(e)) => {
                let name = local_tag_name(e.name().as_ref());
                if name == "collection" {
                    if let Some(ref mut entry) = current {
                        entry.is_collection = true;
                    }
                }
            }
            Ok(Event::Text(t)) => {
                if let (Some(ref mut entry), Some(ref tag)) = (&mut current, &current_tag) {
                    let val = t
                        .unescape()
                        .map_err(|e| BackupError::Xml(e.to_string()))?
                        .into_owned();
                    if !val.is_empty() {
                        match tag.as_str() {
                            "href" => entry.href = val,
                            "displayname" => entry.display_name = Some(val),
                            "getcontentlength" => {
                                entry.content_length = val.parse::<u64>().ok();
                            }
                            "getlastmodified" => entry.last_modified = Some(val),
                            _ => {}
                        }
                    }
                }
            }
            Ok(Event::End(e)) => {
                let name = local_tag_name(e.name().as_ref());
                if name == "response" {
                    if let Some(entry) = current.take() {
                        if !entry.href.is_empty() {
                            entries.push(entry);
                        }
                    }
                } else if current_tag.as_deref() == Some(name.as_str()) {
                    current_tag = None;
                }
            }
            Ok(Event::Eof) => break,
            Err(e) => return Err(BackupError::Xml(format!("WebDAV XML parse error: {e}"))),
            _ => {}
        }
        buf.clear();
    }

    Ok(entries)
}

fn local_tag_name(raw: &[u8]) -> String {
    let s = String::from_utf8_lossy(raw);
    match s.rsplit_once(':') {
        Some((_, local)) => local.to_ascii_lowercase(),
        None => s.to_ascii_lowercase(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn webdav_rejects_http_and_redacts_password() {
        let cfg = WebDavConfig {
            base_url: "http://insecure.example/dav".to_string(),
            username: "alice".to_string(),
            password: "super-secret-password".to_string(),
        };
        let dbg = format!("{cfg:?}");
        assert!(!dbg.contains("super-secret-password"));
        assert!(dbg.contains("[REDACTED]"));
        assert!(WebDavClient::new(cfg).is_err());

        let https_cfg = WebDavConfig {
            base_url: "https://secure.example/dav".to_string(),
            username: "alice".to_string(),
            password: "pw".to_string(),
        };
        assert!(WebDavClient::new(https_cfg).is_ok());
    }
}
