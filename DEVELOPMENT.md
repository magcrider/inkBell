# **inkBell** — Development Guide

This document is intended for developers building, signing, or contributing to **inkBell**.

---

## Building from source

```bash
git clone https://github.com/magcrider/inkBell.git
cd inkBell
./gradlew assembleDebug
```

The debug APK will be at `app/build/outputs/apk/debug/app-debug.apk`.

### Installing on a device via ADB

```bash
adb install app/build/outputs/apk/debug/app-debug.apk
```

For devices with restricted ADB (e.g. Viwoods AiPaper):

```
push "...\app-debug.apk" /sdcard/Download/inkBell.apk
shell cp /sdcard/Download/inkBell.apk /data/local/tmp/inkBell.apk
shell pm install -r /data/local/tmp/inkBell.apk
```

---

## Production builds

To build a signed release APK, create a keystore first (one-time setup):

```bash
keytool -genkey -v -keystore inkbell.keystore -alias inkbell -keyalg RSA -keysize 2048 -validity 10000
```

Then set environment variables and build:

```bash
export KEYSTORE_PATH=/path/to/inkbell.keystore
export KEYSTORE_PASSWORD=yourpassword
export KEY_ALIAS=inkbell
export KEY_PASSWORD=yourpassword
./gradlew assembleRelease
```

The signed APK will be at `app/build/outputs/apk/release/app-release.apk`.

> ⚠️ Never commit your keystore or passwords to version control. The `.gitignore` already excludes `*.keystore` and `*.jks`.

---

## Debug vs release

The app has test notification buttons (visible in debug builds only) that post fake notifications to test the panel without needing real apps. These are automatically hidden in release builds via `BuildConfig.DEBUG`.

| Feature | Debug | Release |
|---|---|---|
| Test notification buttons | ✅ Visible | ❌ Hidden |
| `BuildConfig.DEBUG` | `true` | `false` |

---

## Architecture

| File | Role |
|---|---|
| `NotificationService.kt` | `NotificationListenerService` — reads all active notifications, applies filters |
| `NotificationRepository.kt` | Singleton in-memory store for the current notification list |
| `OverlayService.kt` | Foreground service — manages the floating icon and panel via `WindowManager` |
| `MainActivity.kt` | Permission setup + settings screen |
| `BootReceiver.kt` | Starts `OverlayService` automatically on device reboot |

---

## Notification filters

Applied in `NotificationService.buildItem()` — notifications are silently dropped if:

1. `channelId == "inkbell"` (own foreground service notification)
2. `FLAG_GROUP_SUMMARY` is set (avoids duplicates from grouped apps like Gmail, WhatsApp)
3. *(Commented out)* `sbn.isOngoing` — ready to wire into a Settings toggle

---

## Roadmap

- [ ] Hide ongoing notifications toggle in Settings
- [ ] Per-app filter — blocklist stored in SharedPreferences, filtered in `NotificationService.refresh()`
- [ ] LED indicator support — investigate Viwoods/MediaTek vendor API in `/sys/class/leds/`
- [ ] Notification count badge on floating icon

---

## Key constants

| Constant | Value |
|---|---|
| SharedPreferences name | `inkbell_prefs` |
| Service notification channel | `inkbell` |
| Test notification channel | `inkbell_test` |
| Font scale pref key | `font_scale_index` (Int 0–6, default 2) |
| Show icon pref key | `show_icon` (Boolean, default true) |
