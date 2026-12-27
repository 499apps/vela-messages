use std::collections::HashMap;
use std::sync::RwLock;

use chrono::Utc;
use msg_domain::DomainError;
use rand::rngs::OsRng;
use rand::RngCore;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use tokio::sync::broadcast;
use uuid::Uuid;

/// Public metadata for a paired LAN companion device (never exposes bearer token).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PairedSession {
    pub id: String,
    pub device_name: String,
    pub paired_at_ms: i64,
    pub last_seen_ms: i64,
}

#[derive(Debug, Clone)]
struct SessionRecord {
    info: PairedSession,
    token_hash: [u8; 32],
}

/// Generates a 256-bit cryptographically random token encoded as 64 lowercase hex chars.
pub fn generate_random_token() -> String {
    let mut bytes = [0u8; 32];
    OsRng.fill_bytes(&mut bytes);
    hex::encode(bytes)
}

/// Computes the SHA-256 digest of a UTF-8 string.
pub fn sha256_bytes(input: &str) -> [u8; 32] {
    let mut hasher = Sha256::new();
    hasher.update(input.as_bytes());
    let digest = hasher.finalize();
    let mut out = [0u8; 32];
    out.copy_from_slice(&digest);
    out
}

/// Computes a short deterministic server fingerprint (16 hex chars) from server ID and token.
pub fn compute_fingerprint(server_id: &str, pairing_token: &str) -> String {
    let mut hasher = Sha256::new();
    hasher.update(b"vela-lan-sync:v1:");
    hasher.update(server_id.as_bytes());
    hasher.update(b":");
    hasher.update(pairing_token.as_bytes());
    let digest = hasher.finalize();
    hex::encode(&digest[..8])
}

/// Constant-time byte slice equality check.
pub fn constant_time_eq(a: &[u8], b: &[u8]) -> bool {
    if a.len() != b.len() {
        return false;
    }
    let mut diff: u8 = 0;
    for (x, y) in a.iter().zip(b.iter()) {
        diff |= x ^ y;
    }
    diff == 0
}

const MAX_FAILED_PAIR_ATTEMPTS: u32 = 5;
const PAIR_LOCKOUT_MS: i64 = 60_000;

#[derive(Debug)]
struct AuthState {
    pairing_token_hash: [u8; 32],
    pairing_token: String,
    fingerprint: String,
    sessions: HashMap<String, SessionRecord>,
    failed_pair_attempts: u32,
    pair_locked_until_ms: i64,
}

/// Thread-safe in-memory pairing token and bearer session store.
#[derive(Debug)]
pub struct SessionStore {
    server_id: String,
    max_sessions: usize,
    state: RwLock<AuthState>,
    revoked_tx: broadcast::Sender<Option<String>>,
}

impl SessionStore {
    pub fn new(pairing_token: Option<String>, max_sessions: usize) -> Self {
        let server_id = Uuid::new_v4().to_string();
        let token = pairing_token
            .filter(|t| !t.trim().is_empty())
            .unwrap_or_else(generate_random_token);
        let token_hash = sha256_bytes(&token);
        let fingerprint = compute_fingerprint(&server_id, &token);
        let (revoked_tx, _) = broadcast::channel(64);

        Self {
            server_id,
            max_sessions,
            state: RwLock::new(AuthState {
                pairing_token_hash: token_hash,
                pairing_token: token,
                fingerprint,
                sessions: HashMap::new(),
                failed_pair_attempts: 0,
                pair_locked_until_ms: 0,
            }),
            revoked_tx,
        }
    }

    pub fn pairing_token(&self) -> String {
        self.state.read().expect("auth lock poisoned").pairing_token.clone()
    }

    pub fn fingerprint(&self) -> String {
        self.state.read().expect("auth lock poisoned").fingerprint.clone()
    }

    pub fn active_session_count(&self) -> usize {
        self.state.read().expect("auth lock poisoned").sessions.len()
    }

    pub fn subscribe_revocations(&self) -> broadcast::Receiver<Option<String>> {
        self.revoked_tx.subscribe()
    }

