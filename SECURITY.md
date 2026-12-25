# Security Policy

## Reporting a Vulnerability
If you discover a security or privacy vulnerability in Vela Messages, please email **499.applications@gmail.com** with reproduction details instead of opening a public issue. We will respond promptly and coordinate a fix before public disclosure.

## Security Architecture
- Local storage uses SQLite WAL + FTS5 excluded from Android cloud backups.
- Vault threads are encrypted with **Argon2id** + **ChaCha20-Poly1305** (AAD-bound to message IDs, `ZeroizeOnDrop`).
- Pure-Rust TLS via `rustls` and RFC 9420 MLS E2EE via `mls-rs`.
- Android cleartext HTTP traffic is disabled globally via `network_security_config.xml`.
- Spam regex evaluation is bounded to prevent ReDoS attacks.
