//! GSMA RCS Universal Profile Auto-Configuration Server (ACS) provisioning.
//!
//! Implements GSMA RCC.07 / RCC.14 provisioning URL construction and
//! `<wap-provisioningdoc>` XML parsing into typed [`AcsProvisioningConfig`].

use std::collections::BTreeMap;

use quick_xml::events::Event;
use quick_xml::Reader;
use serde::{Deserialize, Serialize};

use crate::error::RcsError;

/// Parameters used to build a standard GSMA UP ACS HTTP/HTTPS provisioning request URL.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct AcsRequestParams {
    /// Carrier ACS endpoint (e.g. `https://config.rcs.mnc001.mcc001.pub.3gppnetwork.org/`).
    pub endpoint_url: String,
    /// Current configuration version stored on device (`"0"` for initial provisioning).
    pub vers: String,
    /// Provisioning XML format version (GSMA UP 2.7/3.0 uses `"5.1"`).
    pub provisioning_version: String,
    /// RCS specification version (GSMA UP 2.7–3.0 uses `"7.0"`).
    pub rcs_version: String,
    /// RCS Universal Profile string (e.g. `"UP_2.7"` or `"UP_3.0"`).
    pub rcs_profile: String,
    /// Client vendor identifier (e.g. `"VELA"`).
    pub client_vendor: String,
    /// Client software version (e.g. `"1.0.0"`).
    pub client_version: String,
    /// Device manufacturer.
    pub terminal_vendor: String,
    /// Device model.
    pub terminal_model: String,
    /// Device OS/firmware version.
    pub terminal_sw_version: String,
    /// Optional subscriber MSISDN (E.164).
    pub msisdn: Option<String>,
    /// Optional IMSI.
    pub imsi: Option<String>,
    /// Optional IMEI.
    pub imei: Option<String>,
    /// Optional one-time password from SMS OTP provisioning flow.
    pub otp: Option<String>,
    /// Optional previously issued ACS token.
    pub token: Option<String>,
}

impl Default for AcsRequestParams {
    fn default() -> Self {
        Self {
            endpoint_url: String::new(),
            vers: "0".to_string(),
            provisioning_version: "5.1".to_string(),
            rcs_version: "7.0".to_string(),
            rcs_profile: "UP_3.0".to_string(),
            client_vendor: "VELA".to_string(),
            client_version: "0.1.0".to_string(),
            terminal_vendor: "Android".to_string(),
            terminal_model: "Generic".to_string(),
            terminal_sw_version: "14".to_string(),
            msisdn: None,
            imsi: None,
            imei: None,
            otp: None,
            token: None,
        }
    }
}

/// Transport advertised by the ACS for SIP/IMS signaling.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum AcsSipTransport {
    Tcp,
    Tls,
    Udp,
    Unknown,
}

impl AcsSipTransport {
    pub fn from_token(value: &str) -> Self {
        match value.trim().to_ascii_lowercase().as_str() {
            "sipotls" | "tls" | "tcp/tls" => Self::Tls,
            "sipotcp" | "tcp" => Self::Tcp,
            "sipoudp" | "udp" => Self::Udp,
            _ => Self::Unknown,
        }
    }

    pub fn as_sip_via_token(&self) -> &'static str {
        match self {
            Self::Tls => "TLS",
            Self::Tcp | Self::Unknown => "TCP",
            Self::Udp => "UDP",
        }
    }
}

