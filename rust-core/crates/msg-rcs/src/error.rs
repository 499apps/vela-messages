use msg_domain::DomainError;
use thiserror::Error;

/// Unified error type for GSMA RCS Universal Profile 2.7 / 3.0 operations.
#[derive(Debug, Error)]
pub enum RcsError {
    #[error("ACS provisioning error: {0}")]
    Acs(String),
    #[error("SIP signaling error: {0}")]
    Sip(String),
    #[error("SDP error: {0}")]
    Sdp(String),
    #[error("MSRP framing error: {0}")]
    Msrp(String),
    #[error("CPIM envelope error: {0}")]
    Cpim(String),
    #[error("IMDN error: {0}")]
    Imdn(String),
    #[error("isComposing error: {0}")]
    Composing(String),
    #[error("HTTP file transfer error: {0}")]
    HttpFt(String),
    #[error("MLS E2EE error: {0}")]
    Mls(String),
    #[error("transport error: {0}")]
    Transport(String),
    #[error("transport unavailable: {0}")]
    Unavailable(String),
    #[error("HTTP error: {0}")]
    Http(String),
    #[error("XML error: {0}")]
    Xml(String),
    #[error("serialization error: {0}")]
    Serialization(String),
    #[error("invalid input: {0}")]
    InvalidInput(String),
    #[error("IO error: {0}")]
    Io(String),
}

impl From<std::io::Error> for RcsError {
    fn from(err: std::io::Error) -> Self {
        Self::Io(err.to_string())
    }
}

impl From<serde_json::Error> for RcsError {
    fn from(err: serde_json::Error) -> Self {
        Self::Serialization(err.to_string())
    }
}

impl From<reqwest::Error> for RcsError {
    fn from(err: reqwest::Error) -> Self {
        Self::Http(err.to_string())
    }
}

impl From<quick_xml::Error> for RcsError {
    fn from(err: quick_xml::Error) -> Self {
        Self::Xml(err.to_string())
    }
}

impl From<RcsError> for DomainError {
    fn from(err: RcsError) -> Self {
        match err {
            RcsError::Mls(msg) => DomainError::Crypto(msg),
            RcsError::Serialization(msg) => DomainError::Serialization(msg),
            RcsError::InvalidInput(msg) => DomainError::Validation(msg),
            RcsError::Io(msg) => DomainError::Io(msg),
            other => DomainError::Protocol(other.to_string()),
        }
    }
}
