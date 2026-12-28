# Google Play Console Submission Kit — Vela Messages v1.0.0

**Developer Account:** the 499apps Play Console account  
**Package Name (Application ID):** `org.velamessages.app`  
**Version:** `1.0.0` (`versionCode = 1`)  
**Release Artifact:** `release-dist/vela-messages-v1.0.0-play.aab`  
**Upload Certificate SHA-256:** `34:0A:42:01:8F:A7:74:25:A1:12:19:02:95:C0:19:63:3C:22:6B:88:23:75:50:86:CC:49:6B:2F:40:67:42:EF` (export `upload_certificate.pem` locally from `vela-upload-key.jks` if needed)  
**Deobfuscation & Symbols:** `release-dist/mapping.txt` & `release-dist/native-debug-symbols.zip`  
**Privacy Policy URL:** `https://499apps.github.io/vela-messages/privacy.html`

> **CRITICAL:** Back up `android-app/release-keystore/vela-upload-key.jks` AND `android-app/keystore.properties` to an encrypted password manager / offline vault immediately. Never commit them to Git.

---

## 1. Play App Signing
1. Create app **Vela Messages** (`en-US`, App, Free).
2. Opt into **Google Play App Signing** (recommended) and upload `release-dist/vela-messages-v1.0.0-play.aab` directly — Play automatically captures your upload certificate from the signed AAB.
3. Upload `release-dist/mapping.txt` and `release-dist/native-debug-symbols.zip` under **App Bundle Explorer → Downloads / Deobfuscation files**.

## 2. Default SMS Handler Permissions Declaration (Mandatory!)
When Play Console flags `READ_SMS`, `SEND_SMS`, `RECEIVE_SMS`, `RECEIVE_MMS`, `RECEIVE_WAP_PUSH`:
- **Core Functionality:** Select **Default SMS handler**.
- **Explanation Copy (paste directly):**
  > Vela Messages is a standalone, offline-first Default SMS/MMS/RCS handler (`android.app.role.ROLE_SMS`). It implements `SMS_DELIVER`, `WAP_PUSH_DELIVER`, `RESPOND_VIA_MESSAGE`, and `SEND`/`SENDTO` handlers. All SMS/MMS/RCS indexing, spam filtering, OTP extraction, Passbook cards, and file previews run 100% locally on the device in SQLite with zero cloud servers, zero analytics, and zero ads.
- **Short Demo Video Checklist (unlisted YouTube, 45–60s):**
  1. Launch Vela Messages and tap **Enable** to set it as the default SMS app (`ROLE_SMS`).
  2. Receive/view a message and send a reply with the dual-SIM toggle.
  3. Spin the mechanical half-rotary wheel and open an indexed Image/File/Address preview.
  4. Show Settings → About & Privacy confirming zero telemetry.

## 3. Data Safety Form Answers
- **Does your app collect or share any of the required user data types?** → **No**
- **Is all data processed ephemerally / strictly on-device?** → **Yes** (never transmitted to developer servers)
- **Does your app contain ads?** → **No**
- **Is your app open source / zero trackers?** → **Yes** (MIT License)

## 4. Content Rating & Target Audience
- Category: **Communication**
- Content Rating (IARC): **Everyone** (utility messaging app; no violence/gambling/user-generated public feed)
- Target Audience: **13+** (avoid under-13 Families policy requirements)

## 5. Store Listing Assets (Pre-Generated!)
All assets are ready in `fastlane/metadata/android/en-US/`:
- **Title:** `title.txt` (`Vela Messages`)
- **Short Description:** `short_description.txt` (77 chars)
- **Full Description:** `full_description.txt`
- **App Icon (512×512 PNG):** `images/icon.png`
- **Feature Graphic (1024×500 PNG):** `images/featureGraphic.png`
- **Phone Screenshots (6 × 1080×1920 PNG):** `images/phoneScreenshots/01..06_*.png`
- **Release Notes:** `changelogs/1.txt`

## 6. Closed Testing Requirement (New Personal Play Accounts)
If the 499apps Play Console account is a personal developer account created after Nov 13, 2023, complete **12 testers opted in for 14 continuous days** on a Closed Testing track before applying for Production access.