/// Typed representation of a GSMA `<wap-provisioningdoc>` document.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct AcsProvisioningConfig {
    /// Provisioning version returned by the ACS (`VERS` -> `version`).
    pub version: Option<i64>,
    /// Validity window in seconds (`VERS` -> `validity`).
    pub validity_secs: Option<u64>,
    /// Provisioning authentication token (`TOKEN` -> `token`).
    pub token: Option<String>,
    /// Home IMS domain (e.g. `ims.mnc001.mcc001.3gppnetwork.org`).
    pub ims_domain: Option<String>,
    /// IMS Public User Identity (`sip:+15551234567@ims...`).
    pub impu: Option<String>,
    /// IMS Private User Identity.
    pub impi: Option<String>,
    /// P-CSCF proxy hostname or IP address.
    pub p_cscf_host: Option<String>,
    /// P-CSCF proxy port (defaults to 5061 for TLS, 5060 for TCP/UDP if omitted).
    pub p_cscf_port: Option<u16>,
    /// SIP signaling transport.
    pub sip_transport: AcsSipTransport,
    /// Optional HTTP File Transfer content server upload URL (`ftHTTPCSURI`).
    pub http_ft_url: Option<String>,
    /// Optional HTTP File Transfer username (`ftHTTPCSUser`).
    pub http_ft_user: Option<String>,
    /// Optional HTTP File Transfer password (`ftHTTPCSPwd`).
    pub http_ft_password: Option<String>,
    /// Max HTTP file transfer size in bytes (from `MaxSizeFileTr` in KB when present).
    pub http_ft_max_size_bytes: Option<u64>,
    /// Max MSRP standalone/chat message size in bytes (`MaxSizeStandalone` / `maxSize1to1`).
    pub msrp_max_size_bytes: Option<u64>,
    /// Whether 1:1 chat service is authorized (`ChatAuth`).
    pub chat_auth: bool,
    /// Whether group chat service is authorized (`GroupChatAuth`).
    pub group_chat_auth: bool,
    /// Whether IM capability discovery is always-on (`imCapAlwaysON`).
    pub im_cap_always_on: bool,
    /// Raw parsed `<characteristic type="...">` -> `<parm name="..." value="..."/>` map.
    pub raw_characteristics: BTreeMap<String, BTreeMap<String, String>>,
}

impl Default for AcsProvisioningConfig {
    fn default() -> Self {
        Self {
            version: None,
            validity_secs: None,
            token: None,
            ims_domain: None,
            impu: None,
            impi: None,
            p_cscf_host: None,
            p_cscf_port: None,
            sip_transport: AcsSipTransport::Unknown,
            http_ft_url: None,
            http_ft_user: None,
            http_ft_password: None,
            http_ft_max_size_bytes: None,
            msrp_max_size_bytes: None,
            chat_auth: false,
            group_chat_auth: false,
            im_cap_always_on: false,
            raw_characteristics: BTreeMap::new(),
        }
    }
}

/// Builds a standard GSMA Universal Profile ACS HTTP/HTTPS GET URL.
pub fn build_acs_url(params: &AcsRequestParams) -> Result<String, RcsError> {
    let base = params.endpoint_url.trim();
    if base.is_empty() {
        return Err(RcsError::Acs("ACS endpoint_url cannot be empty".into()));
    }
    if !(base.starts_with("https://") || base.starts_with("http://")) {
        return Err(RcsError::Acs(format!(
            "ACS endpoint_url must use http:// or https://: {base}"
        )));
    }

    let mut pairs: Vec<(&str, &str)> = vec![
        ("vers", &params.vers),
        ("provisioning_version", &params.provisioning_version),
        ("rcs_version", &params.rcs_version),
        ("rcs_profile", &params.rcs_profile),
        ("client_vendor", &params.client_vendor),
        ("client_version", &params.client_version),
        ("terminal_vendor", &params.terminal_vendor),
        ("terminal_model", &params.terminal_model),
        ("terminal_sw_version", &params.terminal_sw_version),
    ];

    if let Some(ref msisdn) = params.msisdn {
        if !msisdn.is_empty() {
            pairs.push(("msisdn", msisdn));
        }
    }
    if let Some(ref imsi) = params.imsi {
        if !imsi.is_empty() {
            pairs.push(("IMSI", imsi));
        }
    }
    if let Some(ref imei) = params.imei {
        if !imei.is_empty() {
            pairs.push(("IMEI", imei));
        }
    }
    if let Some(ref otp) = params.otp {
        if !otp.is_empty() {
            pairs.push(("OTP", otp));
        }
    }
    if let Some(ref token) = params.token {
        if !token.is_empty() {
            pairs.push(("token", token));
        }
    }

    let query = pairs
        .into_iter()
        .map(|(k, v)| format!("{}={}", percent_encode(k), percent_encode(v)))
        .collect::<Vec<_>>()
        .join("&");

    let sep = if base.contains('?') { "&" } else { "?" };
    Ok(format!("{base}{sep}{query}"))
}

