//! GSMA RCS Universal Profile 3.0 **RFC 9420 MLS E2EE** session engine.
//!
//! Built directly on `mls-rs` v0.58.2 (`rfc_compliant`, `private_message`, `by_ref_proposal`,
//! `out_of_order`, `prior_epoch`, `psk`, `tree_index`) with `mls-rs-crypto-rustcrypto` v0.24.0
//! using ciphersuite `MLS_128_DHKEMX25519_CHACHA20POLY1305_SHA256_Ed25519` (CipherSuite 3).
//!
//! Strictly **pure Rust** (X25519, Ed25519, ChaCha20Poly1305, SHA-256, HKDF) — zero OpenSSL,
//! zero `aws-lc-sys`, zero C/Perl/NASM build dependencies for clean Windows → Android NDK builds.

use std::collections::{BTreeMap, VecDeque};
use std::convert::Infallible;
use std::sync::{Arc, Mutex};

use base64::{engine::general_purpose::STANDARD as B64, Engine};
use mls_rs::client_builder::{
    BaseConfig, WithCryptoProvider, WithGroupStateStorage, WithIdentityProvider,
    WithKeyPackageRepo,
};
use mls_rs::group::ReceivedMessage;
use mls_rs::identity::basic::{BasicCredential, BasicIdentityProvider};
use mls_rs::identity::SigningIdentity;
use mls_rs::{CipherSuite, CipherSuiteProvider, Client, CryptoProvider, Group, MlsMessage};
use mls_rs_core::group::{EpochRecord, GroupState, GroupStateStorage};
use mls_rs_core::key_package::{KeyPackageData, KeyPackageStorage};
use mls_rs_crypto_rustcrypto::RustCryptoProvider;
use serde::{Deserialize, Serialize};
use zeroize::Zeroizing;

use crate::cpim::CpimMessage;
use crate::error::RcsError;

/// Default GSMA UP 3.0 ciphersuite: X25519 + ChaCha20Poly1305 + SHA-256 + Ed25519.
pub const DEFAULT_MLS_CIPHERSUITE: CipherSuite = CipherSuite::CURVE25519_CHACHA;

/// Maximum retained prior epoch count for strict forward secrecy.
/// Setting this to 1 discards superseded epoch secrets immediately on commit.
const STRICT_EPOCH_RETENTION: usize = 1;

// ============================================================================
// Serializable Storage Providers (pure in-memory + JSON/byte snapshots)
// ============================================================================

#[derive(Debug, Clone, Serialize, Deserialize)]
struct StoredEpochRecord {
    id: u64,
    data_b64: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
struct StoredGroupData {
    state_b64: String,
    epochs: VecDeque<StoredEpochRecord>,
}

/// Thread-safe, snapshot-serializable [`GroupStateStorage`] for persisting MLS state in `msg-storage`.
#[derive(Debug, Clone)]
pub struct SnapshotGroupStateStorage {
    inner: Arc<Mutex<BTreeMap<Vec<u8>, StoredGroupData>>>,
    max_epoch_retention: usize,
}

impl Default for SnapshotGroupStateStorage {
    fn default() -> Self {
        Self::new(STRICT_EPOCH_RETENTION)
    }
}

impl SnapshotGroupStateStorage {
    pub fn new(max_epoch_retention: usize) -> Self {
        Self {
            inner: Arc::new(Mutex::new(BTreeMap::new())),
            max_epoch_retention: max_epoch_retention.max(1),
        }
    }

    fn export_group(&self, group_id: &[u8]) -> Option<StoredGroupData> {
        self.inner.lock().unwrap().get(group_id).cloned()
    }

    fn import_group(&self, group_id: Vec<u8>, data: StoredGroupData) {
        self.inner.lock().unwrap().insert(group_id, data);
    }

    fn export_all(&self) -> BTreeMap<String, StoredGroupData> {
        self.inner
            .lock()
            .unwrap()
            .iter()
            .map(|(k, v)| (B64.encode(k), v.clone()))
            .collect()
    }

