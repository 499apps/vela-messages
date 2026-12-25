# Marketing Launch Kit — Vela Messages v1.0.0

## Tagline
> **Messaging built like a precision instrument.**  
> 100% free, ad-free, zero-telemetry Android SMS/MMS/RCS powered by Rust + Jetpack Compose.

---

## 1. Reddit (`r/androidapps`, `r/rust`, `r/privacy`)
**Title:** I built Vela Messages — a 100% free, MIT-licensed Android SMS/MMS/RCS app with a Rust core, fidget-spinner rotary wheel & instant offline previews

**Body:**
I got tired of bloated, ad-riddled, telemetry-heavy messaging apps — so I built **Vela Messages** (`org.velamessages.app`) from scratch using **8 pure-Rust crates** (SQLite WAL + FTS5, `mls-rs` E2EE, regex spam defense, backup/export, LAN desktop sync) wired through **UniFFI 0.28** to a crisp **Material 3 Jetpack Compose** UI.

**Highlights:**
- **Mechanical half-rotary thumb wheel** with fidget-spinner inertia & velocity-matched linear-motor haptics (jump straight to Chats, Folders, Images, Files, Addresses, Links, Codes, Emails, or Phones).
- **Instant offline previews** for local photos, PDFs, spreadsheets, blueprint schematics, deterministic vector mini-maps, OTP codes & tracking barcodes — zero network requests.
- **Smart offline Passbook & OTP auto-delete** (bank debits/credits, bills due, packages, flight PNRs).
- **Biometric Vault** (`Argon2id` + `ChaCha20-Poly1305`) + **ReDoS-bounded Regex spam shield**.
- **1-tap Dual-SIM toggle**, undo-send countdown, scheduled messages, true SMSC origin timestamps.
- **Zero-CDN Wi-Fi LAN Desktop Sync** paired via QR code + open `.velabak`, XML, JSON, CSV, HTML & WebDAV exports.
- **Honest 3-mode GSMA RCS UP 2.7/3.0 architecture** (runtime `SipDelegateManager` probe, optional Direct IMS over TLS, pure-Rust RFC 9420 MLS E2EE).
- **MIT Licensed** — free for personal and commercial use. Zero ads, zero trackers, zero cloud accounts.

GitHub & APK: https://github.com/499apps/vela-messages  
Website: https://499apps.github.io/vela-messages/

Feedback, PRs, and stars are hugely welcome!

---

## 2. X / Twitter Launch Thread
1. Tired of bloated SMS apps with ads & tracking? Meet **Vela Messages v1.0.0** — a 100% free, zero-telemetry Android SMS/MMS/RCS app powered by **Rust + Jetpack Compose** (MIT License).
2. The signature UX: a **mechanical half-rotary thumb wheel** that coasts like a fidget spinner with velocity-matched linear-motor haptics. Flick right to jump straight into Photos, Files, Addresses, Links, OTP Codes, Emails, or Phones.
3. Everything runs **100% offline on-device**: instant PDF/image previews, vector mini-maps, bank/bill Passbook cards, regex spam blocking, and Argon2id + ChaCha20-Poly1305 Vault locking.
4. Under the hood: 8 pure-Rust crates (`sqlx`/SQLite FTS5, `mls-rs` RFC 9420 E2EE, `axum` zero-CDN LAN Wi-Fi companion, `rustls`, zero OpenSSL) bridged via UniFFI 0.28. Android 15+ 16 KB page-size aligned.
5. Free for personal & commercial use (MIT). Grab the signed APK or build from source: https://github.com/499apps/vela-messages

---

## 3. Hacker News (`Show HN`)
**Title:** `Show HN: Vela Messages – Open-source Android SMS/MMS/RCS app with a Rust core (MIT)`  
**URL:** `https://github.com/499apps/vela-messages`

**First comment:**
Hi HN — Vela Messages is a local-first Android default SMS/MMS/RCS handler combining an 8-crate pure-Rust engine (`msg-domain`, `msg-storage` SQLite WAL+FTS5, `msg-intelligence`, `msg-spam`, `msg-rcs` w/ `mls-rs`, `msg-backup`, `msg-lan-sync`, `msg-ffi` via UniFFI 0.28) with a native Kotlin/Jetpack Compose UI. Zero OpenSSL/`aws-lc-sys`, zero external CDNs in the LAN web companion, zero analytics, MIT licensed. Happy to answer questions on the Rust↔UniFFI bridge, 16 KB ELF alignment, or the 3-mode GSMA RCS design!

---

## 4. Product Hunt
- **Name:** Vela Messages
- **Tagline:** Free, private Android SMS/RCS app powered by Rust
- **Topics:** Android, Open Source, Privacy, Messaging
- **Pricing:** Free (MIT Open Source)
