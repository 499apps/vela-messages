use std::fmt;

use argon2::{Algorithm, Argon2, Params, Version};
use base64::engine::general_purpose::STANDARD as BASE64_STD;
use base64::Engine;
use chacha20poly1305::aead::{Aead, Payload};
use chacha20poly1305::{ChaCha20Poly1305, Key, KeyInit, Nonce};
use msg_domain::DomainError;
use rand::RngCore;
use serde::{Deserialize, Serialize};
use zeroize::{Zeroize, ZeroizeOnDrop};

pub const VAULT_SALT_LEN: usize = 16;
pub const VAULT_NONCE_LEN: usize = 12;
pub const VAULT_TAG_LEN: usize = 16;
pub const VAULT_KEY_LEN: usize = 32;
pub const VAULT_ENVELOPE_PREFIX: &str = "velavault:v1:";
pub const VAULT_VERIFIER_PLAINTEXT: &[u8] = b"VELA_VAULT_VERIFIER_V1";

/// Setting keys stored in `app_settings` for vault initialization and passphrase verification.
pub const SETTING_VAULT_SALT: &str = "vault.salt_b64";
pub const SETTING_VAULT_VERIFIER: &str = "vault.verifier_b64";
pub const SETTING_VAULT_KDF_PARAMS: &str = "vault.kdf_params_json";

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct VaultKdfParams {
    /// Memory cost in KiB (OWASP minimum recommended for Argon2id is 19456 KiB = 19 MiB).
    pub m_cost_kib: u32,
    pub t_cost: u32,
    pub p_cost: u32,
}

impl Default for VaultKdfParams {
    fn default() -> Self {
        Self {
            m_cost_kib: 19_456,
            t_cost: 2,
            p_cost: 1,
        }
    }
}

/// 256-bit symmetric vault key derived via Argon2id. Automatically zeroized on drop.
#[derive(Zeroize, ZeroizeOnDrop)]
pub struct VaultKey([u8; VAULT_KEY_LEN]);

impl fmt::Debug for VaultKey {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str("VaultKey([REDACTED])")
    }
}

impl VaultKey {
    pub fn from_bytes(bytes: [u8; VAULT_KEY_LEN]) -> Self {
        Self(bytes)
    }

    pub fn as_bytes(&self) -> &[u8; VAULT_KEY_LEN] {
        &self.0
    }
}

pub fn generate_salt() -> [u8; VAULT_SALT_LEN] {
    let mut salt = [0u8; VAULT_SALT_LEN];
    rand::rngs::OsRng.fill_bytes(&mut salt);
    salt
}

pub fn generate_nonce() -> [u8; VAULT_NONCE_LEN] {
    let mut nonce = [0u8; VAULT_NONCE_LEN];
    rand::rngs::OsRng.fill_bytes(&mut nonce);
    nonce
}

/// Derives a `VaultKey` from a passphrase and random salt using Argon2id.
pub fn derive_key(
    passphrase: &str,
    salt: &[u8],
    kdf: VaultKdfParams,
) -> Result<VaultKey, DomainError> {
    if passphrase.is_empty() {
        return Err(DomainError::Validation(
            "vault passphrase must not be empty".to_string(),
        ));
    }
    let params = Params::new(kdf.m_cost_kib, kdf.t_cost, kdf.p_cost, Some(VAULT_KEY_LEN))
        .map_err(|e| DomainError::Crypto(format!("invalid Argon2id params: {e}")))?;
    let argon2 = Argon2::new(Algorithm::Argon2id, Version::V0x13, params);
    let mut key_bytes = [0u8; VAULT_KEY_LEN];
    argon2
        .hash_password_into(passphrase.as_bytes(), salt, &mut key_bytes)
        .map_err(|e| DomainError::Crypto(format!("Argon2id derivation failed: {e}")))?;
    let key = VaultKey(key_bytes);
    key_bytes.zeroize();
    Ok(key)
}

/// Encrypts raw bytes with ChaCha20-Poly1305 and a fresh random nonce.
/// Output format: `[12-byte nonce][ciphertext + 16-byte Poly1305 tag]`.
pub fn encrypt_bytes(key: &VaultKey, plaintext: &[u8]) -> Result<Vec<u8>, DomainError> {
    encrypt_bytes_with_aad(key, plaintext, &[])
}

/// Encrypts raw bytes with ChaCha20-Poly1305, random nonce, and associated data.
pub fn encrypt_bytes_with_aad(
    key: &VaultKey,
    plaintext: &[u8],
    aad: &[u8],
) -> Result<Vec<u8>, DomainError> {
    let cipher = ChaCha20Poly1305::new(Key::from_slice(key.as_bytes()));
    let nonce_bytes = generate_nonce();
    let nonce = Nonce::from_slice(&nonce_bytes);
    let ciphertext = cipher
        .encrypt(
            nonce,
            Payload {
                msg: plaintext,
                aad,
            },
        )
        .map_err(|_| DomainError::Crypto("encryption failed".to_string()))?;
    let mut out = Vec::with_capacity(VAULT_NONCE_LEN + ciphertext.len());
    out.extend_from_slice(&nonce_bytes);
    out.extend_from_slice(&ciphertext);
    Ok(out)
}