/// Parses a GSMA `<wap-provisioningdoc>` XML payload into [`AcsProvisioningConfig`].
pub fn parse_wap_provisioning_doc(xml: &str) -> Result<AcsProvisioningConfig, RcsError> {
    let mut reader = Reader::from_str(xml);
    reader.config_mut().trim_text(true);

    let mut stack: Vec<String> = Vec::new();
    let mut saw_root = false;
    let mut config = AcsProvisioningConfig::default();

    loop {
        match reader.read_event() {
            Ok(Event::Start(e)) => {
                let name = local_tag_name(e.name().as_ref());
                if name.eq_ignore_ascii_case("wap-provisioningdoc") {
                    saw_root = true;
                } else if name.eq_ignore_ascii_case("characteristic") {
                    let char_type = attr_value(&e, b"type", &reader)?.unwrap_or_default();
                    let normalized = if stack.is_empty() {
                        char_type
                    } else {
                        format!("{}/{}", stack.join("/"), char_type)
                    };
                    config
                        .raw_characteristics
                        .entry(normalized)
                        .or_default();
                    // Push just the segment name for path building.
                    let seg = attr_value(&e, b"type", &reader)?.unwrap_or_default();
                    stack.push(seg);
                } else if name.eq_ignore_ascii_case("parm") {
                    if let Some(p_name) = attr_value(&e, b"name", &reader)? {
                        let p_val = attr_value(&e, b"value", &reader)?.unwrap_or_default();
                        apply_parm(&mut config, &stack, &p_name, &p_val);
                    }
                }
            }
            Ok(Event::Empty(e)) => {
                let name = local_tag_name(e.name().as_ref());
                if name.eq_ignore_ascii_case("wap-provisioningdoc") {
                    saw_root = true;
                } else if name.eq_ignore_ascii_case("parm") {
                    if let Some(p_name) = attr_value(&e, b"name", &reader)? {
                        let p_val = attr_value(&e, b"value", &reader)?.unwrap_or_default();
                        apply_parm(&mut config, &stack, &p_name, &p_val);
                    }
                }
            }
            Ok(Event::End(e)) => {
                let name = local_tag_name(e.name().as_ref());
                if name.eq_ignore_ascii_case("characteristic") {
                    stack.pop();
                }
            }
            Ok(Event::Eof) => break,
            Err(err) => {
                return Err(RcsError::Acs(format!(
                    "failed to parse wap-provisioningdoc XML: {err}"
                )))
            }
            _ => {}
        }
    }

    if !saw_root {
        return Err(RcsError::Acs(
            "XML document missing <wap-provisioningdoc> root element".into(),
        ));
    }

    if config.p_cscf_port.is_none() && config.p_cscf_host.is_some() {
        config.p_cscf_port = Some(match config.sip_transport {
            AcsSipTransport::Tls => 5061,
            _ => 5060,
        });
    }

    Ok(config)
}

/// Fetches and parses a GSMA ACS configuration document asynchronously using `reqwest` (`rustls`).
pub async fn fetch_acs_config(
    params: &AcsRequestParams,
    client: &reqwest::Client,
) -> Result<AcsProvisioningConfig, RcsError> {
    let url = build_acs_url(params)?;
    let resp = client
        .get(&url)
        .header("Accept", "application/vnd.wap.connectivity-xml, text/xml, */*")
        .send()
        .await?;

    let status = resp.status();
    let body = resp.text().await?;
    if !status.is_success() {
        return Err(RcsError::Acs(format!(
            "ACS server returned HTTP {status}: {body}"
        )));
    }
    parse_wap_provisioning_doc(&body)
}

