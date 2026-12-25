//! Local-Wi-Fi QR-paired PC/Web companion server (`msg-lan-sync`).
//!
//! Runs an embedded `axum` HTTP + WebSocket server directly on the phone over
//! local Wi-Fi with zero cloud services, zero relay servers, and zero
//! subscriptions. Host apps plug in storage and SMS dispatch through
//! [`LanSyncBackend`].

mod auth;
mod server;

use std::net::{IpAddr, SocketAddr, UdpSocket};
use std::sync::{Arc, Mutex};

use msg_domain::{
    Conversation, DomainError, InboxCategory, Message, MessageStatus, OtpExtract, SearchHit,
    SearchQuery, SimInfo,
};
use serde::{Deserialize, Serialize};
use tokio::net::TcpListener;
use tokio::sync::{broadcast, watch};
use tokio::task::JoinHandle;

pub use auth::PairedSession;

/// Host data-bridge implemented by `msg-ffi` (backed by `MessageStore` + SMS dispatch).
pub trait LanSyncBackend: Send + Sync + 'static {
    fn list_conversations(
        &self,
        category: Option<InboxCategory>,
        limit: u32,
    ) -> Result<Vec<Conversation>, DomainError>;

    fn get_messages(&self, conversation_id: &str, limit: u32) -> Result<Vec<Message>, DomainError>;

    fn search_messages(&self, query: &SearchQuery) -> Result<Vec<SearchHit>, DomainError>;

    fn list_sims(&self) -> Result<Vec<SimInfo>, DomainError>;

    fn list_otps(&self) -> Result<Vec<OtpExtract>, DomainError>;

    fn send_message(
        &self,
        conversation_id: &str,
        body: &str,
        sim_subscription_id: Option<i32>,
    ) -> Result<Message, DomainError>;

    fn mark_conversation_read(&self, conversation_id: &str) -> Result<(), DomainError>;
}

/// Real-time events pushed to paired companion clients over `/ws`.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum LanEvent {
    NewMessage {
        message: Message,
    },
    MessageStatusChanged {
        conversation_id: String,
        message_id: String,
        status: MessageStatus,
    },
    ConversationUpdated {
        conversation: Conversation,
    },
    SessionRevoked {
        session_id: Option<String>,
    },
}

/// Configuration for [`LanSyncServer::start`].
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct LanSyncConfig {
    /// Local interface IP to bind, e.g. `"0.0.0.0"` or `"127.0.0.1"`.
    pub bind_addr: String,
    /// TCP port to bind. Pass `0` to let the OS choose an ephemeral port.
    pub port: u16,
    /// Optional explicit IP/host advertised in pairing URLs and `qr_uri`.
    pub advertised_ip: Option<String>,
    /// Optional preset pairing token; if `None`, a 256-bit random token is generated.
    pub pairing_token: Option<String>,
    /// Maximum concurrent paired companion sessions (`0` = unlimited).
    pub max_sessions: usize,
    /// Broadcast ring capacity for real-time WebSocket events.
    pub broadcast_capacity: usize,
}

impl Default for LanSyncConfig {
    fn default() -> Self {
        Self {
            bind_addr: "0.0.0.0".to_string(),
            port: 8765,
            advertised_ip: None,
            pairing_token: None,
            max_sessions: 8,
            broadcast_capacity: 256,
        }
    }
}

/// Pairing payload surfaced by the phone app to render a QR code or URL.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct LanSyncPairingInfo {
    pub host_ip: String,
    pub port: u16,
    pub url: String,
    pub qr_uri: String,
    pub pairing_token: String,
    pub fingerprint: String,
    pub active_sessions: usize,
}

/// Running local-Wi-Fi companion HTTP + WebSocket server.
pub struct LanSyncServer {
    local_addr: SocketAddr,
    host_ip: String,
    auth: Arc<auth::SessionStore>,
    events_tx: broadcast::Sender<LanEvent>,
    shutdown_tx: watch::Sender<bool>,
    task_handle: Mutex<Option<JoinHandle<()>>>,
}

