# Privacy Policy — Vela Messages

**Effective Date:** December 25, 2026  
**Application:** Vela Messages (`org.velamessages.app`)  
**Developer:** 499apps (`499.applications@gmail.com`)  
**Source Code:** https://github.com/499apps/vela-messages  
**License:** MIT License

## Our Core Guarantee
Vela Messages is **100% free, ad-free, tracker-free, and offline-first**. We do **not** operate cloud servers that collect, read, store, analyze, or sell your messages, contacts, location, or usage data.

## Data Handled Locally on Your Device
To function as your Android default SMS/MMS handler, Vela Messages requests access strictly for on-device functionality:
- **SMS / MMS Messages (`READ_SMS`, `SEND_SMS`, `RECEIVE_SMS`, `RECEIVE_MMS`, `RECEIVE_WAP_PUSH`):** Stored locally in an on-device SQLite database (`vela_messages.db`) to display threads, run offline full-text & entity search, extract OTPs/Passbook cards, and apply spam rules.
- **Contacts (`READ_CONTACTS`):** Used strictly on-device to resolve sender names and photos. Never uploaded.
- **Phone State / SIM Info (`READ_PHONE_STATE`, `READ_PHONE_NUMBERS`):** Used strictly on-device to power dual-SIM switching and accurate SIM badges.
- **Notifications & Biometrics (`POST_NOTIFICATIONS`, `USE_BIOMETRIC`):** Used for local alerts, 1-tap OTP Copy, and unlocking your encrypted Vault (`Argon2id` + `ChaCha20-Poly1305`).
- **Vibration (`VIBRATE`):** Powers tactile feedback for the rotary selector wheel.
- **Local Files & Media:** Photos, PDFs, and attachments are previewed directly on-device via Android `ContentResolver` and `PdfRenderer`. Nothing leaves your phone unless you explicitly send a message or export a backup.

## Optional User-Initiated Network Features
By default, Vela Messages makes **zero** network requests. Network access (`INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`) is only used if you explicitly enable:
1. **LAN Wi-Fi Sync:** Runs a temporary local HTTP/WebSocket companion server on your own Wi-Fi network paired with a 256-bit QR token.
2. **Direct IMS / RCS Server:** Connects directly to an IMS/RCS endpoint you configure yourself over TLS.
3. **WebDAV Backup:** Uploads encrypted `.velabak` archives only to a WebDAV server URL and credentials you supply.

## Data Collection, Sharing & Retention
- **Data collected by 499apps:** None.
- **Data sold or shared with third parties:** None.
- **Ads or analytics SDKs:** None (zero Firebase, zero Crashlytics, zero ad networks).
- **Android Cloud Backup:** Local message database and vault preferences are explicitly excluded from cloud backups (`backup_rules.xml` & `data_extraction_rules.xml`).
- **Deletion:** Uninstalling Vela Messages immediately deletes its local database and settings. You can also delete threads via the 30-day Trash Bin or export/purge data anytime inside the app.

## Contact
Questions or privacy requests: **499.applications@gmail.com**