    fn import_all(&self, map: BTreeMap<String, StoredGroupData>) -> Result<(), RcsError> {
        let mut guard = self.inner.lock().unwrap();
        for (k_b64, v) in map {
            let k = B64
                .decode(k_b64.as_bytes())
                .map_err(|e| RcsError::Mls(format!("invalid group id base64: {e}")))?;
            guard.insert(k, v);
        }
        Ok(())
    }
}

impl GroupStateStorage for SnapshotGroupStateStorage {
    type Error = Infallible;

    fn state(&self, group_id: &[u8]) -> Result<Option<Zeroizing<Vec<u8>>>, Self::Error> {
        let guard = self.inner.lock().unwrap();
        Ok(guard.get(group_id).and_then(|d| {
            B64.decode(d.state_b64.as_bytes())
                .ok()
                .map(Zeroizing::new)
        }))
    }

    fn epoch(&self, group_id: &[u8], epoch_id: u64) -> Result<Option<Zeroizing<Vec<u8>>>, Self::Error> {
        let guard = self.inner.lock().unwrap();
        Ok(guard.get(group_id).and_then(|d| {
            d.epochs
                .iter()
                .find(|e| e.id == epoch_id)
                .and_then(|e| B64.decode(e.data_b64.as_bytes()).ok())
                .map(Zeroizing::new)
        }))
    }

    fn write(
        &mut self,
        state: GroupState,
        epoch_inserts: Vec<EpochRecord>,
        epoch_updates: Vec<EpochRecord>,
    ) -> Result<(), Self::Error> {
        let mut guard = self.inner.lock().unwrap();
        let state_b64 = B64.encode(&*state.data);
        let entry = guard.entry(state.id).or_insert_with(|| StoredGroupData {
            state_b64: state_b64.clone(),
            epochs: VecDeque::new(),
        });
        entry.state_b64 = state_b64;

        for upd in epoch_updates {
            if let Some(existing) = entry.epochs.iter_mut().find(|e| e.id == upd.id) {
                existing.data_b64 = B64.encode(&*upd.data);
            }
        }
        for ins in epoch_inserts {
            entry.epochs.push_back(StoredEpochRecord {
                id: ins.id,
                data_b64: B64.encode(&*ins.data),
            });
        }
        while entry.epochs.len() > self.max_epoch_retention {
            entry.epochs.pop_front();
        }
        Ok(())
    }

