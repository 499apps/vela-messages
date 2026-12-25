//! Pluggable RCS transports, honest capability status reporting, and graceful SMS fallback.
//!
//! Transports:
//! - [`SipDelegateBridgeTransport`]: Host-callback bridge for Android 12+ `SipDelegateManager`
//! - [`DirectImsTransport`]: Real Tokio TCP / TLS (`tokio-rustls`) SIP/IMS + MSRP client
//! - [`MlsPeerRelayTransport`]: Real `tokio-tungstenite` WebSocket relay for Vela-to-Vela MLS E2EE
//! - [`TransportRouter`]: Per-conversation transport selection with graceful SMS/MMS fallback

use std::collections::HashMap;
use std::future::Future;
use std::pin::Pin;
use std::sync::{Arc, Mutex};

use futures_util::{SinkExt, StreamExt};
use msg_domain::MessageTransport;
use serde::{Deserialize, Serialize};
use tokio::io::{AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt};
use tokio::net::TcpStream;
use tokio::sync::mpsc;
use tokio_rustls::rustls::{ClientConfig, RootCertStore};
use tokio_rustls::TlsConnector;
use tokio_tungstenite::tungstenite::Message as WsMessage;
use uuid::Uuid;

use crate::composing::{build_is_composing_xml, IsComposing, IS_COMPOSING_CONTENT_TYPE};
use crate::cpim::CpimMessage;
use crate::error::RcsError;
use crate::imdn::{build_imdn_xml, ImdnNotification, IMDN_CONTENT_TYPE};
use crate::mls_e2ee::MlsCiphertextEnvelope;
use crate::msrp::{
    build_ok_response, try_parse_msrp_message, MsrpChunker, MsrpMessage, MsrpReassembler,
    ReassembledMsrpMessage,
};
use crate::sip::{
    build_sdp_msrp, compute_digest_authorization, parse_digest_challenge, parse_sdp_msrp,
    try_parse_sip_message, SdpMsrpSession, SipMessage, SipMethod, SipRequest, SipResponse,
    GSMA_RCS_CAPABILITY_TAGS,
};

pub type BoxFuture<'a, T> = Pin<Box<dyn Future<Output = T> + Send + 'a>>;

/// Honest runtime capability status for RCS transports.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "status", rename_all = "snake_case")]
pub enum RcsCapabilityStatus {
    AndroidSipDelegateActive,
    AndroidSipDelegateUnavailable { reason: String },
    DirectImsRegistered { domain: String, expires_secs: u64 },
    MlsPeerConnected { relay_url: String },
    SmsFallbackOnly { reason: String },
}

/// Receipt returned after sending an outbound RCS message over a transport.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RcsSendReceipt {
    pub message_id: String,
    pub transport: MessageTransport,
    pub remote_status: Option<u16>,
}

/// Unified async transport trait implemented by every RCS transport backend.
pub trait RcsTransport: Send + Sync {
    fn transport_kind(&self) -> MessageTransport;
    fn status(&self) -> RcsCapabilityStatus;
    fn is_available(&self) -> bool;

    fn send_cpim<'a>(
        &'a self,
        recipient: &'a str,
        cpim: &'a CpimMessage,
    ) -> BoxFuture<'a, Result<RcsSendReceipt, RcsError>>;

    fn send_imdn<'a>(
        &'a self,
        recipient: &'a str,
        imdn: &'a ImdnNotification,
    ) -> BoxFuture<'a, Result<RcsSendReceipt, RcsError>>;

    fn send_composing<'a>(
        &'a self,
        recipient: &'a str,
        composing: &'a IsComposing,
    ) -> BoxFuture<'a, Result<RcsSendReceipt, RcsError>>;
}

// ============================================================================
// 1. Android 12+ SipDelegateManager Bridge Transport
// ============================================================================

pub type SipOutboundCallback = Arc<dyn Fn(String) -> Result<(), RcsError> + Send + Sync>;

/// Hook-based transport bridging Rust SIP/CPIM framing to Android 12+ `SipDelegateManager`.
///
/// Outbound raw SIP strings are handed to the registered host callback (Kotlin/JNI),
/// while inbound raw SIP strings enter via [`Self::on_sip_message_received`].
pub struct SipDelegateBridgeTransport {
    local_uri: String,
    domain: String,
    outbound_cb: Mutex<Option<SipOutboundCallback>>,
    inbound_tx: mpsc::UnboundedSender<SipMessage>,
    inbound_rx: tokio::sync::Mutex<mpsc::UnboundedReceiver<SipMessage>>,
    availability: Mutex<RcsCapabilityStatus>,
}