fn apply_parm(config: &mut AcsProvisioningConfig, stack: &[String], name: &str, value: &str) {
    let path = if stack.is_empty() {
        "ROOT".to_string()
    } else {
        stack.join("/")
    };
    config
        .raw_characteristics
        .entry(path)
        .or_default()
        .insert(name.to_string(), value.to_string());

    let section = stack
        .last()
        .map(|s| s.to_ascii_uppercase())
        .unwrap_or_default();
    let key = name.to_ascii_lowercase();

    match (section.as_str(), key.as_str()) {
        ("VERS", "version") => config.version = value.parse::<i64>().ok(),
        ("VERS", "validity") => config.validity_secs = value.parse::<u64>().ok(),
        ("TOKEN", "token") => {
            if !value.is_empty() {
                config.token = Some(value.to_string());
            }
        }
        (_, "home_network_domain_name") => {
            if !value.is_empty() {
                config.ims_domain = Some(value.to_string());
            }
        }
        (_, "public_user_identity") => {
            if !value.is_empty() {
                config.impu = Some(value.to_string());
            }
        }
        (_, "private_user_identity") => {
            if !value.is_empty() {
                config.impi = Some(value.to_string());
            }
        }
        (_, "address") | (_, "p-cscf-address") | (_, "proxy-address") => {
            if config.p_cscf_host.is_none() && !value.is_empty() {
                let (host, port) = split_host_port(value);
                config.p_cscf_host = Some(host);
                if port.is_some() && config.p_cscf_port.is_none() {
                    config.p_cscf_port = port;
                }
            }
        }
        (_, "port") | (_, "p-cscf-port") => {
            if let Ok(port) = value.parse::<u16>() {
                config.p_cscf_port = Some(port);
            }
        }
        (_, "pssignalling") | (_, "transport") | (_, "transport_type") => {
            let t = AcsSipTransport::from_token(value);
            if t != AcsSipTransport::Unknown {
                config.sip_transport = t;
            }
        }
        (_, "fthttpcsuri") => {
            if !value.is_empty() {
                config.http_ft_url = Some(value.to_string());
            }
        }
        (_, "fthttpcsuser") => {
            if !value.is_empty() {
                config.http_ft_user = Some(value.to_string());
            }
        }
        (_, "fthttpcspwd") => {
            if !value.is_empty() {
                config.http_ft_password = Some(value.to_string());
            }
        }
        (_, "maxsizefiletr") => {
            // GSMA defines MaxSizeFileTr in kilobytes.
            if let Ok(kb) = value.parse::<u64>() {
                config.http_ft_max_size_bytes = Some(kb.saturating_mul(1024));
            }
        }
        (_, "maxsize") | (_, "maxsizestandalone") | (_, "maxsize1to1") => {
            if let Ok(sz) = value.parse::<u64>() {
                config.msrp_max_size_bytes = Some(sz);
            }
        }
        (_, "chatauth") => config.chat_auth = parse_bool_flag(value),
        (_, "groupchatauth") => config.group_chat_auth = parse_bool_flag(value),
        (_, "imcapalwayson") => config.im_cap_always_on = parse_bool_flag(value),
        _ => {}
    }
}

fn parse_bool_flag(value: &str) -> bool {
    matches!(
        value.trim().to_ascii_lowercase().as_str(),
        "1" | "true" | "yes"
    )
}

fn split_host_port(value: &str) -> (String, Option<u16>) {
    let v = value.trim();
    if let Some(rest) = v.strip_prefix('[') {
        if let Some((host, after)) = rest.split_once(']') {
            let port = after.strip_prefix(':').and_then(|p| p.parse::<u16>().ok());
            return (host.to_string(), port);
        }
    }
    if v.matches(':').count() == 1 {
        if let Some((host, port_s)) = v.split_once(':') {
            if let Ok(port) = port_s.parse::<u16>() {
                return (host.to_string(), Some(port));
            }
        }
    }
    (v.to_string(), None)
}

fn local_tag_name(raw: &[u8]) -> String {
    let s = String::from_utf8_lossy(raw);
    match s.rsplit_once(':') {
        Some((_, local)) => local.to_string(),
        None => s.into_owned(),
    }
}