    fn max_epoch_id(&self, group_id: &[u8]) -> Result<Option<u64>, Self::Error> {
        Ok(self
            .inner
            .lock()
            .unwrap()
            .get(group_id)
            .and_then(|d| d.epochs.back().map(|e| e.id)))
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
struct StoredKeyPackage {
    key_package_bytes_b64: String,
    init_key_b64: String,
    leaf_node_key_b64: String,
    expiration: u64,
}

/// Thread-safe, snapshot-serializable [`KeyPackageStorage`].
#[derive(Debug, Clone, Default)]
pub struct SnapshotKeyPackageStorage {
    inner: Arc<Mutex<BTreeMap<Vec<u8>, KeyPackageData>>>,
}

impl SnapshotKeyPackageStorage {
    fn export_all(&self) -> BTreeMap<String, StoredKeyPackage> {
        self.inner
            .lock()
            .unwrap()
            .iter()
            .map(|(k, v)| {
                (
                    B64.encode(k),
                    StoredKeyPackage {
                        key_package_bytes_b64: B64.encode(&v.key_package_bytes),
                        init_key_b64: B64.encode(&*v.init_key),
                        leaf_node_key_b64: B64.encode(&*v.leaf_node_key),
                        expiration: v.expiration,
                    },
                )
            })
            .collect()
    }

    fn import_all(&self, map: BTreeMap<String, StoredKeyPackage>) -> Result<(), RcsError> {
        let mut guard = self.inner.lock().unwrap();
        for (k_b64, v) in map {
            let k = B64
                .decode(k_b64.as_bytes())
                .map_err(|e| RcsError::Mls(format!("invalid kp key base64: {e}")))?;
            let key_package_bytes = B64
                .decode(v.key_package_bytes_b64.as_bytes())
                .map_err(|e| RcsError::Mls(format!("invalid kp bytes base64: {e}")))?;
            let init_key = B64
                .decode(v.init_key_b64.as_bytes())
                .map_err(|e| RcsError::Mls(format!("invalid kp init_key base64: {e}")))?;
            let leaf_node_key = B64
                .decode(v.leaf_node_key_b64.as_bytes())
                .map_err(|e| RcsError::Mls(format!("invalid kp leaf_node_key base64: {e}")))?;
            guard.insert(
                k,
                KeyPackageData::new(
                    key_package_bytes,
                    init_key.into(),
                    leaf_node_key.into(),
                    v.expiration,
                ),
            );
        }
        Ok(())
    }
}

impl KeyPackageStorage for SnapshotKeyPackageStorage {
    type Error = Infallible;

    fn delete(&mut self, id: &[u8]) -> Result<(), Self::Error> {
        self.inner.lock().unwrap().remove(id);
        Ok(())
    }

    fn insert(&mut self, id: Vec<u8>, pkg: KeyPackageData) -> Result<(), Self::Error> {
        self.inner.lock().unwrap().insert(id, pkg);
        Ok(())
    }

    fn get(&self, id: &[u8]) -> Result<Option<KeyPackageData>, Self::Error> {
        Ok(self.inner.lock().unwrap().get(id).cloned())
    }
}

/// Concrete `mls-rs` client configuration backed strictly by pure RustCrypto
/// and snapshot-serializable storage providers.
pub type VelaMlsConfig = WithKeyPackageRepo<
    SnapshotKeyPackageStorage,
    WithGroupStateStorage<
        SnapshotGroupStateStorage,
        WithCryptoProvider<
            RustCryptoProvider,
            WithIdentityProvider<BasicIdentityProvider, BaseConfig>,
        >,
    >,
>;

// ============================================================================
// Wire Envelope & Snapshot Types
// ============================================================================

/// Authenticated RFC 9420 MLS ciphertext envelope carrying an encrypted CPIM payload.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct MlsCiphertextEnvelope {
    pub group_id: Vec<u8>,
    pub epoch: u64,
    pub sender_identity: String,
    /// Authenticated associated data bound to group ID, epoch, and sender identity.
    pub authenticated_data: Vec<u8>,
    /// RFC 9420 TLS-serialized `MLSMessage` (PrivateMessage).
    pub mls_message_bytes: Vec<u8>,
}

impl MlsCiphertextEnvelope {
    pub fn to_json(&self) -> Result<String, RcsError> {
        Ok(serde_json::to_string(self)?)
    }

    pub fn from_json(json: &str) -> Result<Self, RcsError> {
        Ok(serde_json::from_str(json)?)
    }

    pub fn to_bytes(&self) -> Result<Vec<u8>, RcsError> {
        Ok(serde_json::to_vec(self)?)
    }

    pub fn from_bytes(bytes: &[u8]) -> Result<Self, RcsError> {
        Ok(serde_json::from_slice(bytes)?)
    }
}

/// Output produced by an MLS commit (`add_member`, `remove_member`, or `update_key`).
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MlsCommitResult {
    pub new_epoch: u64,
    /// Commit `MLSMessage` bytes to broadcast to existing group members.
    pub commit_bytes: Vec<u8>,
    /// Welcome `MLSMessage` bytes (present when adding a new member).
    pub welcome_bytes: Vec<Vec<u8>>,
}

/// Serializable snapshot of an [`MlsParticipant`] (identity + Ed25519 keys + key packages + groups).
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MlsParticipantSnapshot {
    pub identity: String,
    pub signing_secret_b64: String,
    pub signing_public_b64: String,
    key_packages: BTreeMap<String, StoredKeyPackage>,
    groups: BTreeMap<String, StoredGroupData>,
}

/// Serializable snapshot of a single [`MlsGroupSession`] state for persistence in `msg-storage`.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MlsGroupSnapshot {
    pub group_id: Vec<u8>,
    pub epoch: u64,
    data: StoredGroupData,
}

// ============================================================================
// Participant & Group Session API
// ============================================================================

/// Local MLS participant identity owning an Ed25519 signing keypair and MLS client state.
pub struct MlsParticipant {
    identity: String,
    signing_secret: Zeroizing<Vec<u8>>,
    signing_public: Vec<u8>,
    group_storage: SnapshotGroupStateStorage,
    kp_storage: SnapshotKeyPackageStorage,
    client: Client<VelaMlsConfig>,
}

impl MlsParticipant {
    /// Generates a new MLS participant identity with a fresh Ed25519 signing keypair.
    pub fn generate(identity: impl Into<String>) -> Result<Self, RcsError> {
        let identity = identity.into();
        let crypto = RustCryptoProvider::new();
        let cs = crypto
            .cipher_suite_provider(DEFAULT_MLS_CIPHERSUITE)
            .ok_or_else(|| RcsError::Mls("CURVE25519_CHACHA20 ciphersuite unavailable".into()))?;
        let (secret, public) = cs
            .signature_key_generate()
            .map_err(|e| RcsError::Mls(format!("failed to generate Ed25519 keypair: {e}")))?;

        let secret_bytes = Zeroizing::new(secret.as_bytes().to_vec());
        let public_bytes = public.as_bytes().to_vec();

        Self::from_raw_keys(
            identity,
            secret_bytes,
            public_bytes,
            SnapshotGroupStateStorage::default(),
            SnapshotKeyPackageStorage::default(),
        )
    }