impl SipDelegateBridgeTransport {
    pub fn new(local_uri: impl Into<String>, domain: impl Into<String>) -> Self {
        let (inbound_tx, inbound_rx) = mpsc::unbounded_channel();
        Self {
            local_uri: local_uri.into(),
            domain: domain.into(),
            outbound_cb: Mutex::new(None),
            inbound_tx,
            inbound_rx: tokio::sync::Mutex::new(inbound_rx),
            availability: Mutex::new(RcsCapabilityStatus::AndroidSipDelegateUnavailable {
                reason: "SipDelegate callback not yet attached".to_string(),
            }),
        }
    }

    pub fn set_outbound_callback(&self, cb: SipOutboundCallback) {
        *self.outbound_cb.lock().unwrap() = Some(cb);
        *self.availability.lock().unwrap() = RcsCapabilityStatus::AndroidSipDelegateActive;
    }

    pub fn set_unavailable(&self, reason: impl Into<String>) {
        *self.availability.lock().unwrap() = RcsCapabilityStatus::AndroidSipDelegateUnavailable {
            reason: reason.into(),
        };
    }

    /// Ingests an inbound raw SIP wire string delivered by Android's `SipDelegateMessageCallback`.
    pub fn on_sip_message_received(&self, raw_sip: &str) -> Result<SipMessage, RcsError> {
        let msg = SipMessage::parse(raw_sip.as_bytes())?;
        self.inbound_tx
            .send(msg.clone())
            .map_err(|e| RcsError::Transport(format!("inbound channel closed: {e}")))?;
        Ok(msg)
    }

    /// Pops the next parsed inbound SIP message if one is queued.
    pub async fn recv_sip_message(&self) -> Option<SipMessage> {
        self.inbound_rx.lock().await.recv().await
    }

    fn emit_sip_message(&self, recipient: &str, content_type: &str, body: Vec<u8>) -> Result<(), RcsError> {
        let cb = self
            .outbound_cb
            .lock()
            .unwrap()
            .clone()
            .ok_or_else(|| RcsError::Unavailable("SipDelegate outbound callback not set".into()))?;
        let mut req = SipRequest::new(SipMethod::Message, recipient);
        req.header("Via", format!("SIP/2.0/TLS {};branch=z9hG4bK{}", self.domain, short_id()));
        req.header("From", format!("<{}>;tag={}", self.local_uri, short_id()));
        req.header("To", format!("<{recipient}>"));
        req.header("Call-ID", format!("{}@{}", Uuid::new_v4(), self.domain));
        req.header("CSeq", "1 MESSAGE");
        req.header("Max-Forwards", "70");
        let req = req.with_body(content_type, body);
        cb(req.to_wire_string()?)
    }
}

impl RcsTransport for SipDelegateBridgeTransport {
    fn transport_kind(&self) -> MessageTransport {
        MessageTransport::RcsIms
    }

    fn status(&self) -> RcsCapabilityStatus {
        self.availability.lock().unwrap().clone()
    }

    fn is_available(&self) -> bool {
        matches!(
            *self.availability.lock().unwrap(),
            RcsCapabilityStatus::AndroidSipDelegateActive
        )
    }

    fn send_cpim<'a>(
        &'a self,
        recipient: &'a str,
        cpim: &'a CpimMessage,
    ) -> BoxFuture<'a, Result<RcsSendReceipt, RcsError>> {
        let msg_id = cpim.message_id.clone().unwrap_or_else(|| Uuid::new_v4().to_string());
        let body = cpim.to_bytes();
        Box::pin(async move {
            self.emit_sip_message(recipient, "message/cpim", body)?;
            Ok(RcsSendReceipt {
                message_id: msg_id,
                transport: MessageTransport::RcsIms,
                remote_status: None,
            })
        })
    }

    fn send_imdn<'a>(
        &'a self,
        recipient: &'a str,
        imdn: &'a ImdnNotification,
    ) -> BoxFuture<'a, Result<RcsSendReceipt, RcsError>> {
        let xml = build_imdn_xml(imdn).into_bytes();
        let msg_id = imdn.message_id.clone();
        Box::pin(async move {
            self.emit_sip_message(recipient, IMDN_CONTENT_TYPE, xml)?;
            Ok(RcsSendReceipt {
                message_id: msg_id,
                transport: MessageTransport::RcsIms,
                remote_status: None,
            })
        })
    }

    fn send_composing<'a>(
        &'a self,
        recipient: &'a str,
        composing: &'a IsComposing,
    ) -> BoxFuture<'a, Result<RcsSendReceipt, RcsError>> {
        let xml = build_is_composing_xml(composing).into_bytes();
        Box::pin(async move {
            self.emit_sip_message(recipient, IS_COMPOSING_CONTENT_TYPE, xml)?;
            Ok(RcsSendReceipt {
                message_id: Uuid::new_v4().to_string(),
                transport: MessageTransport::RcsIms,
                remote_status: None,
            })
        })
    }
}