impl LanSyncServer {
    /// Binds and starts the embedded `axum` server on the current Tokio runtime.
    pub async fn start(
        config: LanSyncConfig,
        backend: Arc<dyn LanSyncBackend>,
    ) -> Result<Self, DomainError> {
        let bind_ip: IpAddr = config
            .bind_addr
            .parse()
            .map_err(|e| DomainError::Validation(format!("invalid bind_addr '{}': {e}", config.bind_addr)))?;
        let target_addr = SocketAddr::new(bind_ip, config.port);

        let listener = TcpListener::bind(target_addr)
            .await
            .map_err(|e| DomainError::Io(format!("failed to bind {target_addr}: {e}")))?;
        let local_addr = listener
            .local_addr()
            .map_err(|e| DomainError::Io(format!("failed to read local_addr: {e}")))?;

        let host_ip = resolve_advertised_ip(config.advertised_ip.as_deref(), local_addr.ip());
        let capacity = config.broadcast_capacity.max(16);
        let auth = Arc::new(auth::SessionStore::new(config.pairing_token, config.max_sessions));
        let (events_tx, _) = broadcast::channel(capacity);
        let (shutdown_tx, shutdown_rx) = watch::channel(false);

        let state = server::AppState {
            backend,
            auth: Arc::clone(&auth),
            events_tx: events_tx.clone(),
            shutdown_rx: shutdown_rx.clone(),
        };
        let router = server::build_router(state);

        let task = tokio::spawn(async move {
            let mut rx = shutdown_rx;
            let graceful = async move {
                while !*rx.borrow() {
                    if rx.changed().await.is_err() {
                        break;
                    }
                }
            };
            if let Err(err) = axum::serve(listener, router)
                .with_graceful_shutdown(graceful)
                .await
            {
                tracing::error!(error = %err, "msg-lan-sync server exited with error");
            }
        });

        Ok(Self {
            local_addr,
            host_ip,
            auth,
            events_tx,
            shutdown_tx,
            task_handle: Mutex::new(Some(task)),
        })
    }

    /// Actual bound socket address (useful when `config.port == 0`).
    pub fn local_addr(&self) -> SocketAddr {
        self.local_addr
    }

    /// Actual bound TCP port.
    pub fn port(&self) -> u16 {
        self.local_addr.port()
    }

    /// Returns the pairing URL, `vela-lan://` QR URI, token, fingerprint, and session count.
    pub fn pairing_info(&self) -> LanSyncPairingInfo {
        let port = self.port();
        let pairing_token = self.auth.pairing_token();
        let fingerprint = self.auth.fingerprint();
        let active_sessions = self.auth.active_session_count();
        let url = format!("http://{}:{port}", self.host_ip);
        let qr_uri = format!(
            "vela-lan://{}:{port}?token={pairing_token}&fp={fingerprint}",
            self.host_ip
        );

        LanSyncPairingInfo {
            host_ip: self.host_ip.clone(),
            port,
            url,
            qr_uri,
            pairing_token,
            fingerprint,
            active_sessions,
        }
    }

    /// Pushes a live event to all connected companion WebSocket clients.
    pub fn broadcast_event(&self, event: LanEvent) {
        let _ = self.events_tx.send(event);
    }

    /// Lists all currently active paired companion sessions.
    pub fn list_paired_sessions(&self) -> Vec<PairedSession> {
        self.auth.list_sessions()
    }

    /// Revokes a single paired session and disconnects its live WebSocket immediately.
    pub fn revoke_session(&self, session_id: &str) -> bool {
        self.auth.revoke_session(session_id)
    }

    /// Revokes every paired session and immediately invalidates all HTTP & WebSocket clients.
    pub fn revoke_all_sessions(&self) -> usize {
        self.auth.revoke_all_sessions()
    }

    /// Rotates the QR pairing token and server fingerprint without dropping existing sessions.
    pub fn rotate_pairing_token(&self) -> LanSyncPairingInfo {
        let _ = self.auth.rotate_pairing_token();
        self.pairing_info()
    }

    /// Signals graceful shutdown of the HTTP + WebSocket listener.
    pub fn stop(&self) {
        let _ = self.shutdown_tx.send(true);
    }

    /// Signals graceful shutdown and waits for the listener task to finish.
    pub async fn shutdown(&self) {
        self.stop();
        let handle = self.task_handle.lock().expect("task handle lock poisoned").take();
        if let Some(handle) = handle {
            let _ = handle.await;
        }
    }
}

impl Drop for LanSyncServer {
    fn drop(&mut self) {
        let _ = self.shutdown_tx.send(true);
    }
}

fn resolve_advertised_ip(override_ip: Option<&str>, bound_ip: IpAddr) -> String {
    if let Some(ip) = override_ip.map(str::trim).filter(|s| !s.is_empty()) {
        return ip.to_string();
    }
    if !bound_ip.is_unspecified() {
        return bound_ip.to_string();
    }
    // Best-effort LAN IP discovery without sending any packets.
    if let Ok(socket) = UdpSocket::bind("0.0.0.0:0") {
        if socket.connect("192.0.2.1:80").is_ok() {
            if let Ok(local) = socket.local_addr() {
                if !local.ip().is_unspecified() && !local.ip().is_loopback() {
                    return local.ip().to_string();
                }
            }
        }
    }
    "127.0.0.1".to_string()
}