    fn from_raw_keys(
        identity: String,
        signing_secret: Zeroizing<Vec<u8>>,
        signing_public: Vec<u8>,
        group_storage: SnapshotGroupStateStorage,
        kp_storage: SnapshotKeyPackageStorage,
    ) -> Result<Self, RcsError> {
        let crypto = RustCryptoProvider::new();
        let basic_cred = BasicCredential::new(identity.as_bytes().to_vec());
        let signing_identity = SigningIdentity::new(
            basic_cred.into_credential(),
            signing_public.clone().into(),
        );
        let client = Client::builder()
            .identity_provider(BasicIdentityProvider)
            .crypto_provider(crypto)
            .group_state_storage(group_storage.clone())
            .key_package_repo(kp_storage.clone())
            .signing_identity(
                signing_identity,
                signing_secret.to_vec().into(),
                DEFAULT_MLS_CIPHERSUITE,
            )
            .build();

        Ok(Self {
            identity,
            signing_secret,
            signing_public,
            group_storage,
            kp_storage,
            client,
        })
    }

    pub fn identity(&self) -> &str {
        &self.identity
    }

    pub fn signing_public_key(&self) -> &[u8] {
        &self.signing_public
    }

    /// Generates a fresh RFC 9420 `KeyPackage` (TLS-serialized bytes) for asynchronous group invites.
    pub fn generate_key_package(&self) -> Result<Vec<u8>, RcsError> {
        let kp_msg = self
            .client
            .generate_key_package_message(Default::default(), Default::default(), None)
            .map_err(|e| RcsError::Mls(format!("failed to generate KeyPackage: {e}")))?;
        kp_msg
            .to_bytes()
            .map_err(|e| RcsError::Mls(format!("failed to serialize KeyPackage: {e}")))
    }

    /// Creates a new MLS group (1:1 or multi-party). Pass `group_id = None` for a random ID.
    pub fn create_group(&self, group_id: Option<Vec<u8>>) -> Result<MlsGroupSession, RcsError> {
        let mut group = match group_id {
            Some(gid) => self
                .client
                .create_group_with_id(gid, Default::default(), Default::default(), None)
                .map_err(|e| RcsError::Mls(format!("failed to create MLS group: {e}")))?,
            None => self
                .client
                .create_group(Default::default(), Default::default(), None)
                .map_err(|e| RcsError::Mls(format!("failed to create MLS group: {e}")))?,
        };
        group
            .write_to_storage()
            .map_err(|e| RcsError::Mls(format!("failed to persist new MLS group: {e}")))?;
        Ok(MlsGroupSession {
            local_identity: self.identity.clone(),
            group_storage: self.group_storage.clone(),
            group,
        })
    }

    /// Joins an existing MLS group from a TLS-serialized RFC 9420 `Welcome` message.
    pub fn join_from_welcome(&self, welcome_bytes: &[u8]) -> Result<MlsGroupSession, RcsError> {
        let welcome = MlsMessage::from_bytes(welcome_bytes)
            .map_err(|e| RcsError::Mls(format!("invalid Welcome message bytes: {e}")))?;
        let (mut group, _info) = self
            .client
            .join_group(None, &welcome, None)
            .map_err(|e| RcsError::Mls(format!("failed to join MLS group from Welcome: {e}")))?;
        group
            .write_to_storage()
            .map_err(|e| RcsError::Mls(format!("failed to persist joined MLS group: {e}")))?;
        Ok(MlsGroupSession {
            local_identity: self.identity.clone(),
            group_storage: self.group_storage.clone(),
            group,
        })
    }