// ============================================================================
// 2. Direct SIP/IMS + MSRP TCP/TLS Transport
// ============================================================================

/// Configuration for [`DirectImsTransport`].
#[derive(Debug, Clone)]
pub struct DirectImsConfig {
    pub p_cscf_host: String,
    pub p_cscf_port: u16,
    pub use_tls: bool,
    pub ims_domain: String,
    pub impu: String,
    pub impi: String,
    pub password: String,
    pub local_host: String,
    pub local_port: u16,
    pub msrp_chunk_size: usize,
    pub register_expires_secs: u64,
}

/// Active TCP or TLS byte stream abstraction.
trait AsyncStream: AsyncRead + AsyncWrite + Unpin + Send {}
impl<T: AsyncRead + AsyncWrite + Unpin + Send> AsyncStream for T {}

/// Established MSRP session handle returned by [`DirectImsTransport::invite_msrp_session`].
pub struct MsrpSessionClient {
    stream: Box<dyn AsyncStream>,
    local_path: String,
    remote_path: String,
    chunker: MsrpChunker,
    reassembler: MsrpReassembler,
    read_buf: Vec<u8>,
}

impl MsrpSessionClient {
    pub async fn connect_tcp(
        addr: &str,
        local_path: String,
        remote_path: String,
        chunk_size: usize,
    ) -> Result<Self, RcsError> {
        let stream = TcpStream::connect(addr).await?;
        Ok(Self {
            stream: Box::new(stream),
            local_path,
            remote_path,
            chunker: MsrpChunker::new(chunk_size),
            reassembler: MsrpReassembler::default(),
            read_buf: Vec::new(),
        })
    }

    /// Sends a CPIM envelope across MSRP using chunked `SEND` frames and waits for `200 OK` per chunk.
    pub async fn send_cpim(&mut self, cpim: &CpimMessage) -> Result<String, RcsError> {
        let msg_id = cpim.message_id.clone().unwrap_or_else(|| Uuid::new_v4().to_string());
        let bytes = cpim.to_bytes();
        let chunks = self.chunker.chunk_send(
            &self.remote_path,
            &self.local_path,
            &msg_id,
            "message/cpim",
            &bytes,
            true,
        );
        for chunk in chunks {
            self.stream.write_all(&chunk.to_bytes()).await?;
            self.stream.flush().await?;
            let resp = self.read_next_message().await?;
            match resp {
                MsrpMessage::Response(r) if (200..300).contains(&r.status_code) => {}
                MsrpMessage::Response(r) => {
                    return Err(RcsError::Msrp(format!(
                        "MSRP SEND rejected: {} {}",
                        r.status_code, r.comment
                    )));
                }
                other => {
                    return Err(RcsError::Msrp(format!(
                        "expected MSRP response, got {other:?}"
                    )));
                }
            }
        }
        Ok(msg_id)
    }

    /// Receives MSRP chunks until one complete message is reassembled, replying `200 OK` per chunk.
    pub async fn receive_message(&mut self) -> Result<ReassembledMsrpMessage, RcsError> {
        loop {
            match self.read_next_message().await? {
                MsrpMessage::Request(req) => {
                    let ok = build_ok_response(&req);
                    self.stream.write_all(&ok.to_bytes()).await?;
                    self.stream.flush().await?;
                    if let Some(done) = self.reassembler.push(&req)? {
                        return Ok(done);
                    }
                }
                MsrpMessage::Response(_) => continue,
            }
        }
    }

    async fn read_next_message(&mut self) -> Result<MsrpMessage, RcsError> {
        loop {
            if let Some((msg, consumed)) = try_parse_msrp_message(&self.read_buf)? {
                self.read_buf.drain(..consumed);
                return Ok(msg);
            }
            let mut tmp = [0u8; 4096];
            let n = self.stream.read(&mut tmp).await?;
            if n == 0 {
                return Err(RcsError::Msrp("MSRP stream closed by peer".into()));
            }
            self.read_buf.extend_from_slice(&tmp[..n]);
        }
    }
}

/// Real Tokio TCP (and TLS via `tokio-rustls`) direct SIP/IMS client.
pub struct DirectImsTransport {
    config: DirectImsConfig,
    stream: tokio::sync::Mutex<Option<Box<dyn AsyncStream>>>,
    read_buf: tokio::sync::Mutex<Vec<u8>>,
    cseq: Mutex<u32>,
    status: Mutex<RcsCapabilityStatus>,
    tls_config: Option<Arc<ClientConfig>>,
}

