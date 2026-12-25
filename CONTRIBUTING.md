# Contributing to Vela Messages

Thank you for helping build a free, fast, private Android messaging app!

## Repository Layout
- `rust-core/` — 8 pure-Rust crates (`msg-domain`, `msg-storage`, `msg-intelligence`, `msg-spam`, `msg-rcs`, `msg-backup`, `msg-lan-sync`, `msg-ffi`)
- `android-app/` — Kotlin + Jetpack Compose Material 3 Android app (`org.velamessages.app`)
- `fastlane/metadata/` — Store listings & screenshots
- `docs/` — Architecture, RCS/ADB guide, privacy policy, GitHub Pages site

## Engineering Standards
- Zero telemetry, zero ad SDKs, zero cloud dependencies by default.
- Pure-Rust TLS/crypto (`rustls`, `mls-rs-crypto-rustcrypto`, `argon2`, `chacha20poly1305`) — no OpenSSL or `aws-lc-sys`.
- Zero external CDNs in `msg-lan-sync` or `docs/privacy.html`.
- Run `cargo test --workspace` and `./gradlew testDebugUnitTest` before opening a PR.

## License
By contributing, you agree your contributions are licensed under the **MIT License**.
