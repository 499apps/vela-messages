# GSMA RCS Support & ADB Testing Guide

## 1. GSMA RCS Universal Profile 2.7 / 3.0 Architecture

Vela Messages implements a real, standards-compliant **GSMA RCS Universal Profile 2.7 / 3.0** engine in `rust-core/crates/msg-rcs`:

- **Provisioning:** GSMA Auto-Configuration Server (ACS) HTTP/HTTPS query builder & `<wap-provisioningdoc>` XML parser.
- **Signaling & Session:** SIP (`REGISTER` with HTTP Digest MD5/SHA-256, `INVITE` + SDP MSRP offer/answer, `ACK`, `BYE`, `MESSAGE`, `OPTIONS`, `PUBLISH`, `NOTIFY`) + standard GSMA CPM/IM/FT/Chatbot/E2EE capability tags.
- **Messaging & Receipts:** RFC 4975 chunked MSRP, RFC 3862 CPIM envelopes with UP 2.7 reply/reaction/edit/delete references, RFC 5438 IMDN (`delivered`, `displayed`, `failed`), RFC 3994 `isComposing` typing indicators, and GSMA HTTP File Transfer XML.
- **End-to-End Encryption (UP 3.0):** Real **RFC 9420 Messaging Layer Security (MLS)** using `mls-rs` v0.58.2 + `mls-rs-crypto-rustcrypto` (X25519 + ChaCha20Poly1305 + SHA-256 + Ed25519), providing group key ratcheting, forward secrecy, and post-compromise security on member removal.

### Three Pluggable Transports & the Honest Android Boundary

On stock, unrooted Android devices, Google restricts `android.permission.PERFORM_IMS_SINGLE_REGISTRATION` (needed for `SipDelegateManager` to share the carrier's IMS registration / Google Jibe) to privileged system apps (`/product/priv-app`) or carrier-signed builds. Vela Messages **never attempts to bypass Android security permissions**. Instead, it supports three clean modes:

1. **Mode A — Android 12+ `SipDelegateManager` Bridge (`AndroidSipDelegateBridge.kt` → `SipDelegateBridgeTransport`)**
   - Automatically checks API 31+ and `PERFORM_IMS_SINGLE_REGISTRATION` at runtime.
   - Activates on privileged/OEM/carrier builds or custom ROMs granting the role permission; honestly reports unavailability reason on stock Android.
2. **Mode B — Direct Standards-Compliant IMS/SIP/MSRP (`DirectImsTransport`)**
   - Connects directly over TCP/TLS (`tokio-rustls`) to any standards-compliant IMS/RCS server (carrier IMS endpoints where credentials are available, Kamailio/OpenIMSCore/Open5GS, or our loopback mock IMS test harness in `crates/msg-rcs/tests/ims_e2e.rs`).
3. **Mode C — Seamless SMS/MMS Fallback + Optional Open MLS Peer Relay (`MlsPeerRelayTransport`)**
   - Non-RCS contacts fall back automatically to SMS/MMS (with Dual-SIM switching, real SMSC timestamps, and iOS Tapback badge parsing).
   - Vela-to-Vela contacts can optionally use the exact same UP 3.0 CPIM + MLS framing over WebSocket/HTTPS for E2EE rich messaging on stock Android.

---

## 2. Installing & Testing on Your Physical Android Phone (ADB)

No emulator required! On your Android phone:
1. Open **Settings → About phone** and tap **Build number** 7 times to enable Developer Options.
2. Open **Settings → System → Developer options** and enable **USB debugging**.
3. Plug the phone into this Windows PC via USB and tap **Allow** on the USB debugging prompt.

### Deploy from PowerShell

```powershell
# 1. Confirm phone is visible and "device" (not "unauthorized")
E:\Android\Sdk\platform-tools\adb.exe devices

# 2. Install (or update) the debug APK
E:\Android\Sdk\platform-tools\adb.exe install -r E:\software_work\improved_messages_app\android-app\app\build\outputs\apk\debug\app-debug.apk

# 3. Launch Vela Messages
E:\Android\Sdk\platform-tools\adb.exe shell am start -n org.velamessages.app/.MainActivity

# 4. Watch live logs (optional)
E:\Android\Sdk\platform-tools\adb.exe logcat -s VelaMessages:V AndroidRuntime:E
```

### Physical Device Test Checklist
- **Default SMS Role:** Tap the banner on the Inbox screen to set Vela Messages as the Default SMS app (`RoleManager.ROLE_SMS`). Verify incoming SMS arrive and appear immediately.
- **OTP Notification:** Send yourself a test text like `"Your AcmeBank verification code is 482910. Do not share."` — verify dedicated OTP notification, **1-tap Copy Code**, and automatic category sorting into `OTPs`.
- **Dual-SIM UX:** On a dual-SIM phone, verify SIM color/label badges and the **1-tap SIM toggle pill** next to Send.
- **True Sent Timestamps:** Toggle Airplane Mode for 2 minutes, receive a text, turn Airplane Mode off, open Message Info — verify **Sent** shows original SMSC time while **Received** shows arrival time.
- **Partial Text Selection:** Long-press/select a substring inside a chat bubble (`SelectionContainer`) to copy just a code or address.
- **Undo-Send & Scheduled:** Set Undo-Send delay to 5s in Settings, send a message, verify countdown chip + Cancel works.
- **Spam Quarantine & RegEx:** Add a RegEx rule in Spam → Rules, confirm matching texts land in reviewable Quarantine and "Not Spam & Whitelist" restores them.
- **Passbook & Trash Bin:** Verify bank/bill/tracking/travel cards populate Passbook; swipe-delete a thread and restore it from the 30-day Trash Bin.
- **Vault:** Set a Vault passphrase, lock a conversation, unlock with Biometric/PIN, verify locked thread bodies are hidden from global search.
- **Free LAN PC Companion:** Toggle LAN Sync ON, scan the QR code or open the displayed `http://<phone-ip>:<port>` URL in your PC browser on the same Wi-Fi, verify real-time sync, then test **Revoke All**.
- **RCS Status:** Open **RCS Settings** and verify live `SipDelegateManager` eligibility reporting, Direct IMS config, and Open MLS Peer toggle.
- **Backup & Export:** Export `.velabak` encrypted backup + SMS Backup & Restore XML, JSON, CSV, and printable HTML.

---

## 3. Rebuilding After Code Changes (Windows)

```powershell
$env:JAVA_HOME = 'E:\Android\jdk-17'
$env:ANDROID_HOME = 'E:\Android\Sdk'
$env:ANDROID_NDK_HOME = 'E:\Android\Sdk\ndk\27.2.12479018'
$env:GRADLE_OPTS = '-Djava.net.preferIPv4Stack=true'
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"

# 1. Test Rust core
cd E:\software_work\improved_messages_app\rust-core
cargo test --workspace

# 2. Regenerate UniFFI Kotlin bindings (if msg-ffi API changed)
cargo build -p msg-ffi
cargo run -p msg-ffi --bin uniffi-bindgen -- generate --library target\debug\vela_core.dll --language kotlin --out-dir ..\android-app\app\src\main\java

# 3. Cross-compile native Android libraries
cargo ndk -t arm64-v8a -t armeabi-v7a -o ..\android-app\app\src\main\jniLibs build -p msg-ffi --release

# 4. Build Android APK
cd ..\android-app
.\gradlew.bat testDebugUnitTest assembleDebug
```