    /// Restores a previously persisted group session from this participant's storage.
    pub fn load_group(&self, group_id: &[u8]) -> Result<MlsGroupSession, RcsError> {
        let group = self
            .client
            .load_group(group_id)
            .map_err(|e| RcsError::Mls(format!("failed to load MLS group: {e}")))?;
        Ok(MlsGroupSession {
            local_identity: self.identity.clone(),
            group_storage: self.group_storage.clone(),
            group,
        })
    }

    /// Restores a group session from an external [`MlsGroupSnapshot`] (e.g. loaded from `msg-storage`).
    pub fn load_group_from_snapshot_json(
        &self,
        snapshot_json: &str,
    ) -> Result<MlsGroupSession, RcsError> {
        let snap: MlsGroupSnapshot = serde_json::from_str(snapshot_json)?;
        self.group_storage
            .import_group(snap.group_id.clone(), snap.data);
        self.load_group(&snap.group_id)
    }

    /// Exports the entire participant state (including secret signing key, key packages, and groups).
    pub fn export_snapshot_json(&self) -> Result<String, RcsError> {
        let snap = MlsParticipantSnapshot {
            identity: self.identity.clone(),
            signing_secret_b64: B64.encode(&*self.signing_secret),
            signing_public_b64: B64.encode(&self.signing_public),
            key_packages: self.kp_storage.export_all(),
            groups: self.group_storage.export_all(),
        };
        Ok(serde_json::to_string(&snap)?)
    }

    /// Restores a full [`MlsParticipant`] from a JSON snapshot.
    pub fn import_snapshot_json(json: &str) -> Result<Self, RcsError> {
        let snap: MlsParticipantSnapshot = serde_json::from_str(json)?;
        let secret = Zeroizing::new(
            B64.decode(snap.signing_secret_b64.as_bytes())
                .map_err(|e| RcsError::Mls(format!("invalid signing secret base64: {e}")))?,
        );
        let public = B64
            .decode(snap.signing_public_b64.as_bytes())
            .map_err(|e| RcsError::Mls(format!("invalid signing public key base64: {e}")))?;

        let group_storage = SnapshotGroupStateStorage::default();
        group_storage.import_all(snap.groups)?;
        let kp_storage = SnapshotKeyPackageStorage::default();
        kp_storage.import_all(snap.key_packages)?;

        Self::from_raw_keys(snap.identity, secret, public, group_storage, kp_storage)
    }
}

/// Active RFC 9420 MLS group session bound to a local participant.
pub struct MlsGroupSession {
    local_identity: String,
    group_storage: SnapshotGroupStateStorage,
    group: Group<VelaMlsConfig>,
}

impl MlsGroupSession {
    pub fn group_id(&self) -> &[u8] {
        self.group.group_id()
    }

    pub fn epoch(&self) -> u64 {
        self.group.current_epoch()
    }

    /// Returns the list of participant identity strings in the current roster.
    pub fn roster_identities(&self) -> Vec<String> {
        self.group
            .roster()
            .members()
            .into_iter()
            .filter_map(|m| {
                m.signing_identity
                    .credential
                    .as_basic()
                    .and_then(|b| std::str::from_utf8(&b.identifier).ok())
                    .map(str::to_string)
            })
            .collect()
    }

