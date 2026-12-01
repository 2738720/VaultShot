<div align="center">

# VaultShot

**An Android gallery, screenshot organizer, and photo/video editor built to keep your library fast, searchable, and private.**

No accounts, no cloud gallery sync, and no subscriptions. Core indexing, OCR search, photo retouching, translation, and video editing all run locally on your phone, with optional Bring Your Own Key (BYOK) cloud AI when you want smarter search and visual Q&A.

[![Release](https://img.shields.io/github/v/release/2738720/VaultShot?style=flat-square&color=2DD4BF&label=release)](https://github.com/2738720/VaultShot/releases/latest)
[![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](https://github.com/2738720/VaultShot/releases)
[![Kotlin](https://img.shields.io/badge/Kotlin-Compose%20M3-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](#tech-stack)

[Screenshots](#screenshots) | [Why v2 Changed AI](#why-v2-switched-from-local-llms-to-byok-ai) | [Features](#features) | [Download](#download-and-updates) | [Build from Source](#building-from-source)

</div>

---

## Screenshots

<div align="center">
  <table>
    <tr>
      <td align="center" width="25%">
        <img src="docs/screenshots/vault-grid.jpg" alt="VaultShot main grid" width="210" />
        <br />
        <sub><b>Vault Grid & Collections</b></sub>
      </td>
      <td align="center" width="25%">
        <img src="docs/screenshots/detail-actions.jpg" alt="Detail view with smart actions and notes" width="210" />
        <br />
        <sub><b>Smart Actions & Notes</b></sub>
      </td>
      <td align="center" width="25%">
        <img src="docs/screenshots/photo-studio.jpg" alt="Pro Photo Studio editor" width="210" />
        <br />
        <sub><b>Pro Photo Studio</b></sub>
      </td>
      <td align="center" width="25%">
        <img src="docs/screenshots/video-studio.jpg" alt="Pro Video Studio timeline editor" width="210" />
        <br />
        <sub><b>Pro Video Studio</b></sub>
      </td>
    </tr>
  </table>
</div>

---

## Why v2 Switched from Local LLMs to BYOK AI

In VaultShot v1, Ask AI and summaries ran through downloadable on-device LLMs (LiteRT-LM models between 330 MB and 2.5 GB). After real daily use across normal phones, especially 4 GB to 6 GB RAM devices, the trade-offs were hard to ignore:

- **Too slow and hot on everyday phones:** Generating a single summary or answering one question could take 15 to 45 seconds on CPU while heating up the phone and draining battery.
- **Huge storage and RAM overhead:** Models ate up hundreds of megabytes to gigabytes of space and still struggled with messy screenshots, small text, or visual details.
- **Weak vision accuracy:** Tiny mobile LLMs mostly guessed from raw OCR text instead of actually understanding what was in a photo.

Starting with **v2.0.0**, local LLMs have been removed in favor of a **Bring Your Own Key (BYOK)** setup:

- **Free Google Gemini works out of the box:** Google AI Studio gives out a free API key with no credit card required. VaultShot walks you through getting and pasting it in 3 steps inside **Settings > AI Assistant** (or right when you tap Ask AI).
- **Use whatever provider you prefer:** Plug in OpenAI, Claude, OpenRouter, or any custom OpenAI-compatible endpoint.
- **No middleman servers:** Your key stays stored locally on your phone, and requests go directly from your device to the provider you chose.
- **100% Offline Only mode is still a first-class option:** If you never want to connect an API key, pick **100% Offline Only** in Settings. OCR search, notes, collections, translation, Lockbox, Pro Photo Studio (including LaMa-Dilated retouching), and Pro Video Studio all continue working completely offline.

> **Still want local LLMs?**
> You can download the last **v1.x** APK from [GitHub Releases](https://github.com/2738720/VaultShot/releases). Please keep in mind that v1 will not be maintained or updated anymore, since VaultShot is moving in a different direction from v2 onward.

---

## Features

### Gallery, Search & Organization
- **Folder control:** Index your whole gallery or limit VaultShot to specific folders in **Settings > Monitored Folders** (includes a one-tap **Screenshots Only** preset).
- **Fast offline OCR and full-text search:** On-device ML Kit reads text and labels from photos, screenshots, and video keyframes into a local Room FTS4 index so searches return right away.
- **Personal Notes:** Add short notes to any photo or video (like "Parking level 3B" or "Gate B") inside the Info sheet. Notes save automatically and show up in search.
- **1-Tap Smart Actions:** Pulls links, phone numbers, email addresses, street addresses, tracking numbers, and codes out of screenshots so you can open, call, map, or copy them in one tap.
- **Custom Collections with Auto-Sort:** Create collections (`Receipts`, `Study Notes`, `Recipes`) with comma-separated keywords that automatically sort matching captures as they arrive.
- **Multi-Select Export:** Bundle selected items into a multi-page PDF or a Markdown digest containing OCR text and your notes.
- **Extra daily tools:** Masonry, Comfortable, and Compact grid layouts, interactive recipe/to-do checklists, side-by-side Compare Mode, full-brightness Show Pass view for QR/barcodes, Duplicate Cleaner (64-bit dHash), Expiring Cleanup Queue, and 3 home screen widgets (`Search`, `Expiring Next`, `Latest Media`).
- **System integration & inline video playback:** Videos play inside the detail pager via Media3 ExoPlayer with clean memory release. VaultShot also works as a default gallery viewer, Android media picker, and share target.

### Optional Cloud AI (BYOK)
- **Guided 3-step setup:** Pick **Free Google Gemini** (defaults to `gemini-3.5-flash-lite` for indexing and `gemini-3.8-flash` for Ask AI), **Other Provider** (OpenAI, Claude, OpenRouter, or Custom), or **100% Offline Only**. Includes a 1-tap Paste button and a live Test & Connect check. Technical model IDs and custom URLs stay tucked away under Advanced Settings.
- **Opt-in Smart AI Indexing:** Let VaultShot index your gallery in 5-photo batches using small resized thumbnails so it stays fast and easy on free-tier limits. Shows live progress (`AI Indexed: X / Y`), supports Pause/Resume, tracks already-indexed photos in Room so nothing gets re-indexed, and handles HTTP 429 rate limits automatically with retry backoff.
- **Instant Ask AI & 1-Tap Summaries:** Ask visual questions about any photo or video frame, generate a clean summary on demand, or get AI pros/cons and verdicts in Compare Mode.

### Pro Photo Studio (100% Offline)
Tap **Edit** on any image to open the built-in photo editor:
- **Adjustments & Auto-Enhance:** 10 live sliders (Exposure, Contrast, Highlights, Shadows, Saturation, Vibrance, Warmth, Tint, Sharpness, Vignette) plus a one-tap histogram/color-balance Auto-Enhance.
- **Crop & Geometry:** Freeform crop and aspect presets (`1:1`, `4:3`, `16:9`, `Original`), `-45` to `+45` degree straighten slider, 90 degree rotate, and flip.
- **Filters & Markup:** 8 presets (`Original`, `Vivid`, `Warm`, `Cool`, `B&W`, `High Contrast`, `Cinematic`, `Document Scan`), vector drawing tools (Pen, Highlighter, Arrow, Rectangle, Circle), draggable/pinchable text layers, and selective Blur / Pixelate brushes.
- **Pinch-to-Zoom in every tool:** Two-finger zoom (up to 6x) and pan work across all tools, including Draw, Blur/Pixelate, AI Retouch, and Magic Eraser, with a quick Reset Zoom chip.
- **Background Cutout:** On-device ML Kit Subject Segmentation to export transparent PNGs, swap solid backgrounds, or add background blur.
- **AI Retouch & Magic Eraser:** Uses the optional offline **LaMa-Dilated** model (~174 MB, GPU accelerated with 4-thread CPU XNNPACK fallback) on native-resolution 512x512 patches, or switch to **Quick Non-AI Mode** if you prefer not to download it.
- **Undo/Redo & safe saving:** Full edit history, press-and-hold Compare, and save as a new copy (default) or overwrite the original.

### Pro Video Studio (100% Offline)
Tap **Edit** on any video to edit locally with Media3 Transformer:
- **Multi-clip timeline:** Live ExoPlayer preview with draggable Start/End trim handles, split at playhead, delete segments, reorder clips, or append more videos/photos from your device.
- **Audio mixing:** Mute original audio or mix in a local music track with separate volume sliders.
- **Framing, overlays, speed & filters:** Aspect ratio presets (`Original`, `9:16`, `16:9`, `1:1`, `4:5`), 90 degree rotation, draggable text overlays, playback speed (`0.5x`, `1x`, `1.5x`, `2x`), color filters, and hardware-accelerated 720p or 1080p MP4 export.

### Privacy & Offline Vision Tools
- **Biometric Lockbox:** Move sensitive captures (passwords, 2FA codes, IDs, banking screenshots) into private app storage protected by Fingerprint, Face, or PIN, with an option to remove the public gallery copy.
- **Share Safe Auto-Redaction:** Detects emails, phone numbers, card numbers, prices, addresses, and OTP/Wi-Fi codes so you can mask them before sharing without touching the original file.
- **Offline Image Translation:** Translates text directly on top of the image across 59 offline ML Kit languages (~30 MB per pack), downloaded on demand in **Settings > Translation Languages**.
- **Smart Crop:** Auto-detect receipts/objects or draw a quick lasso around anything you want to crop out.

---

## Download and Updates

Grab the latest APK from [GitHub Releases](https://github.com/2738720/VaultShot/releases/latest) (requires **Android 7.0 / API 24** or higher):

| APK | Target devices |
| :--- | :--- |
| **`VaultShot-*-arm64.apk`** | Modern 64-bit Android phones *(pick this one for most devices)* |
| **`VaultShot-*-arm32.apk`** | Older 32-bit Android phones |

**Optional In-App Updates:** Under **Settings > About & Updates**, VaultShot can check GitHub Releases for newer versions, show the changelog, and download the matching `arm64` or `arm32` APK. Turn off **Automatically check for updates** if you do not want any background checks to GitHub.

---

## Optional Offline Downloads

To keep the base APK small, VaultShot does not bundle heavy ML weights inside the installer:

- **LaMa-Dilated (~174 MB):** Optional download in **Settings > Offline Photo Studio AI** (or prompted the first time you tap AI Retouch / Magic Eraser). Runs 100% offline on-device.
- **Offline Translation Packs (~30 MB each):** Manage any of the 59 ML Kit languages in **Settings > Translation Languages** with storage usage tracking and delete controls.

---

## Tech Stack

- **UI & Architecture:** Kotlin, Jetpack Compose, Material 3, Navigation Compose, Coroutines & Flow, Coil
- **Local Storage & Background Work:** Room (with FTS4 full-text search), DataStore Preferences, WorkManager, AndroidX Biometric
- **Media & Export:** Media3 (`ExoPlayer`, `Transformer`, `Effect`), Android `PdfDocument`
- **On-Device ML:** ML Kit (Text Recognition, Image Labeling, Object Detection, Barcode Scanning, Subject Segmentation, Language ID, Translate), LiteRT + GPU Delegate (LaMa-Dilated inpainting)
- **Networking:** OkHttp (only used when you connect a BYOK AI provider, download the LaMa model, or check GitHub Releases)

---

## Building from Source

<details>
<summary><b>Build instructions (JDK 17, Android SDK 36)</b></summary>

```bash
git clone https://github.com/2738720/VaultShot.git
cd VaultShot

# Decode the included deterministic keystore (or supply your own via env vars)
base64 -d debug.keystore.base64 > my-upload-key.jks
keytool -changealias \
  -keystore my-upload-key.jks \
  -storepass android \
  -alias androiddebugkey \
  -destalias upload \
  -keypass android

# Build R8-minified arm64-v8a and armeabi-v7a release APKs
KEYSTORE_PATH="$PWD/my-upload-key.jks" \
STORE_PASSWORD=android \
KEY_PASSWORD=android \
./gradlew assembleRelease
```

Output APKs:
```text
app/build/outputs/apk/release/app-arm64-v8a-release.apk
app/build/outputs/apk/release/app-armeabi-v7a-release.apk
```

</details>
