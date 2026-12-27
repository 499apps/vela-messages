use std::sync::Arc;

use axum::extract::ws::{Message as WsMessage, WebSocket, WebSocketUpgrade};
use axum::extract::{Path, Query, State};
use axum::http::{header, HeaderMap, HeaderValue, StatusCode};
use axum::response::{Html, IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use futures_util::{SinkExt, StreamExt};
use msg_domain::{DomainError, InboxCategory, SearchQuery};
use serde::{Deserialize, Serialize};
use tokio::sync::{broadcast, watch};

use crate::auth::SessionStore;
use crate::{LanEvent, LanSyncBackend};

const EMBEDDED_INDEX_HTML: &str = include_str!("../assets/index.html");

#[derive(Clone)]
pub struct AppState {
    pub backend: Arc<dyn LanSyncBackend>,
    pub auth: Arc<SessionStore>,
    pub events_tx: broadcast::Sender<LanEvent>,
    pub shutdown_rx: watch::Receiver<bool>,
}

pub fn build_router(state: AppState) -> Router {
    // Companion UI is served same-origin at `/`; omit wildcard CORS so external websites
    // in the desktop browser cannot probe `/api/health` or call `/api/pair`.
    Router::new()
        .route("/", get(index_handler))
        .route("/api/health", get(health_handler))
        .route("/api/pair", post(pair_handler))
        .route("/api/conversations", get(list_conversations_handler))
        .route("/api/conversations/{id}/messages", get(get_messages_handler))
        .route("/api/conversations/{id}/read", post(mark_read_handler))
        .route("/api/messages/send", post(send_message_handler))
        .route("/api/search", get(search_handler))
        .route("/api/sims", get(list_sims_handler))
        .route("/api/otps", get(list_otps_handler))
        .route("/ws", get(ws_handler))
        .with_state(state)
}

fn is_origin_allowed(headers: &HeaderMap) -> bool {
    let Some(origin_raw) = headers.get(header::ORIGIN).and_then(|v| v.to_str().ok()) else {
        // Non-browser native clients typically omit Origin.
        return true;
    };
    let Some(host) = headers.get(header::HOST).and_then(|v| v.to_str().ok()) else {
        return false;
    };
    let origin_host_port = origin_raw
        .trim()
        .strip_prefix("http://")
        .or_else(|| origin_raw.trim().strip_prefix("https://"))
        .map(|rest| rest.split('/').next().unwrap_or(rest));
    matches!(origin_host_port, Some(h) if h.eq_ignore_ascii_case(host.trim()))
}

#[derive(Debug, Serialize)]
struct ErrorBody {
    error: String,
}

fn json_error(status: StatusCode, message: impl Into<String>) -> Response {
    (
        status,
        Json(ErrorBody {
            error: message.into(),
        }),
    )
        .into_response()
}

fn domain_error_response(err: DomainError) -> Response {
    let status = match err {
        DomainError::Validation(_) => StatusCode::BAD_REQUEST,
        DomainError::NotFound(_) => StatusCode::NOT_FOUND,
        DomainError::Unauthorized(_) => StatusCode::UNAUTHORIZED,
        DomainError::Crypto(_)
        | DomainError::Storage(_)
        | DomainError::Protocol(_)
        | DomainError::Serialization(_)
        | DomainError::Io(_) => StatusCode::INTERNAL_SERVER_ERROR,
    };
    json_error(status, err.to_string())
}

fn extract_bearer_token(headers: &HeaderMap) -> Option<&str> {
    let raw = headers.get(header::AUTHORIZATION)?.to_str().ok()?;
    let trimmed = raw.trim();
    if let Some(rest) = trimmed.strip_prefix("Bearer ") {
        let token = rest.trim();
        if !token.is_empty() {
            return Some(token);
        }
    }
    if let Some(rest) = trimmed.strip_prefix("bearer ") {
        let token = rest.trim();
        if !token.is_empty() {
            return Some(token);
        }
    }
    None
}

fn require_auth(state: &AppState, headers: &HeaderMap) -> Result<String, Response> {
    let token = extract_bearer_token(headers)
        .ok_or_else(|| json_error(StatusCode::UNAUTHORIZED, "missing bearer token"))?;
    state
        .auth
        .authenticate_session(token)
        .ok_or_else(|| json_error(StatusCode::UNAUTHORIZED, "invalid or revoked session token"))
}

async fn index_handler() -> Response {
    let mut resp = Html(EMBEDDED_INDEX_HTML).into_response();
    let headers = resp.headers_mut();
    headers.insert(
        header::CONTENT_SECURITY_POLICY,
        HeaderValue::from_static(
            "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; connect-src 'self' ws: wss:; img-src 'self' data:; font-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'",
        ),
    );
    headers.insert(
        header::X_CONTENT_TYPE_OPTIONS,
        HeaderValue::from_static("nosniff"),
    );
    headers.insert(header::X_FRAME_OPTIONS, HeaderValue::from_static("DENY"));
    headers.insert(
        header::REFERRER_POLICY,
        HeaderValue::from_static("no-referrer"),
    );
    headers.insert(
        header::CACHE_CONTROL,
        HeaderValue::from_static("no-store"),
    );
    resp
}

#[derive(Debug, Serialize)]
struct HealthResponse {
    status: &'static str,
    service: &'static str,
    version: &'static str,
    fingerprint: String,
    active_sessions: usize,
}

async fn health_handler(State(state): State<AppState>) -> impl IntoResponse {
    Json(HealthResponse {
        status: "ok",
        service: "vela-lan-sync",
        version: env!("CARGO_PKG_VERSION"),
        fingerprint: state.auth.fingerprint(),
        active_sessions: state.auth.active_session_count(),
    })
}

#[derive(Debug, Deserialize)]
struct PairRequest {
    pairing_token: String,
    #[serde(default)]
    device_name: String,
}

#[derive(Debug, Serialize)]
struct PairResponse {
    session_token: String,
    device_id: String,
    device_name: String,
    paired_at_ms: i64,
    fingerprint: String,
}

async fn pair_handler(
    State(state): State<AppState>,
    Json(req): Json<PairRequest>,
) -> Response {
    match state.auth.pair_device(&req.pairing_token, &req.device_name) {
        Ok((session_token, session, fingerprint)) => (
            StatusCode::OK,
            Json(PairResponse {
                session_token,
                device_id: session.id,
                device_name: session.device_name,
                paired_at_ms: session.paired_at_ms,
                fingerprint,
            }),
        )
            .into_response(),
        Err(err) => domain_error_response(err),
    }
}

#[derive(Debug, Deserialize)]
struct ConversationsQuery {
    category: Option<String>,
    limit: Option<u32>,
}

fn parse_category_filter(raw: Option<&str>) -> Option<InboxCategory> {
    let value = raw?.trim();
    if value.is_empty() || value.eq_ignore_ascii_case("all") {
        return None;
    }
    match value.to_ascii_lowercase().as_str() {
        "personal" => Some(InboxCategory::Personal),
        "otp" | "otps" => Some(InboxCategory::Otp),
        "transactions" | "transaction" | "banking" => Some(InboxCategory::Transactions),
        "promotions" | "promotion" | "promo" => Some(InboxCategory::Promotions),
        "updates" | "update" => Some(InboxCategory::Updates),
        "spam" => Some(InboxCategory::Spam),
        _ => None,
    }
}

async fn list_conversations_handler(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(query): Query<ConversationsQuery>,
) -> Response {
    if let Err(resp) = require_auth(&state, &headers) {
        return resp;
    }
    let category = parse_category_filter(query.category.as_deref());
    let limit = query.limit.unwrap_or(100).clamp(1, 500);
    match state.backend.list_conversations(category, limit) {
        Ok(list) => Json(list).into_response(),
        Err(err) => domain_error_response(err),
    }
}

#[derive(Debug, Deserialize)]
struct MessagesQuery {
    limit: Option<u32>,
}

async fn get_messages_handler(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
    Query(query): Query<MessagesQuery>,
) -> Response {
    if let Err(resp) = require_auth(&state, &headers) {
        return resp;
    }
    let limit = query.limit.unwrap_or(100).clamp(1, 1000);
    match state.backend.get_messages(&id, limit) {
        Ok(messages) => Json(messages).into_response(),
        Err(err) => domain_error_response(err),
    }
}

#[derive(Debug, Serialize)]
struct OkResponse {
    ok: bool,
}

async fn mark_read_handler(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> Response {
    if let Err(resp) = require_auth(&state, &headers) {
        return resp;
    }
    match state.backend.mark_conversation_read(&id) {
        Ok(()) => Json(OkResponse { ok: true }).into_response(),
        Err(err) => domain_error_response(err),
    }
}

#[derive(Debug, Deserialize)]
struct SendMessageRequest {
    conversation_id: String,
    body: String,
    #[serde(default)]
    sim_subscription_id: Option<i32>,
}

async fn send_message_handler(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<SendMessageRequest>,
) -> Response {
    if let Err(resp) = require_auth(&state, &headers) {
        return resp;
    }
    if req.conversation_id.trim().is_empty() {
        return json_error(StatusCode::BAD_REQUEST, "conversation_id is required");
    }
    if req.body.trim().is_empty() {
        return json_error(StatusCode::BAD_REQUEST, "message body cannot be empty");
    }
    match state
        .backend
        .send_message(&req.conversation_id, &req.body, req.sim_subscription_id)
    {
        Ok(message) => {
            let _ = state.events_tx.send(LanEvent::NewMessage {
                message: message.clone(),
            });
            (StatusCode::OK, Json(message)).into_response()
        }
        Err(err) => domain_error_response(err),
    }
}

#[derive(Debug, Deserialize)]
struct SearchParams {
    #[serde(default)]
    q: String,
    conversation_id: Option<String>,
    limit: Option<u32>,
}

async fn search_handler(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(params): Query<SearchParams>,
) -> Response {
    if let Err(resp) = require_auth(&state, &headers) {
        return resp;
    }
    let query = SearchQuery {
        text: params.q,
        conversation_id: params.conversation_id.filter(|s| !s.trim().is_empty()),
        limit: params.limit.unwrap_or(50).clamp(1, 200),
        ..Default::default()
    };
    match state.backend.search_messages(&query) {
        Ok(hits) => Json(hits).into_response(),
        Err(err) => domain_error_response(err),
    }
}

async fn list_sims_handler(State(state): State<AppState>, headers: HeaderMap) -> Response {
    if let Err(resp) = require_auth(&state, &headers) {
        return resp;
    }
    match state.backend.list_sims() {
        Ok(sims) => Json(sims).into_response(),
        Err(err) => domain_error_response(err),
    }
}

async fn list_otps_handler(State(state): State<AppState>, headers: HeaderMap) -> Response {
    if let Err(resp) = require_auth(&state, &headers) {
        return resp;
    }
    match state.backend.list_otps() {
        Ok(otps) => Json(otps).into_response(),
        Err(err) => domain_error_response(err),
    }
}

#[derive(Debug, Deserialize)]
struct WsQuery {
    token: Option<String>,
}

async fn ws_handler(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(query): Query<WsQuery>,
    ws: WebSocketUpgrade,
) -> Response {
    if !is_origin_allowed(&headers) {
        return json_error(StatusCode::FORBIDDEN, "cross-origin WebSocket upgrade rejected");
    }
    let token = extract_bearer_token(&headers)
        .or(query.token.as_deref())
        .map(str::trim)
        .filter(|t| !t.is_empty());

    let Some(token) = token else {
        return json_error(StatusCode::UNAUTHORIZED, "missing bearer token");
    };
    let Some(session_id) = state.auth.authenticate_session(token) else {
        return json_error(StatusCode::UNAUTHORIZED, "invalid or revoked session token");
    };

    ws.on_upgrade(move |socket| handle_ws_connection(socket, state, session_id))
}

async fn handle_ws_connection(socket: WebSocket, state: AppState, session_id: String) {
    let (mut sender, mut receiver) = socket.split();
    let mut events_rx = state.events_tx.subscribe();
    let mut revoked_rx = state.auth.subscribe_revocations();
    let mut shutdown_rx = state.shutdown_rx.clone();

    loop {
        tokio::select! {
            _ = shutdown_rx.changed() => {
                if *shutdown_rx.borrow() {
                    let _ = sender.send(WsMessage::Close(None)).await;
                    break;
                }
            }
            revoked = revoked_rx.recv() => {
                match revoked {
                    Ok(None) => {
                        let ev = LanEvent::SessionRevoked { session_id: None };
                        if let Ok(text) = serde_json::to_string(&ev) {
                            let _ = sender.send(WsMessage::Text(text.into())).await;
                        }
                        let _ = sender.send(WsMessage::Close(None)).await;
                        break;
                    }
                    Ok(Some(revoked_id)) if revoked_id == session_id => {
                        let ev = LanEvent::SessionRevoked { session_id: Some(revoked_id) };
                        if let Ok(text) = serde_json::to_string(&ev) {
                            let _ = sender.send(WsMessage::Text(text.into())).await;
                        }
                        let _ = sender.send(WsMessage::Close(None)).await;
                        break;
                    }
                    Ok(Some(_)) | Err(broadcast::error::RecvError::Lagged(_)) => {}
                    Err(broadcast::error::RecvError::Closed) => break,
                }
            }
            event = events_rx.recv() => {
                match event {
                    Ok(ev) => {
                        let should_close = match &ev {
                            LanEvent::SessionRevoked { session_id: None } => true,
                            LanEvent::SessionRevoked { session_id: Some(id) } => id == &session_id,
                            _ => false,
                        };
                        if let Ok(text) = serde_json::to_string(&ev) {
                            if sender.send(WsMessage::Text(text.into())).await.is_err() {
                                break;
                            }
                        }
                        if should_close {
                            let _ = sender.send(WsMessage::Close(None)).await;
                            break;
                        }
                    }
                    Err(broadcast::error::RecvError::Lagged(_)) => {
                        // Drop older events rather than disconnecting a slow LAN client.
                        continue;
                    }
                    Err(broadcast::error::RecvError::Closed) => break,
                }
            }
            incoming = receiver.next() => {
                match incoming {
                    Some(Ok(WsMessage::Ping(payload))) => {
                        if sender.send(WsMessage::Pong(payload)).await.is_err() {
                            break;
                        }
                    }
                    Some(Ok(WsMessage::Close(_))) | None | Some(Err(_)) => break,
                    Some(Ok(_)) => {
                        // Ignore unexpected client frames; all mutations go over authenticated REST.
                    }
                }
            }
        }
    }
}