    /// Adds a member using their TLS-serialized `KeyPackage`, returning `Commit` + `Welcome`.
    pub fn add_member(&mut self, key_package_bytes: &[u8]) -> Result<MlsCommitResult, RcsError> {
        let kp = MlsMessage::from_bytes(key_package_bytes)
            .map_err(|e| RcsError::Mls(format!("invalid member KeyPackage: {e}")))?;
        let commit_out = self
            .group
            .commit_builder()
            .add_member(kp)
            .map_err(|e| RcsError::Mls(format!("add_member failed: {e}")))?
            .build()
            .map_err(|e| RcsError::Mls(format!("commit build failed: {e}")))?;
        self.group
            .apply_pending_commit()
            .map_err(|e| RcsError::Mls(format!("apply_pending_commit failed: {e}")))?;
        self.group
            .write_to_storage()
            .map_err(|e| RcsError::Mls(format!("persist group failed: {e}")))?;

        let commit_bytes = commit_out
            .commit_message
            .to_bytes()
            .map_err(|e| RcsError::Mls(format!("serialize commit failed: {e}")))?;
        let welcome_bytes = commit_out
            .welcome_messages
            .iter()
            .map(|w| {
                w.to_bytes()
                    .map_err(|e| RcsError::Mls(format!("serialize welcome failed: {e}")))
            })
            .collect::<Result<Vec<_>, _>>()?;

        Ok(MlsCommitResult {
            new_epoch: self.group.current_epoch(),
            commit_bytes,
            welcome_bytes,
        })
    }

    /// Removes a member by identity string and immediately rotates the epoch key (post-compromise security).
    pub fn remove_member(&mut self, target_identity: &str) -> Result<MlsCommitResult, RcsError> {
        let leaf_index = self
            .group
            .roster()
            .members()
            .into_iter()
            .find(|m| {
                m.signing_identity
                    .credential
                    .as_basic()
                    .and_then(|b| std::str::from_utf8(&b.identifier).ok())
                    == Some(target_identity)
            })
            .map(|m| m.index)
            .ok_or_else(|| {
                RcsError::Mls(format!("member '{target_identity}' not found in group roster"))
            })?;

        let commit_out = self
            .group
            .commit_builder()
            .remove_member(leaf_index)
            .map_err(|e| RcsError::Mls(format!("remove_member failed: {e}")))?
            .build()
            .map_err(|e| RcsError::Mls(format!("remove commit build failed: {e}")))?;
        self.group
            .apply_pending_commit()
            .map_err(|e| RcsError::Mls(format!("apply_pending_commit failed: {e}")))?;
        self.group
            .write_to_storage()
            .map_err(|e| RcsError::Mls(format!("persist group failed: {e}")))?;

        let commit_bytes = commit_out
            .commit_message
            .to_bytes()
            .map_err(|e| RcsError::Mls(format!("serialize remove commit failed: {e}")))?;
        Ok(MlsCommitResult {
            new_epoch: self.group.current_epoch(),
            commit_bytes,
            welcome_bytes: Vec::new(),
        })
    }

    /// Issues an empty self-update commit rotating this member's TreeKEM leaf secret (PCS ratchet).
    pub fn update_key(&mut self) -> Result<MlsCommitResult, RcsError> {
        let commit_out = self
            .group
            .commit_builder()
            .build()
            .map_err(|e| RcsError::Mls(format!("self-update commit build failed: {e}")))?;
        self.group
            .apply_pending_commit()
            .map_err(|e| RcsError::Mls(format!("apply_pending_commit failed: {e}")))?;
        self.group
            .write_to_storage()
            .map_err(|e| RcsError::Mls(format!("persist group failed: {e}")))?;

        let commit_bytes = commit_out
            .commit_message
            .to_bytes()
            .map_err(|e| RcsError::Mls(format!("serialize update commit failed: {e}")))?;
        Ok(MlsCommitResult {
            new_epoch: self.group.current_epoch(),
            commit_bytes,
            welcome_bytes: Vec::new(),
        })
    }

    /// Processes an incoming RFC 9420 `Commit` message and advances the group epoch.
    pub fn process_commit(&mut self, commit_bytes: &[u8]) -> Result<u64, RcsError> {
        let msg = MlsMessage::from_bytes(commit_bytes)
            .map_err(|e| RcsError::Mls(format!("invalid Commit message bytes: {e}")))?;
        match self
            .group
            .process_incoming_message(msg)
            .map_err(|e| RcsError::Mls(format!("failed to process Commit: {e}")))?
        {
            ReceivedMessage::Commit(_) => {
                self.group
                    .write_to_storage()
                    .map_err(|e| RcsError::Mls(format!("persist group failed: {e}")))?;
                Ok(self.group.current_epoch())
            }
            _ => Err(RcsError::Mls("expected MLS Commit message".into())),
        }
    }

