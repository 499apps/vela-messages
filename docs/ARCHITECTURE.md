# Vela Messages — Architecture

**Vela Messages** (`org.velamessages.app`) is a 100% free, ad-free, zero-telemetry, zero-AI-bloat Android Messaging app built with a **pure-Rust core** bridged via **UniFFI** into a native **Kotlin + Jetpack Compose Material 3** Android shell.

## High-Level Design

```
┌───────────────────────────────────────────────────────────────────┐
│  android-app/ (Kotlin + Jetpack Compose + Material 3)             │
│  ├─ ui/ (9 screens: Inbox, Thread, Passbook, Spam, Trash,         │
│  │       RCS Settings, LAN Sync, Backup, Settings + AMOLED/Fonts) │
│  ├─ platform/telephony/ (Default SMS Role, SMS/MMS, Dual-SIM)     │
│  ├─ platform/rcs/ (Android 12+ SipDelegateManager bridge)         │
│  ├─ platform/background/ (Undo-Send, Scheduled, Reminders, OTP)   │
│  ├─ platform/notifications/ (1-tap Copy OTP, per-contact, redact) │
│  ├─ platform/security/ (BiometricPrompt Vault unlock)             │
│  └─ platform/lansync/ (Foreground Service + ZXing QR generator)   │
└──────────────────────────┬────────────────────────────────────────┘
                           │ UniFFI 0.28 (libvela_core.so)
┌──────────────────────────┴────────────────────────────────────────┐
│  rust-core/ (8-crate Cargo workspace, pure-Rust crypto/TLS)       │
│  ├─ msg-ffi          UniFFI facade (VelaEngine + callbacks)       │
│  ├─ msg-domain       Canonical shared types & dedup helpers       │
│  ├─ msg-storage      SQLite WAL + FTS5 + 30-day Trash + Vault     │
│  ├─ msg-intelligence Auto-categories, OTP, Passbook, iOS Tapbacks │
│  ├─ msg-spam         RegEx/Wildcard/Keyword rules + Quarantine    │
│  ├─ msg-rcs          GSMA UP 2.7/3.0 + RFC 9420 MLS E2EE          │
│  ├─ msg-backup       .velabak AEAD, XML/JSON/CSV/HTML, WebDAV     │
│  └─ msg-lan-sync     Local Wi-Fi HTTP/WS + zero-CDN Web Companion │
└───────────────────────────────────────────────────────────────────┘
```

## Rust Core Crates

| Crate | Purpose | Key Primitives |
| :--- | :--- | :--- |
| `msg-domain` | Canonical types | `Conversation`, `Message`, `TimestampInfo` (true sent vs arrived), `SimInfo`, `InboxCategory`, `PassbookCard`, `SpamRule`, `normalize_address`, `compute_dedup_key` |
| `msg-storage` | Local DB & Vault | `rusqlite` bundled SQLite + FTS5 (safe token escaping, global & in-thread search), 50k+ batch dedup import, unlimited pins, 30-day soft-delete Trash Bin, Argon2id + ChaCha20-Poly1305 Vault (`ZeroizeOnDrop`, AAD-bound to `message_id`) |
| `msg-intelligence` | On-device smart parsing | Weighted deterministic categorizer, OTP extractor (false-positive guards for dates/phones/amounts), Passbook (`BankTransaction`, `BillDue`, `PackageDelivery`, `TravelBooking`, `Appointment`), monthly spend summary, iOS Tapback add/remove parser |
| `msg-spam` | Reviewable spam defense | `ExactSender`, `SenderPrefix`, `Keyword`, `Wildcard`, ReDoS-bounded `Regex` (`1 MiB` size/DFA cap), whitelist-first override, preset packs (`PhishingUrls`, `PromotionalBulk`, `PoliticalSpam`), JSON import/export |
| `msg-rcs` | GSMA UP 2.7 / 3.0 RCS | ACS `<wap-provisioningdoc>` XML, SIP/SDP + RFC 2617/7616 Digest auth, RFC 4975 chunked MSRP, RFC 3862 CPIM (UP 2.7 reply/reaction/edit/delete), RFC 5438 IMDN, RFC 3994 `isComposing`, GSMA HTTP File Transfer XML, **RFC 9420 MLS E2EE** (`mls-rs` v0.58.2 + `mls-rs-crypto-rustcrypto` — zero OpenSSL/`aws-lc-sys`) |
| `msg-backup` | Portable data ownership | `.velabak` gzip + Argon2id + ChaCha20-Poly1305 backup/restore, Android SMS Backup & Restore XML, RFC 4180 CSV, JSON, standalone printable HTML/PDF transcript, WebDAV (`rustls`) |
| `msg-lan-sync` | Free PC/Web companion | Embedded `axum` HTTP/WebSocket server on local Wi-Fi, 256-bit QR pairing token, bearer session hashes, instant revoke-all, self-contained zero-CDN `assets/index.html` |
| `msg-ffi` | Native Android bridge | UniFFI 0.28 proc-macro API (`VelaEngine`), foreign callbacks (`OutboundSmsHost`, `SipDelegateHost`), `cdylib` (`libvela_core.so`), `uniffi-bindgen` binary |

## Why Rust + Native Kotlin (Instead of Pure-Rust UI or Blood)

- **Android Default SMS Handler Compliance:** `RoleManager.ROLE_SMS` requires static manifest receivers (`SMS_DELIVER`, `WAP_PUSH_DELIVER`), `HeadlessSmsSendService`, and `Telephony` provider integration. Native Kotlin/Jetpack Compose handles IME, partial text selection (`SelectionContainer`), Material You, AMOLED black, and accessibility cleanly.
- **Rust Where Reliability Matters:** Untrusted carrier PDUs, SIP/MSRP parsing, RegEx spam evaluation, SQLite FTS5 indexing, `.velabak` backups, embedded Wi-Fi web server, and RFC 9420 MLS cryptography all execute safely with zero garbage-collection pauses in Rust.
- **Zero C/OpenSSL Cross-Compile Fragility:** Strictly uses `rustls` and `RustCrypto` (`mls-rs-crypto-rustcrypto`) so Windows → Android NDK cross-compilation works cleanly without OpenSSL, Perl, NASM, or CMake.