fn attr_value(
    e: &quick_xml::events::BytesStart<'_>,
    target: &[u8],
    reader: &Reader<&[u8]>,
) -> Result<Option<String>, RcsError> {
    for attr in e.attributes() {
        let attr = attr.map_err(|err| RcsError::Xml(err.to_string()))?;
        if attr.key.as_ref().eq_ignore_ascii_case(target) {
            let val = attr
                .decode_and_unescape_value(reader.decoder())
                .map_err(|err| RcsError::Xml(err.to_string()))?;
            return Ok(Some(val.into_owned()));
        }
    }
    Ok(None)
}

/// RFC 3986 unreserved-character percent encoder for query parameters.
pub fn percent_encode(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    for byte in input.bytes() {
        if byte.is_ascii_alphanumeric() || matches!(byte, b'-' | b'.' | b'_' | b'~') {
            out.push(byte as char);
        } else {
            out.push('%');
            out.push_str(&format!("{byte:02X}"));
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn builds_standard_acs_url() {
        let params = AcsRequestParams {
            endpoint_url: "https://config.rcs.example.org/".into(),
            msisdn: Some("+14155550100".into()),
            otp: Some("123456".into()),
            ..Default::default()
        };
        let url = build_acs_url(&params).unwrap();
        assert!(url.starts_with("https://config.rcs.example.org/?"));
        assert!(url.contains("provisioning_version=5.1"));
        assert!(url.contains("rcs_version=7.0"));
        assert!(url.contains("rcs_profile=UP_3.0"));
        assert!(url.contains("msisdn=%2B14155550100"));
        assert!(url.contains("OTP=123456"));
    }

    #[test]
    fn parses_wap_provisioningdoc() {
        let xml = r#"<?xml version="1.0"?>
<wap-provisioningdoc version="1.1">
  <characteristic type="VERS">
    <parm name="version" value="3"/>
    <parm name="validity" value="86400"/>
  </characteristic>
  <characteristic type="TOKEN">
    <parm name="token" value="tok-abc-123"/>
  </characteristic>
  <characteristic type="IMS">
    <parm name="Home_network_domain_name" value="ims.mnc001.mcc001.3gppnetwork.org"/>
    <parm name="Public_user_identity" value="sip:+14155550100@ims.mnc001.mcc001.3gppnetwork.org"/>
    <parm name="Private_user_identity" value="001010000000001@ims.mnc001.mcc001.3gppnetwork.org"/>
    <characteristic type="Ext">
      <characteristic type="P-CSCF_Address">
        <parm name="Address" value="pcscf.ims.example.org:5061"/>
      </characteristic>
    </characteristic>
    <parm name="psSignalling" value="SIPoTLS"/>
  </characteristic>
  <characteristic type="SERVICES">
    <parm name="ChatAuth" value="1"/>
    <parm name="GroupChatAuth" value="1"/>
    <parm name="imCapAlwaysON" value="1"/>
    <parm name="MaxSizeStandalone" value="131072"/>
    <parm name="MaxSizeFileTr" value="102400"/>
    <parm name="ftHTTPCSURI" value="https://ft.ims.example.org/upload"/>
    <parm name="ftHTTPCSUser" value="rcsuser"/>
    <parm name="ftHTTPCSPwd" value="secretpwd"/>
  </characteristic>
</wap-provisioningdoc>"#;

        let cfg = parse_wap_provisioning_doc(xml).unwrap();
        assert_eq!(cfg.version, Some(3));
        assert_eq!(cfg.validity_secs, Some(86400));
        assert_eq!(cfg.token.as_deref(), Some("tok-abc-123"));
        assert_eq!(cfg.ims_domain.as_deref(), Some("ims.mnc001.mcc001.3gppnetwork.org"));
        assert_eq!(cfg.p_cscf_host.as_deref(), Some("pcscf.ims.example.org"));
        assert_eq!(cfg.p_cscf_port, Some(5061));
        assert_eq!(cfg.sip_transport, AcsSipTransport::Tls);
        assert_eq!(cfg.http_ft_url.as_deref(), Some("https://ft.ims.example.org/upload"));
        assert_eq!(cfg.http_ft_max_size_bytes, Some(102400 * 1024));
        assert_eq!(cfg.msrp_max_size_bytes, Some(131072));
        assert!(cfg.chat_auth);
        assert!(cfg.group_chat_auth);
        assert!(cfg.im_cap_always_on);
    }
}