    /// Encrypts an RFC 3862 [`CpimMessage`] as an authenticated RFC 9420 `PrivateMessage`.
    pub fn encrypt_cpim(&mut self, cpim: &CpimMessage) -> Result<MlsCiphertextEnvelope, RcsError> {
        let group_id = self.group.group_id().to_vec();
        let epoch = self.group.current_epoch();
        let aad = build_aad(&group_id, epoch, &self.local_identity);
        let plaintext = cpim.to_bytes();

        let msg = self
            .group
            .encrypt_application_message(&plaintext, aad.clone())
            .map_err(|e| RcsError::Mls(format!("MLS encrypt failed: {e}")))?;
        self.group
            .write_to_storage()
            .map_err(|e| RcsError::Mls(format!("persist group failed: {e}")))?;
        let mls_message_bytes = msg
            .to_bytes()
            .map_err(|e| RcsError::Mls(format!("serialize MLS ciphertext failed: {e}")))?;

        Ok(MlsCiphertextEnvelope {
            group_id,
            epoch,
            sender_identity: self.local_identity.clone(),
            authenticated_data: aad,
            mls_message_bytes,
        })
    }

    /// Decrypts and verifies an authenticated [`MlsCiphertextEnvelope`], returning the inner
    /// [`CpimMessage`] and authenticated sender identity from the MLS ratchet tree.
    pub fn decrypt_cpim(
        &mut self,
        envelope: &MlsCiphertextEnvelope,
    ) -> Result<(CpimMessage, String), RcsError> {
        if envelope.group_id != self.group.group_id() {
            return Err(RcsError::Mls("MLS ciphertext group_id mismatch".into()));
        }
        // Strict forward secrecy check: reject envelopes from superseded epochs.
        if envelope.epoch != self.group.current_epoch() {
            return Err(RcsError::Mls(format!(
                "MLS epoch mismatch: envelope epoch {} != current epoch {}",
                envelope.epoch,
                self.group.current_epoch()
            )));
        }

        let msg = MlsMessage::from_bytes(&envelope.mls_message_bytes)
            .map_err(|e| RcsError::Mls(format!("invalid MLS ciphertext bytes: {e}")))?;
        let received = self
            .group
            .process_incoming_message(msg)
            .map_err(|e| RcsError::Mls(format!("MLS decrypt/verify failed: {e}")))?;

        match received {
            ReceivedMessage::ApplicationMessage(app) => {
                if app.authenticated_data != envelope.authenticated_data {
                    return Err(RcsError::Mls("MLS authenticated_data mismatch".into()));
                }
                let sender = self
                    .group
                    .roster()
                    .member_with_index(app.sender_index)
                    .ok()
                    .and_then(|m| {
                        m.signing_identity
                            .credential
                            .as_basic()
                            .and_then(|b| std::str::from_utf8(&b.identifier).ok())
                            .map(str::to_string)
                    })
                    .ok_or_else(|| {
                        RcsError::Mls(format!(
                            "unable to resolve sender identity for leaf {}",
                            app.sender_index
                        ))
                    })?;
                if sender != envelope.sender_identity {
                    return Err(RcsError::Mls(format!(
                        "MLS sender spoofing detected: envelope claims '{}' but ratchet tree verified '{sender}'",
                        envelope.sender_identity
                    )));
                }
                self.group
                    .write_to_storage()
                    .map_err(|e| RcsError::Mls(format!("persist group failed: {e}")))?;
                let cpim = CpimMessage::parse(app.data())?;
                Ok((cpim, sender))
            }
            _ => Err(RcsError::Mls("expected MLS ApplicationMessage".into())),
        }
    }

    /// Exports this group's current snapshot as JSON for persistence in `msg-storage`.
    pub fn export_snapshot_json(&mut self) -> Result<String, RcsError> {
        self.group
            .write_to_storage()
            .map_err(|e| RcsError::Mls(format!("persist group before export failed: {e}")))?;
        let data = self
            .group_storage
            .export_group(self.group.group_id())
            .ok_or_else(|| RcsError::Mls("group state missing from storage".into()))?;
        let snap = MlsGroupSnapshot {
            group_id: self.group.group_id().to_vec(),
            epoch: self.group.current_epoch(),
            data,
        };
        Ok(serde_json::to_string(&snap)?)
    }