impl DirectImsTransport {
    pub fn new(config: DirectImsConfig, tls_config: Option<Arc<ClientConfig>>) -> Self {
        Self {
            config,
            stream: tokio::sync::Mutex::new(None),
            read_buf: tokio::sync::Mutex::new(Vec::new()),
            cseq: Mutex::new(0),
            status: Mutex::new(RcsCapabilityStatus::SmsFallbackOnly {
                reason: "Direct IMS not registered".to_string(),
            }),
            tls_config,
        }
    }

    fn next_cseq(&self) -> u32 {
        let mut guard = self.cseq.lock().unwrap();
        *guard += 1;
        *guard
    }

    fn via_header(&self) -> String {
        let proto = if self.config.use_tls { "TLS" } else { "TCP" };
        format!(
            "SIP/2.0/{proto} {}:{};branch=z9hG4bK{}",
            self.config.local_host,
            self.config.local_port,
            short_id()
        )
    }

    fn contact_header(&self) -> String {
        let caps = GSMA_RCS_CAPABILITY_TAGS.join(";");
        format!(
            "<sip:{}:{}>;{caps}",
            self.config.local_host, self.config.local_port
        )
    }

    pub async fn connect(&self) -> Result<(), RcsError> {
        let addr = format!("{}:{}", self.config.p_cscf_host, self.config.p_cscf_port);
        let tcp = TcpStream::connect(&addr).await?;
        let boxed: Box<dyn AsyncStream> = if self.config.use_tls {
            let cfg = match self.tls_config.clone() {
                Some(c) => c,
                None => default_rustls_client_config()?,
            };
            let connector = TlsConnector::from(cfg);
            let server_name = rustls::pki_types::ServerName::try_from(
                self.config.p_cscf_host.clone(),
            )
            .map_err(|e| RcsError::Transport(format!("invalid TLS server name: {e}")))?;
            let tls = connector.connect(server_name, tcp).await?;
            Box::new(tls)
        } else {
            Box::new(tcp)
        };
        *self.stream.lock().await = Some(boxed);
        Ok(())
    }

    /// Performs SIP `REGISTER` with automatic RFC 2617 / 7616 `401`/`407` Digest challenge-response.
    pub async fn register(&self) -> Result<SipResponse, RcsError> {
        if self.stream.lock().await.is_none() {
            self.connect().await?;
        }
        let call_id = format!("{}@{}", Uuid::new_v4(), self.config.ims_domain);
        let from_tag = short_id();
        let req_uri = format!("sip:{}", self.config.ims_domain);

        let mut req1 = SipRequest::new(SipMethod::Register, &req_uri);
        req1.header("Via", self.via_header());
        req1.header("From", format!("<{}>;tag={from_tag}", self.config.impu));
        req1.header("To", format!("<{}>", self.config.impu));
        req1.header("Call-ID", &call_id);
        req1.header("CSeq", format!("{} REGISTER", self.next_cseq()));
        req1.header("Contact", self.contact_header());
        req1.header("Expires", self.config.register_expires_secs.to_string());
        req1.header("Max-Forwards", "70");

        let resp1 = self.send_and_recv_response(&req1).await?;
        let final_resp = if matches!(resp1.status_code, 401 | 407) {
            let chal_header = if resp1.status_code == 401 {
                resp1.get_header("WWW-Authenticate")
            } else {
                resp1.get_header("Proxy-Authenticate")
            }
            .ok_or_else(|| {
                RcsError::Sip(format!(
                    "REGISTER {} response missing Digest challenge header",
                    resp1.status_code
                ))
            })?;
            let challenge = parse_digest_challenge(chal_header)?;
            let cnonce = short_id();
            let auth_value = compute_digest_authorization(
                &challenge,
                &self.config.impi,
                &self.config.password,
                "REGISTER",
                &req_uri,
                &cnonce,
                1,
                None,
            )?;

            let mut req2 = SipRequest::new(SipMethod::Register, &req_uri);
            req2.header("Via", self.via_header());
            req2.header("From", format!("<{}>;tag={from_tag}", self.config.impu));
            req2.header("To", format!("<{}>", self.config.impu));
            req2.header("Call-ID", &call_id);
            req2.header("CSeq", format!("{} REGISTER", self.next_cseq()));
            req2.header("Contact", self.contact_header());
            req2.header("Expires", self.config.register_expires_secs.to_string());
            req2.header("Max-Forwards", "70");
            if resp1.status_code == 401 {
                req2.header("Authorization", auth_value);
            } else {
                req2.header("Proxy-Authorization", auth_value);
            }
            self.send_and_recv_response(&req2).await?
        } else {
            resp1
        };

        if final_resp.is_success() {
            *self.status.lock().unwrap() = RcsCapabilityStatus::DirectImsRegistered {
                domain: self.config.ims_domain.clone(),
                expires_secs: self.config.register_expires_secs,
            };
        }
        Ok(final_resp)
    }

