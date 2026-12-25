//! GSMA RCS Universal Profile 2.7 / 3.0 protocol engine.
//!
//! Modules:
//! - [`acs`]: Auto-Configuration Server provisioning URL & `<wap-provisioningdoc>` parser
//! - [`sip`]: RFC 3261 SIP parser/serializer, RFC 2617/7616 Digest auth, capability tags & SDP/MSRP
//! - [`msrp`]: RFC 4975 MSRP framing, chunking & out-of-order reassembly
//! - [`cpim`]: RFC 3862 CPIM envelope + GSMA UP 2.7 reply/reaction/edit/delete extensions
//! - [`imdn`]: RFC 5438 IMDN XML (`delivered`, `displayed`, `failed`)
//! - [`composing`]: RFC 3994 `application/im-iscomposing+xml` typing indicators
//! - [`http_ft`]: GSMA HTTP File Transfer XML descriptor & async upload/download
//! - [`mls_e2ee`]: GSMA UP 3.0 RFC 9420 MLS E2EE (`mls-rs` + pure RustCrypto)
//! - [`transport`]: Pluggable transports (`SipDelegateBridgeTransport`, `DirectImsTransport`,
//!   `MlsPeerRelayTransport`, `TransportRouter`)

pub mod acs;
pub mod composing;
pub mod cpim;
pub mod error;
pub mod http_ft;
pub mod imdn;
pub mod mls_e2ee;
pub mod msrp;
pub mod sip;
pub mod transport;

pub use acs::{
    build_acs_url, fetch_acs_config, parse_wap_provisioning_doc, AcsProvisioningConfig,
    AcsRequestParams, AcsSipTransport,
};
pub use composing::{
    build_is_composing_xml, parse_is_composing_xml, ComposingState, IsComposing,
    IS_COMPOSING_CONTENT_TYPE,
};
pub use cpim::{CpimMessage, CpimReferenceType};
pub use error::RcsError;
pub use http_ft::{
    build_http_ft_xml, download_file_http, parse_http_ft_xml, upload_file_http, HttpFtDescriptor,
    HttpFtFileInfo, HTTP_FT_CONTENT_TYPE,
};
pub use imdn::{
    build_imdn_xml, parse_imdn_xml, ImdnDisposition, ImdnNotification, IMDN_CONTENT_TYPE,
};
pub use mls_e2ee::{
    MlsCiphertextEnvelope, MlsCommitResult, MlsGroupSession, MlsGroupSnapshot, MlsParticipant,
    MlsParticipantSnapshot, DEFAULT_MLS_CIPHERSUITE,
};
pub use msrp::{
    build_ok_response, build_report_for_send, try_parse_msrp_message, MsrpByteRange, MsrpChunker,
    MsrpContinuation, MsrpMessage, MsrpMethod, MsrpReassembler, MsrpRequest, MsrpResponse,
    ReassembledMsrpMessage,
};
pub use sip::{
    build_sdp_msrp, compute_digest_authorization, expand_compact_header, parse_digest_challenge,
    parse_sdp_msrp, try_parse_sip_message, DigestAlgorithm, DigestChallenge, SdpMsrpSession,
    SipHeader, SipMessage, SipMethod, SipRequest, SipResponse, CAP_IARI_CHATBOT, CAP_IARI_MLS_E2EE,
    CAP_IARI_RCSE_FT_HTTP, CAP_IARI_RCSE_IM, CAP_ICSI_CPM_FILE_TRANSFER, CAP_ICSI_CPM_LARGE_MSG,
    CAP_ICSI_CPM_MSG, CAP_ICSI_CPM_SESSION, GSMA_RCS_CAPABILITY_TAGS,
};
pub use transport::{
    DirectImsConfig, DirectImsTransport, MlsPeerRelayTransport, MsrpSessionClient,
    RcsCapabilityStatus, RcsSendReceipt, RcsTransport, RelayFrame, SipDelegateBridgeTransport,
    TransportRouter,
};