    /// Exports this group's current snapshot as raw UTF-8 JSON bytes.
    pub fn export_snapshot_bytes(&mut self) -> Result<Vec<u8>, RcsError> {
        Ok(self.export_snapshot_json()?.into_bytes())
    }
}

fn build_aad(group_id: &[u8], epoch: u64, sender: &str) -> Vec<u8> {
    let mut aad = Vec::with_capacity(group_id.len() + 8 + sender.len() + 2);
    aad.extend_from_slice(b"v1");
    aad.extend_from_slice(group_id);
    aad.extend_from_slice(&epoch.to_be_bytes());
    aad.extend_from_slice(sender.as_bytes());
    aad
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn mls_group_lifecycle_forward_secrecy_and_snapshot_roundtrip() {
        let alice = MlsParticipant::generate("sip:+14155550101@ims").unwrap();
        let bob = MlsParticipant::generate("sip:+14155550102@ims").unwrap();
        let carol = MlsParticipant::generate("sip:+14155550103@ims").unwrap();

        let mut alice_group = alice.create_group(Some(b"chat-group-1".to_vec())).unwrap();
        let bob_kp = bob.generate_key_package().unwrap();
        let add_bob = alice_group.add_member(&bob_kp).unwrap();
        let mut bob_group = bob.join_from_welcome(&add_bob.welcome_bytes[0]).unwrap();

        assert_eq!(alice_group.epoch(), bob_group.epoch());
        assert_eq!(alice_group.roster_identities().len(), 2);

        // Encrypt/decrypt CPIM in epoch 1.
        let cpim1 = CpimMessage::plain_text(alice.identity(), bob.identity(), "Hello Bob (E2EE)");
        let env1 = alice_group.encrypt_cpim(&cpim1).unwrap();
        let (dec1, sender1) = bob_group.decrypt_cpim(&env1).unwrap();
        assert_eq!(sender1, alice.identity());
        assert_eq!(dec1.body_text().unwrap(), "Hello Bob (E2EE)");

        // Add Carol -> epoch advances to 2.
        let carol_kp = carol.generate_key_package().unwrap();
        let add_carol = alice_group.add_member(&carol_kp).unwrap();
        bob_group.process_commit(&add_carol.commit_bytes).unwrap();
        let mut carol_group = carol.join_from_welcome(&add_carol.welcome_bytes[0]).unwrap();
        assert_eq!(alice_group.roster_identities().len(), 3);

        // Forward secrecy: old epoch 1 message cannot be decrypted in epoch 2.
        assert!(carol_group.decrypt_cpim(&env1).is_err());

        // Self-update ratchet advances epoch.
        let upd = alice_group.update_key().unwrap();
        bob_group.process_commit(&upd.commit_bytes).unwrap();
        carol_group.process_commit(&upd.commit_bytes).unwrap();

        // Remove Carol -> epoch rotates (post-compromise security).
        let rem = alice_group.remove_member(carol.identity()).unwrap();
        bob_group.process_commit(&rem.commit_bytes).unwrap();
        assert_eq!(alice_group.roster_identities().len(), 2);

        let cpim_after = CpimMessage::plain_text(alice.identity(), bob.identity(), "Post-removal secret");
        let env_after = alice_group.encrypt_cpim(&cpim_after).unwrap();
        let (dec_after, _) = bob_group.decrypt_cpim(&env_after).unwrap();
        assert_eq!(dec_after.body_text().unwrap(), "Post-removal secret");
        assert!(carol_group.decrypt_cpim(&env_after).is_err());

        // Snapshot serialization round-trip.
        let snap_json = alice_group.export_snapshot_json().unwrap();
        let alice_snap = alice.export_snapshot_json().unwrap();
        let alice_restored = MlsParticipant::import_snapshot_json(&alice_snap).unwrap();
        let mut restored_group = alice_restored.load_group_from_snapshot_json(&snap_json).unwrap();
        assert_eq!(restored_group.epoch(), alice_group.epoch());
        let env_restored = restored_group
            .encrypt_cpim(&CpimMessage::plain_text(alice.identity(), bob.identity(), "After reload"))
            .unwrap();
        let (dec_restored, _) = bob_group.decrypt_cpim(&env_restored).unwrap();
        assert_eq!(dec_restored.body_text().unwrap(), "After reload");
    }
}