    /// Exchanges RCS capability tags with a peer via SIP `OPTIONS`.
    pub async fn send_options(&self, target_uri: &str) -> Result<SipResponse, RcsError> {
        let mut req = SipRequest::new(SipMethod::Options, target_uri);
        req.header("Via", self.via_header());
        req.header("From", format!("<{}>;tag={}", self.config.impu, short_id()));
        req.header("To", format!("<{target_uri}>"));
        req.header("Call-ID", format!("{}@{}", Uuid::new_v4(), self.config.ims_domain));
        req.header("CSeq", format!("{} OPTIONS", self.next_cseq()));
        req.header("Contact", self.contact_header());
        req.header("Accept", "application/sdp");
        req.header("Max-Forwards", "70");
        self.send_and_recv_response(&req).await
    }

    /// Initiates a SIP `INVITE` with an SDP MSRP offer, parses the remote SDP answer,
    /// sends `ACK`, and opens an [`MsrpSessionClient`] to the answered MSRP endpoint.
    pub async fn invite_msrp_session(
        &self,
        target_uri: &str,
        local_offer: &SdpMsrpSession,
    ) -> Result<(MsrpSessionClient, SdpMsrpSession), RcsError> {
        let call_id = format!("{}@{}", Uuid::new_v4(), self.config.ims_domain);
        let from_tag = short_id();
        let cseq = self.next_cseq();

        let mut invite = SipRequest::new(SipMethod::Invite, target_uri);
        invite.header("Via", self.via_header());
        invite.header("From", format!("<{}>;tag={from_tag}", self.config.impu));
        invite.header("To", format!("<{target_uri}>"));
        invite.header("Call-ID", &call_id);
        invite.header("CSeq", format!("{cseq} INVITE"));
        invite.header("Contact", self.contact_header());
        invite.header("Max-Forwards", "70");
        let invite = invite.with_body("application/sdp", build_sdp_msrp(local_offer).into_bytes());

        let resp = self.send_and_recv_response(&invite).await?;
        if !resp.is_success() {
            return Err(RcsError::Sip(format!(
                "INVITE failed: {} {}",
                resp.status_code, resp.reason_phrase
            )));
        }
        let sdp_body = std::str::from_utf8(&resp.body)
            .map_err(|e| RcsError::Sdp(format!("SDP answer not UTF-8: {e}")))?;
        let remote_sdp = parse_sdp_msrp(sdp_body)?;

        // Send ACK matching the dialog.
        let to_header = resp
            .get_header("To")
            .unwrap_or(target_uri)
            .to_string();
        let mut ack = SipRequest::new(SipMethod::Ack, target_uri);
        ack.header("Via", self.via_header());
        ack.header("From", format!("<{}>;tag={from_tag}", self.config.impu));
        ack.header("To", to_header);
        ack.header("Call-ID", &call_id);
        ack.header("CSeq", format!("{cseq} ACK"));
        ack.header("Max-Forwards", "70");
        self.send_raw_sip(&ack.to_bytes()).await?;

        let msrp_addr = format!("{}:{}", remote_sdp.connection_addr, remote_sdp.port);
        let client = MsrpSessionClient::connect_tcp(
            &msrp_addr,
            local_offer.path.clone(),
            remote_sdp.path.clone(),
            self.config.msrp_chunk_size,
        )
        .await?;
        Ok((client, remote_sdp))
    }

    async fn send_sip_message(
        &self,
        recipient: &str,
        content_type: &str,
        body: Vec<u8>,
    ) -> Result<SipResponse, RcsError> {
        let mut req = SipRequest::new(SipMethod::Message, recipient);
        req.header("Via", self.via_header());
        req.header("From", format!("<{}>;tag={}", self.config.impu, short_id()));
        req.header("To", format!("<{recipient}>"));
        req.header("Call-ID", format!("{}@{}", Uuid::new_v4(), self.config.ims_domain));
        req.header("CSeq", format!("{} MESSAGE", self.next_cseq()));
        req.header("Max-Forwards", "70");
        let req = req.with_body(content_type, body);
        self.send_and_recv_response(&req).await
    }

    async fn send_raw_sip(&self, bytes: &[u8]) -> Result<(), RcsError> {
        let mut guard = self.stream.lock().await;
        let stream = guard
            .as_mut()
            .ok_or_else(|| RcsError::Unavailable("Direct IMS stream not connected".into()))?;
        stream.write_all(bytes).await?;
        stream.flush().await?;
        Ok(())
    }

    async fn send_and_recv_response(&self, req: &SipRequest) -> Result<SipResponse, RcsError> {
        self.send_raw_sip(&req.to_bytes()).await?;
        loop {
            let msg = self.recv_next_sip().await?;
            match msg {
                SipMessage::Response(r) if (100..200).contains(&r.status_code) => continue,
                SipMessage::Response(r) => return Ok(r),
                SipMessage::Request(_) => continue,
            }
        }
    }

