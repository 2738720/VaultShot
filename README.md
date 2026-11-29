<div align="center">

# VaultShot

**100% offline, privacy-first AI screenshot organizer for Android**

[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white)](https://developer.android.com/jetpack/compose)
[![Material 3](https://img.shields.io/badge/Design-Material%203-2DD4BF?style=flat-square)](https://m3.material.io)
[![Min SDK](https://img.shields.io/badge/Min%20SDK-24%20(Android%207.0)-3DDC84?style=flat-square&logo=android&logoColor=white)](https://developer.android.com)
[![Offline-First](https://img.shields.io/badge/Privacy-Offline--First-0F766E?style=flat-square)](https://github.com)

</div>

---

VaultShot turns your phone's cluttered Screenshots folder into a fast, searchable memory vault. Everything—OCR text extraction, full-text indexing, deadline detection, local notifications, and optional Qwen3 on-device LLM summarization—runs locally on your phone with zero cloud accounts or remote servers.

## Screenshots

<table>
  <tr>
    <td align="center" width="33%">
      <img src="docs/screenshots/vault.png" alt="Vault Home & Search" width="100%" /><br />
      <sub><b>Vault & Natural Search</b></sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/screenshots/detail.png" alt="Screenshot Detail & Quick Actions" width="100%" /><br />
      <sub><b>Detail Viewer & Quick Actions</b></sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/screenshots/models.png" alt="Local AI Model Manager" width="100%" /><br />
      <sub><b>Local AI Model Manager</b></sub>
    </td>
  </tr>
</table>

## Features

- **Automatic On-Device OCR Indexing** — Scans your device's `Screenshots` folder via `MediaStore` and extracts text locally using Google ML Kit Text Recognition in background `WorkManager` jobs (with an optional charging-only constraint).
- **Natural-Language Search** — Search in plain English (e.g., *"parking spot"*, *"wifi"*, *"recipe with lemon"*, *"receipts"*) across extracted text, summaries, tags, and dates powered by Room FTS4 and synonym-aware relevance ranking.
- **Smart Categories & Quick Actions** — Automatically classifies screenshots into *Receipts & Returns*, *Passwords & Codes*, *Tickets & Events*, *Recipes*, and *Parking & Notes*, with one-tap copy/open actions for Wi-Fi passwords, tracking numbers, confirmation codes, URLs, and phone numbers.
- **Expiration Detection & Local Reminders** — Detects return windows, concert dates, delivery dates, and expiring coupons, lists them chronologically in the **Expiring** tab, and schedules local offline reminder notifications 24h or 48h beforehand.
- **Built-In Local AI Model Manager** — Browse open-access on-device Qwen3 `.litertlm` models (`0.6B`, `1.7B`, `4B`), auto-detect the best tier for your phone's RAM and free storage, download reliably in the background with live progress notifications, and switch or delete models anytime. Runs with a fast local heuristic NLP fallback out of the box when no model is downloaded.

## Tech Stack

- **Language & UI:** Kotlin, Jetpack Compose, Material 3 (Dark default + Dynamic Color), Coil
- **Local Storage:** Room Database + FTS4 Full-Text Search, Jetpack DataStore Preferences
- **Background Work:** AndroidX WorkManager (foreground model downloads, periodic indexing, local deadline reminders)
- **On-Device Intelligence:** Google ML Kit Text Recognition (`text-recognition`), Google AI Edge LiteRT-LM (`litertlm-android`), OkHttp (for user-initiated model downloads)

## Download & Install

1. Open the [**GitHub Releases**](../../releases) page and download the latest `app-debug.apk`.
2. Transfer or open the APK on your Android device (Android 7.0 / API 24 or higher).
3. Allow installation from your browser or file manager if prompted, then install **VaultShot**.

> **Privacy Note:** VaultShot never uploads your screenshots, OCR text, or search history anywhere. Network access is used solely when you explicitly choose to download an open-access `.litertlm` model file inside the Local AI Models manager.

## Build from Source

### Prerequisites
- JDK 17 (Temurin or equivalent)
- Android SDK (API 36)

### Steps
```bash
git clone https://github.com/<your-username>/VaultShot.git
cd VaultShot

# Decode the local debug keystore if not already present
base64 -d debug.keystore.base64 > debug.keystore

# Build the debug APK
./gradlew assembleDebug
```

The compiled APK will be generated at:
```text
app/build/outputs/apk/debug/app-debug.apk
```
