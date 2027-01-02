<div align="center">

<img src="docs/marketing/hero-banner.png" alt="Vela Messages — Free, Private, Rust-Powered Android Messaging" width="100%" />

# Vela Messages

**Messaging built like a precision instrument.**  
100% free, ad-free, zero-telemetry Android SMS/MMS/RCS app powered by an **8-crate pure-Rust engine** and **Material 3 Jetpack Compose**.

[![License: MIT](https://img.shields.io/badge/License-MIT-34D399?style=for-the-badge)](LICENSE)
[![Rust](https://img.shields.io/badge/Rust-Core%20%2B%20UniFFI%200.28-F97316?style=for-the-badge&logo=rust&logoColor=white)](rust-core/)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20%7C%20API%2036%20%7C%2016KB-38BDF8?style=for-the-badge&logo=android&logoColor=white)](android-app/)
[![Release](https://img.shields.io/badge/Release-v1.2.32-8B5CF6?style=for-the-badge)](https://github.com/499apps/vela-messages/releases)
[![Zero Telemetry](https://img.shields.io/badge/Telemetry-Zero-10B981?style=for-the-badge)](docs/PRIVACY_POLICY.md)

[Download APK](https://github.com/499apps/vela-messages/releases/latest) · [Website](https://499apps.com/vela/) · [Privacy Policy](docs/PRIVACY_POLICY.md) · [Architecture](docs/ARCHITECTURE.md) · [Release Channels](docs/RELEASE_CHANNELS.md)

</div>

---

## Screenshots

<table>
  <tr>
    <td align="center" width="33%"><img src="docs/marketing/screenshots/01_rotary_wheel.png" width="100%" /><br/><b>Mechanical Rotary Wheel</b></td>
    <td align="center" width="33%"><img src="docs/marketing/screenshots/02_instant_previews.png" width="100%" /><br/><b>Instant Offline Previews</b></td>
    <td align="center" width="33%"><img src="docs/marketing/screenshots/03_passbook_otp.png" width="100%" /><br/><b>Passbook &amp; 1-Tap OTPs</b></td>
  </tr>
  <tr>
    <td align="center" width="33%"><img src="docs/marketing/screenshots/04_rcs_mls_vault.png" width="100%" /><br/><b>RCS · MLS E2EE · Vault</b></td>
    <td align="center" width="33%"><img src="docs/marketing/screenshots/05_spam_dual_sim.png" width="100%" /><br/><b>Regex Spam &amp; Dual-SIM</b></td>
    <td align="center" width="33%"><img src="docs/marketing/screenshots/06_lan_sync_backup.png" width="100%" /><br/><b>LAN Sync &amp; Open Exports</b></td>
  </tr>
</table>

<p align="center">
  <img src="docs/marketing/feature-graphic.png" alt="Vela Messages Feature Graphic" width="100%" />
</p>

---

## Why Vela Messages?

- **Mechanical Half-Rotary Thumb Wheel** — Anchored right in the one-handed thumb zone. Flick fast for **fidget-spinner freewheel inertia** with **velocity-matched linear-motor haptics** (`VibrationEffect.Composition`), and tap the centered hub to jump straight into **Chats, Starred, Folders, Images, Videos, Files, Addresses, Links, Codes, Emails, Phones, or Settings**.
- **Instant Offline Previews & Rich Link Carousel** — Real local photos (downsampled off the main thread), PDF page-1 thumbnails via `PdfRenderer`, spreadsheet/blueprint document sheets, **deterministic offline vector mini-maps** for street addresses & map links, spaced monospace OTP digits, tracking barcodes, and a **large horizontal link preview carousel** showing Google Maps place names, street addresses, and photos (opt-outable in Settings, always off for spam).
- **Smart MMS Thread Unification** — Incoming 1-on-1 MMS photos, GIFs, and attachments automatically stay inside your existing contact conversation (stripping your own SIM number and canonicalizing `+1`/10-digit formats) and heal any previously split duplicate threads on startup.
- **Pure-Rust Core (`rust-core/`)** — 8 crates compiled for `arm64-v8a`, `armeabi-v7a`, and `x86_64` with **16 KB page-size alignment** for Android 15+, **zero OpenSSL / `aws-lc-sys`**, and **UniFFI 0.28** bindings.
- **Honest 3-Mode GSMA RCS UP 2.7/3.0** — Runtime `SipDelegateManager` (API 31+) eligibility probe, optional Direct IMS/SIP/MSRP over TLS, and pure-Rust **RFC 9420 MLS E2EE** (`mls-rs`) with seamless SMS/MMS fallback.
- **Smart Offline Passbook & OTP Auto-Delete** — Bank debit/credit summaries, bills due, package tracking, flight PNRs, and 1-tap notification OTP copy with configurable TTL cleanup.
- **Biometric Encrypted Vault** — Lock private threads behind **Argon2id + ChaCha20-Poly1305** (`ZeroizeOnDrop`, AAD-bound to `message_id`) and Android `BiometricPrompt`.
- **Power-User Spam Shield** — Exact Sender, Prefix, Keyword, Wildcard, and ReDoS-bounded Regex rules, preset phishing/promo/political packs, and whitelist overrides.
- **1-Tap Dual-SIM, True Timestamps, Compact Keyboard Mode & Undo-Send** — Switch SIMs right beside Send, keep messages snug above the keyboard while typing (auto-hides floating buttons, collapses secondary top & composer rows behind a `+` toggle), inspect both origin SMSC sent time and device arrival time, schedule recurring texts, and cancel accidental sends.
- **Local Wi-Fi LAN Desktop Sync** — Embedded `axum` HTTP/WebSocket companion paired by 256-bit QR token with **zero external CDNs**.
- **True Ownership** — Encrypted `.velabak` archives, **zero-OAuth Google Drive / OneDrive / Dropbox folder backups**, SMS Backup & Restore XML, JSON, CSV, printable HTML, and optional WebDAV sync. Unlimited pins, custom folders, 30-day Trash Bin, and true AMOLED `#000000` theme.
- **Zero-Telemetry Feedback & Help** — Built-in searchable Help Guide and a privacy-first Feature Request & Feedback form (in Settings & Help) that opens pre-filled GitHub Issues or your email app with zero tracking.

---

## How Vela Compares

| Feature | **Vela Messages** | Google Messages | SMS Organizer | Fossify Messages |
|---|:---:|:---:|:---:|:---:|
| 100% Free &amp; Open Source | **MIT** | Proprietary | Proprietary | GPL-3.0 |
| Free for Commercial Use | **Yes** | No | No | Copyleft |
| Zero Ads / Zero Telemetry | **Yes** | No | No | Yes |
| Pure-Rust Core + FTS5 Search | **Yes** | No | No | No |
| Fidget-Spinner Rotary Wheel + Haptics | **Yes** | No | No | No |
| Offline Vector Map / PDF / File Previews | **Yes** | Partial | No | No |
| Passbook (Banks/Bills/Packages/Flights) | **Yes (offline)** | No | Yes | No |
| Regex Spam Engine + Whitelist | **Yes** | Cloud | Basic | Basic |
| Argon2id Biometric Vault | **Yes** | No | No | No |
| Zero-CDN Local Wi-Fi Desktop Sync | **Yes** | Cloud Web | No | No |
| GSMA RCS + Open MLS E2EE Architecture | **Yes** | Google Cloud | No | No |
| Open Exports (`.velabak`/XML/JSON/CSV/HTML) | **Yes** | No | Limited | XML |

---

## Architecture

```mermaid
flowchart LR
    UI["Kotlin + Jetpack Compose M3\n(Rotary Wheel · Offline Previews · 11 Screens)"]
    FFI["UniFFI 0.28 + JNA 5.17\n(16 KB Page-Aligned)"]
    subgraph RUST["rust-core (8 Pure-Rust Crates — Zero OpenSSL)"]
        DOM["msg-domain"]
        STO["msg-storage\nSQLite WAL + FTS5\nArgon2id Vault"]
        INT["msg-intelligence\nIndexer · OTP · Passbook"]
        SPM["msg-spam\nReDoS-Bounded Regex"]
        RCS["msg-rcs\nUP 2.7/3.0 · MLS E2EE"]
        BKP["msg-backup\n.velabak · XML · JSON · WebDAV"]
        LAN["msg-lan-sync\naxum Zero-CDN Web UI"]
    end
    UI <--> FFI <--> RUST
```

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) and [docs/RCS_AND_ADB_GUIDE.md](docs/RCS_AND_ADB_GUIDE.md) for deep technical details.

---

## Install

- **GitHub Releases (Direct APK):** Download `vela-messages-v1.2.5-universal.apk` from [Releases](https://github.com/499apps/vela-messages/releases/latest) (verify with `SHA256SUMS.txt`).
- **Obtainium:** Import [`release-dist/obtainium-config.json`](release-dist/obtainium-config.json) for automatic GitHub update tracking.
- **Google Play / F-Droid / Samsung / Amazon / Huawei:** See [docs/RELEASE_CHANNELS.md](docs/RELEASE_CHANNELS.md) and [docs/PLAY_STORE_SUBMISSION.md](docs/PLAY_STORE_SUBMISSION.md).

---

## Build from Source

### Prerequisites
- Rust stable + `cargo-ndk` + targets: `aarch64-linux-android`, `armv7-linux-androideabi`, `x86_64-linux-android`
- JDK 17 + Android SDK 36 + NDK `27.2.12479018`

```bash
# 1. Test & compile pure-Rust native libraries for all 3 Android ABIs
cd rust-core
cargo test --workspace
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -o ../android-app/app/src/main/jniLibs build -p msg-ffi --release

# 2. Run Android JVM unit tests & assemble APK / Play AAB
cd ../android-app
./gradlew testDebugUnitTest assembleDebug bundleRelease
```

---

## License

Vela Messages is licensed under the **MIT License** — completely free to use, modify, redistribute, fork, and ship in personal or commercial products with no royalties or copyleft restrictions. See [LICENSE](LICENSE).

---

<div align="center">
Built by <b>499apps</b> · Contact: <a href="mailto:support@499apps.com">support@499apps.com</a> · <a href="SECURITY.md">Security</a> · <a href="CONTRIBUTING.md">Contributing</a>
</div>