    async fn recv_next_sip(&self) -> Result<SipMessage, RcsError> {
        let mut stream_guard = self.stream.lock().await;
        let stream = stream_guard
            .as_mut()
            .ok_or_else(|| RcsError::Unavailable("Direct IMS stream not connected".into()))?;
        let mut buf = self.read_buf.lock().await;
        loop {
            if let Some((msg, consumed)) = try_parse_sip_message(&buf)? {
                buf.drain(..consumed);
                return Ok(msg);
            }
            let mut tmp = [0u8; 4096];
            let n = stream.read(&mut tmp).await?;
            if n == 0 {
                return Err(RcsError::Sip("SIP stream closed by peer".into()));
            }
            buf.extend_from_slice(&tmp[..n]);
        }
    }
}

impl RcsTransport for DirectImsTransport {
    fn transport_kind(&self) -> MessageTransport {
        MessageTransport::RcsIms
    }

    fn status(&self) -> RcsCapabilityStatus {
        self.status.lock().unwrap().clone()
    }

    fn is_available(&self) -> bool {
        matches!(
            *self.status.lock().unwrap(),
            RcsCapabilityStatus::DirectImsRegistered { .. }
        )
    }

    fn send_cpim<'a>(
        &'a self,
        recipient: &'a str,
        cpim: &'a CpimMessage,
    ) -> BoxFuture<'a, Result<RcsSendReceipt, RcsError>> {
        let msg_id = cpim.message_id.clone().unwrap_or_else(|| Uuid::new_v4().to_string());
        let body = cpim.to_bytes();
        Box::pin(async move {
            let resp = self.send_sip_message(recipient, "message/cpim", body).await?;
            Ok(RcsSendReceipt {
                message_id: msg_id,
                transport: MessageTransport::RcsIms,
                remote_status: Some(resp.status_code),
            })
        })
    }

    fn send_imdn<'a>(
        &'a self,
        recipient: &'a str,
        imdn: &'a ImdnNotification,
    ) -> BoxFuture<'a, Result<RcsSendReceipt, RcsError>> {
        let xml = build_imdn_xml(imdn).into_bytes();
        let msg_id = imdn.message_id.clone();
        Box::pin(async move {
            let resp = self.send_sip_message(recipient, IMDN_CONTENT_TYPE, xml).await?;
            Ok(RcsSendReceipt {
                message_id: msg_id,
                transport: MessageTransport::RcsIms,
                remote_status: Some(resp.status_code),
            })
        })
    }

    fn send_composing<'a>(
        &'a self,
        recipient: &'a str,
        composing: &'a IsComposing,
    ) -> BoxFuture<'a, Result<RcsSendReceipt, RcsError>> {
        let xml = build_is_composing_xml(composing).into_bytes();
        Box::pin(async move {
            let resp = self
                .send_sip_message(recipient, IS_COMPOSING_CONTENT_TYPE, xml)
                .await?;
            Ok(RcsSendReceipt {
                message_id: Uuid::new_v4().to_string(),
                transport: MessageTransport::RcsIms,
                remote_status: Some(resp.status_code),
            })
        })
    }
}

// ============================================================================
// 3. Optional WebSocket MLS Peer Relay Transport (Vela-to-Vela E2EE)
// ============================================================================

/// Wire frame exchanged over the optional Vela-to-Vela WebSocket MLS relay.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum RelayFrame {
    Cpim {
        recipient: String,
        cpim: CpimMessage,
    },
    Imdn {
        recipient: String,
        imdn: ImdnNotification,
    },
    Composing {
        recipient: String,
        composing: IsComposing,
    },
    MlsCiphertext {
        recipient: String,
        envelope: MlsCiphertextEnvelope,
    },
}

/// Optional open WebSocket transport for stock-Android Vela-to-Vela rich MLS E2EE messaging.
pub struct MlsPeerRelayTransport {
    relay_url: String,
    outbound_tx: Mutex<Option<mpsc::UnboundedSender<WsMessage>>>,
    inbound_rx: tokio::sync::Mutex<Option<mpsc::UnboundedReceiver<RelayFrame>>>,
    status: Mutex<RcsCapabilityStatus>,
}

impl MlsPeerRelayTransport {
    pub fn new(relay_url: impl Into<String>) -> Self {
        Self {
            relay_url: relay_url.into(),
            outbound_tx: Mutex::new(None),
            inbound_rx: tokio::sync::Mutex::new(None),
            status: Mutex::new(RcsCapabilityStatus::SmsFallbackOnly {
                reason: "MLS peer relay disconnected".to_string(),
            }),
        }
    }