/// Decrypts bytes produced by `encrypt_bytes`.
pub fn decrypt_bytes(key: &VaultKey, payload: &[u8]) -> Result<Vec<u8>, DomainError> {
    decrypt_bytes_with_aad(key, payload, &[])
}

/// Decrypts bytes produced by `encrypt_bytes_with_aad`, rejecting tampered data or wrong AAD.
pub fn decrypt_bytes_with_aad(
    key: &VaultKey,
    payload: &[u8],
    aad: &[u8],
) -> Result<Vec<u8>, DomainError> {
    if payload.len() < VAULT_NONCE_LEN + VAULT_TAG_LEN {
        return Err(DomainError::Crypto(
            "encrypted payload too short".to_string(),
        ));
    }
    let (nonce_bytes, ciphertext) = payload.split_at(VAULT_NONCE_LEN);
    let cipher = ChaCha20Poly1305::new(Key::from_slice(key.as_bytes()));
    let nonce = Nonce::from_slice(nonce_bytes);
    cipher
        .decrypt(
            nonce,
            Payload {
                msg: ciphertext,
                aad,
            },
        )
        .map_err(|_| DomainError::Crypto("decryption failed: authentication tag mismatch".into()))
}

/// Encrypts UTF-8 text into a versioned base64 envelope string (`velavault:v1:<b64>`).
pub fn encrypt_text(key: &VaultKey, plaintext: &str) -> Result<String, DomainError> {
    encrypt_text_with_aad(key, plaintext, &[])
}

/// Encrypts UTF-8 text with associated data into a versioned base64 envelope string.
pub fn encrypt_text_with_aad(
    key: &VaultKey,
    plaintext: &str,
    aad: &[u8],
) -> Result<String, DomainError> {
    let raw = encrypt_bytes_with_aad(key, plaintext.as_bytes(), aad)?;
    Ok(format!("{VAULT_ENVELOPE_PREFIX}{}", BASE64_STD.encode(raw)))
}

/// Decrypts a versioned base64 envelope string produced by `encrypt_text`.
pub fn decrypt_text(key: &VaultKey, encoded: &str) -> Result<String, DomainError> {
    decrypt_text_with_aad(key, encoded, &[])
}

/// Decrypts a versioned base64 envelope string with associated data.
pub fn decrypt_text_with_aad(
    key: &VaultKey,
    encoded: &str,
    aad: &[u8],
) -> Result<String, DomainError> {
    let b64 = encoded
        .strip_prefix(VAULT_ENVELOPE_PREFIX)
        .ok_or_else(|| DomainError::Crypto("missing or unsupported vault envelope header".into()))?;
    let raw = BASE64_STD
        .decode(b64)
        .map_err(|e| DomainError::Crypto(format!("invalid vault base64: {e}")))?;
    let pt = decrypt_bytes_with_aad(key, &raw, aad)?;
    String::from_utf8(pt)
        .map_err(|e| DomainError::Crypto(format!("decrypted text is not valid UTF-8: {e}")))
}

/// Creates a verifier blob for a newly configured vault key.
pub fn create_verifier_b64(key: &VaultKey) -> Result<String, DomainError> {
    let blob = encrypt_bytes_with_aad(key, VAULT_VERIFIER_PLAINTEXT, b"vault-verifier")?;
    Ok(BASE64_STD.encode(blob))
}

/// Verifies a derived key against a stored base64 verifier blob.
pub fn verify_verifier_b64(key: &VaultKey, verifier_b64: &str) -> Result<(), DomainError> {
    let blob = BASE64_STD
        .decode(verifier_b64)
        .map_err(|e| DomainError::Crypto(format!("corrupt vault verifier encoding: {e}")))?;
    let pt = decrypt_bytes_with_aad(key, &blob, b"vault-verifier")
        .map_err(|_| DomainError::Unauthorized("invalid vault passphrase".to_string()))?;
    if pt != VAULT_VERIFIER_PLAINTEXT {
        return Err(DomainError::Unauthorized(
            "invalid vault passphrase".to_string(),
        ));
    }
    Ok(())
}

pub fn encode_salt(salt: &[u8; VAULT_SALT_LEN]) -> String {
    BASE64_STD.encode(salt)
}

pub fn decode_salt(salt_b64: &str) -> Result<Vec<u8>, DomainError> {
    let bytes = BASE64_STD
        .decode(salt_b64)
        .map_err(|e| DomainError::Crypto(format!("invalid vault salt encoding: {e}")))?;
    if bytes.len() < VAULT_SALT_LEN {
        return Err(DomainError::Crypto("vault salt too short".to_string()));
    }
    Ok(bytes)
}
