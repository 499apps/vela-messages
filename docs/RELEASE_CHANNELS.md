# All-Channel Release Guide — Vela Messages v1.0.0

| Channel | Artifact | Status / Next Action |
|---|---|---|
| **Google Play Console** (the 499apps Play Console account) | `release-dist/vela-messages-v1.0.0-play.aab` | Ready — follow [PLAY_STORE_SUBMISSION.md](PLAY_STORE_SUBMISSION.md) |
| **GitHub Releases** | `release-dist/vela-messages-v1.0.0-universal.apk` + `SHA256SUMS.txt` | Published automatically on `v1.0.0` |
| **Obtainium** | `release-dist/obtainium-config.json` | Import JSON into Obtainium for direct GitHub updates |
| **F-Droid / IzzyOnDroid** | `fdroid/org.velamessages.app.yml` | Submit MR to `fdroiddata` or IzzyOnDroid (`MIT`, reproducible, `dependenciesInfo` disabled) |
| **Samsung Galaxy Store** | `release-dist/vela-messages-v1.0.0-universal.apk` | Upload universal APK + `icon.png` + `featureGraphic.png` + 6 screenshots |
| **Amazon Appstore** | `release-dist/vela-messages-v1.0.0-universal.apk` | Upload universal APK (all ABIs included) |
| **Huawei AppGallery** | `release-dist/vela-messages-v1.0.0-universal.apk` / `.aab` | Upload with MIT & Privacy Policy URL |
| **GitHub Pages** | `docs/index.html` + `docs/privacy.html` | Live at `https://499apps.github.io/vela-messages/` |

## Verifying APK Authenticity
```bash
sha256sum -c SHA256SUMS.txt
apksigner verify --verbose --print-certs vela-messages-v1.0.0-universal.apk
```
Expected Upload Certificate SHA-256:
```
34:0A:42:01:8F:A7:74:25:A1:12:19:02:95:C0:19:63:3C:22:6B:88:23:75:50:86:CC:49:6B:2F:40:67:42:EF
```

## Keystore Backup Reminder
Keep encrypted offline backups of:
1. `android-app/release-keystore/vela-upload-key.jks`
2. `android-app/keystore.properties`

Losing the upload key requires requesting an upload-key reset from Google Play Support and prevents in-place APK upgrades on sideload/third-party channels.