    pub async fn connect(&self) -> Result<(), RcsError> {
        let (ws_stream, _) = tokio_tungstenite::connect_async(&self.relay_url)
            .await
            .map_err(|e| RcsError::Transport(format!("WebSocket connect failed: {e}")))?;
        let (mut write, mut read) = ws_stream.split();
        let (out_tx, mut out_rx) = mpsc::unbounded_channel::<WsMessage>();
        let (in_tx, in_rx) = mpsc::unbounded_channel::<RelayFrame>();

        tokio::spawn(async move {
            while let Some(msg) = out_rx.recv().await {
                if write.send(msg).await.is_err() {
                    break;
                }
            }
        });
        tokio::spawn(async move {
            while let Some(Ok(WsMessage::Text(txt))) = read.next().await {
                if let Ok(frame) = serde_json::from_str::<RelayFrame>(&txt) {
                    if in_tx.send(frame).is_err() {
                        break;
                    }
                }
            }
        });

        *self.outbound_tx.lock().unwrap() = Some(out_tx);
        *self.inbound_rx.lock().await = Some(in_rx);
        *self.status.lock().unwrap() = RcsCapabilityStatus::MlsPeerConnected {
            relay_url: self.relay_url.clone(),
        };
        Ok(())
    }

    pub async fn send_mls_envelope(
        &self,
        recipient: &str,
        envelope: &MlsCiphertextEnvelope,
    ) -> Result<(), RcsError> {
        self.send_frame(&RelayFrame::MlsCiphertext {
            recipient: recipient.to_string(),
            envelope: envelope.clone(),
        })
    }

    pub async fn recv_frame(&self) -> Option<RelayFrame> {
        let mut guard = self.inbound_rx.lock().await;
        match guard.as_mut() {
            Some(rx) => rx.recv().await,
            None => None,
        }
    }

    fn send_frame(&self, frame: &RelayFrame) -> Result<(), RcsError> {
        let tx = self
            .outbound_tx
            .lock()
            .unwrap()
            .clone()
            .ok_or_else(|| RcsError::Unavailable("MLS relay not connected".into()))?;
        let json = serde_json::to_string(frame)?;
        tx.send(WsMessage::Text(json.into()))
            .map_err(|e| RcsError::Transport(format!("relay outbound channel closed: {e}")))
    }
}

impl RcsTransport for MlsPeerRelayTransport {
    fn transport_kind(&self) -> MessageTransport {
        MessageTransport::RcsMlsPeer
    }

    fn status(&self) -> RcsCapabilityStatus {
        self.status.lock().unwrap().clone()
    }

    fn is_available(&self) -> bool {
        matches!(
            *self.status.lock().unwrap(),
            RcsCapabilityStatus::MlsPeerConnected { .. }
        )
    }

    fn send_cpim<'a>(
        &'a self,
        recipient: &'a str,
        cpim: &'a CpimMessage,
    ) -> BoxFuture<'a, Result<RcsSendReceipt, RcsError>> {
        let msg_id = cpim.message_id.clone().unwrap_or_else(|| Uuid::new_v4().to_string());
        let frame = RelayFrame::Cpim {
            recipient: recipient.to_string(),
            cpim: cpim.clone(),
        };
        Box::pin(async move {
            self.send_frame(&frame)?;
            Ok(RcsSendReceipt {
                message_id: msg_id,
                transport: MessageTransport::RcsMlsPeer,
                remote_status: None,
            })
        })
    }

    fn send_imdn<'a>(
        &'a self,
        recipient: &'a str,
        imdn: &'a ImdnNotification,
    ) -> BoxFuture<'a, Result<RcsSendReceipt, RcsError>> {
        let msg_id = imdn.message_id.clone();
        let frame = RelayFrame::Imdn {
            recipient: recipient.to_string(),
            imdn: imdn.clone(),
        };
        Box::pin(async move {
            self.send_frame(&frame)?;
            Ok(RcsSendReceipt {
                message_id: msg_id,
                transport: MessageTransport::RcsMlsPeer,
                remote_status: None,
            })
        })
    }

    fn send_composing<'a>(
        &'a self,
        recipient: &'a str,
        composing: &'a IsComposing,
    ) -> BoxFuture<'a, Result<RcsSendReceipt, RcsError>> {
        let frame = RelayFrame::Composing {
            recipient: recipient.to_string(),
            composing: composing.clone(),
        };
        Box::pin(async move {
            self.send_frame(&frame)?;
            Ok(RcsSendReceipt {
                message_id: Uuid::new_v4().to_string(),
                transport: MessageTransport::RcsMlsPeer,
                remote_status: None,
            })
        })
    }
}

// ============================================================================
// 4. Transport Router with Per-Contact Preference & Graceful SMS Fallback
// ============================================================================