    /// Exchanges a valid pairing token for a newly minted bearer session token.
    pub fn pair_device(
        &self,
        candidate_token: &str,
        device_name: &str,
    ) -> Result<(String, PairedSession, String), DomainError> {
        let candidate_hash = sha256_bytes(candidate_token.trim());
        let clean_name = {
            let trimmed = device_name.trim();
            if trimmed.is_empty() {
                "Browser Companion".to_string()
            } else {
                trimmed.chars().take(80).collect()
            }
        };

        let now_ms = Utc::now().timestamp_millis();
        let mut state = self.state.write().expect("auth lock poisoned");
        if now_ms < state.pair_locked_until_ms {
            return Err(DomainError::Unauthorized(
                "too many failed pairing attempts; retry in 60s".to_string(),
            ));
        }
        if !constant_time_eq(&state.pairing_token_hash, &candidate_hash) {
            state.failed_pair_attempts = state.failed_pair_attempts.saturating_add(1);
            if state.failed_pair_attempts >= MAX_FAILED_PAIR_ATTEMPTS {
                state.pair_locked_until_ms = now_ms + PAIR_LOCKOUT_MS;
                state.failed_pair_attempts = 0;
            }
            return Err(DomainError::Unauthorized("invalid pairing token".to_string()));
        }
        state.failed_pair_attempts = 0;
        state.pair_locked_until_ms = 0;
        if self.max_sessions > 0 && state.sessions.len() >= self.max_sessions {
            return Err(DomainError::Validation(format!(
                "maximum paired sessions ({}) reached; revoke an existing session first",
                self.max_sessions
            )));
        }
        let session_id = Uuid::new_v4().to_string();
        let session_token = generate_random_token();
        let token_hash = sha256_bytes(&session_token);
        let info = PairedSession {
            id: session_id.clone(),
            device_name: clean_name,
            paired_at_ms: now_ms,
            last_seen_ms: now_ms,
        };
        let fp = state.fingerprint.clone();

        state.sessions.insert(
            session_id,
            SessionRecord {
                info: info.clone(),
                token_hash,
            },
        );

        Ok((session_token, info, fp))
    }

    /// Validates a bearer session token in constant time and updates `last_seen_ms`.
    /// Returns the matching session ID on success.
    pub fn authenticate_session(&self, bearer_token: &str) -> Option<String> {
        let trimmed = bearer_token.trim();
        if trimmed.is_empty() {
            return None;
        }
        let candidate_hash = sha256_bytes(trimmed);
        let mut state = self.state.write().expect("auth lock poisoned");
        let mut matched_id: Option<String> = None;

        for (id, record) in &state.sessions {
            if constant_time_eq(&record.token_hash, &candidate_hash) {
                matched_id = Some(id.clone());
            }
        }

        if let Some(ref id) = matched_id {
            if let Some(record) = state.sessions.get_mut(id) {
                record.info.last_seen_ms = Utc::now().timestamp_millis();
            }
        }
        matched_id
    }

    pub fn list_sessions(&self) -> Vec<PairedSession> {
        let state = self.state.read().expect("auth lock poisoned");
        let mut list: Vec<PairedSession> = state.sessions.values().map(|r| r.info.clone()).collect();
        list.sort_by_key(|s| s.paired_at_ms);
        list
    }

    pub fn revoke_session(&self, session_id: &str) -> bool {
        let removed = {
            let mut state = self.state.write().expect("auth lock poisoned");
            state.sessions.remove(session_id).is_some()
        };
        if removed {
            let _ = self.revoked_tx.send(Some(session_id.to_string()));
        }
        removed
    }

    pub fn revoke_all_sessions(&self) -> usize {
        let count = {
            let mut state = self.state.write().expect("auth lock poisoned");
            let count = state.sessions.len();
            state.sessions.clear();
            count
        };
        let _ = self.revoked_tx.send(None);
        count
    }

    pub fn rotate_pairing_token(&self) -> (String, String) {
        let new_token = generate_random_token();
        let new_hash = sha256_bytes(&new_token);
        let new_fp = compute_fingerprint(&self.server_id, &new_token);
        let mut state = self.state.write().expect("auth lock poisoned");
        state.pairing_token = new_token.clone();
        state.pairing_token_hash = new_hash;
        state.fingerprint = new_fp.clone();
        state.failed_pair_attempts = 0;
        state.pair_locked_until_ms = 0;
        (new_token, new_fp)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pairing_and_revocation_flow() {
        let store = SessionStore::new(None, 4);
        let token = store.pairing_token();
        assert_eq!(token.len(), 64);
        assert_eq!(store.fingerprint().len(), 16);

        assert!(store.pair_device("wrong", "Laptop").is_err());

        let (bearer, session, _fp) = store.pair_device(&token, "Laptop").expect("valid pair");
        assert_eq!(bearer.len(), 64);
        assert_eq!(session.device_name, "Laptop");
        assert_eq!(store.authenticate_session(&bearer), Some(session.id.clone()));
        assert_eq!(store.list_sessions().len(), 1);

        assert!(store.revoke_session(&session.id));
        assert!(store.authenticate_session(&bearer).is_none());
        assert!(!store.revoke_session(&session.id));
    }

    #[test]
    fn constant_time_eq_works() {
        assert!(constant_time_eq(b"abcdef", b"abcdef"));
        assert!(!constant_time_eq(b"abcdef", b"abcdeg"));
        assert!(!constant_time_eq(b"abc", b"abcd"));
    }

    #[test]
    fn pair_rate_limit_locks_out_after_repeated_failures() {
        let store = SessionStore::new(None, 4);
        let token = store.pairing_token();
        for _ in 0..MAX_FAILED_PAIR_ATTEMPTS {
            assert!(store.pair_device("wrong", "Attacker").is_err());
        }
        let locked = store.pair_device(&token, "Legit").unwrap_err();
        assert!(locked.to_string().contains("too many failed pairing attempts"));
        // Rotating pairing token clears lockout
        let (new_token, _) = store.rotate_pairing_token();
        assert!(store.pair_device(&new_token, "Legit").is_ok());
    }
}