/// Selects the best available messaging transport per conversation while honoring
/// explicit user preferences and falling back gracefully to SMS/MMS.
#[derive(Default)]
pub struct TransportRouter {
    sip_delegate: Option<Arc<SipDelegateBridgeTransport>>,
    direct_ims: Option<Arc<DirectImsTransport>>,
    mls_relay: Option<Arc<MlsPeerRelayTransport>>,
    contact_preferences: Mutex<HashMap<String, MessageTransport>>,
}

impl TransportRouter {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn with_sip_delegate(mut self, t: Arc<SipDelegateBridgeTransport>) -> Self {
        self.sip_delegate = Some(t);
        self
    }

    pub fn with_direct_ims(mut self, t: Arc<DirectImsTransport>) -> Self {
        self.direct_ims = Some(t);
        self
    }

    pub fn with_mls_relay(mut self, t: Arc<MlsPeerRelayTransport>) -> Self {
        self.mls_relay = Some(t);
        self
    }

    pub fn set_contact_preference(&self, address: impl Into<String>, transport: MessageTransport) {
        self.contact_preferences
            .lock()
            .unwrap()
            .insert(msg_domain::normalize_address(&address.into()), transport);
    }

    /// Returns the honest overall RCS capability status across registered transports.
    pub fn overall_status(&self) -> RcsCapabilityStatus {
        if let Some(ref sd) = self.sip_delegate {
            if sd.is_available() {
                return sd.status();
            }
        }
        if let Some(ref ims) = self.direct_ims {
            if ims.is_available() {
                return ims.status();
            }
        }
        if let Some(ref mls) = self.mls_relay {
            if mls.is_available() {
                return mls.status();
            }
        }
        if let Some(ref sd) = self.sip_delegate {
            return sd.status();
        }
        RcsCapabilityStatus::SmsFallbackOnly {
            reason: "No active RCS transport available".to_string(),
        }
    }

    /// Picks the best available [`MessageTransport`] for `contact_address`.
    pub fn select_transport(&self, contact_address: &str, rcs_capable: bool) -> MessageTransport {
        let key = msg_domain::normalize_address(contact_address);
        let pref = self.contact_preferences.lock().unwrap().get(&key).copied();

        if let Some(preferred) = pref {
            match preferred {
                MessageTransport::Sms => return MessageTransport::Sms,
                MessageTransport::Mms => return MessageTransport::Mms,
                MessageTransport::RcsMlsPeer => {
                    if self.mls_relay.as_ref().is_some_and(|t| t.is_available()) {
                        return MessageTransport::RcsMlsPeer;
                    }
                }
                MessageTransport::RcsIms => {
                    if self.active_ims_transport().is_some() {
                        return MessageTransport::RcsIms;
                    }
                }
            }
        }

        if rcs_capable {
            if self.active_ims_transport().is_some() {
                return MessageTransport::RcsIms;
            }
            if self.mls_relay.as_ref().is_some_and(|t| t.is_available()) {
                return MessageTransport::RcsMlsPeer;
            }
        }

        MessageTransport::Sms
    }

    /// Returns the active [`RcsTransport`] handle for `contact_address`, or `None` when
    /// the caller should fall back to SMS/MMS.
    pub fn resolve_rcs_transport(&self, contact_address: &str, rcs_capable: bool) -> Option<Arc<dyn RcsTransport>> {
        match self.select_transport(contact_address, rcs_capable) {
            MessageTransport::RcsIms => self.active_ims_transport(),
            MessageTransport::RcsMlsPeer => self
                .mls_relay
                .clone()
                .filter(|t| t.is_available())
                .map(|t| t as Arc<dyn RcsTransport>),
            MessageTransport::Sms | MessageTransport::Mms => None,
        }
    }

    fn active_ims_transport(&self) -> Option<Arc<dyn RcsTransport>> {
        if let Some(ref sd) = self.sip_delegate {
            if sd.is_available() {
                return Some(sd.clone() as Arc<dyn RcsTransport>);
            }
        }
        if let Some(ref ims) = self.direct_ims {
            if ims.is_available() {
                return Some(ims.clone() as Arc<dyn RcsTransport>);
            }
        }
        None
    }
}

#[allow(deprecated)]
fn default_rustls_client_config() -> Result<Arc<ClientConfig>, RcsError> {
    let mut root_store = RootCertStore::empty();
    root_store.extend(webpki_roots::TLS_SERVER_ROOTS.iter().cloned());
    let cfg = ClientConfig::builder_with_provider(Arc::new(rustls::crypto::ring::default_provider()))
        .with_safe_default_protocol_versions()
        .map_err(|e| RcsError::Transport(format!("rustls config error: {e}")))?
        .with_root_certificates(root_store)
        .with_no_client_auth();
    Ok(Arc::new(cfg))
}

fn short_id() -> String {
    Uuid::new_v4().simple().to_string()[..10].to_string()
}
