<div align="center">

# VaultShot

**An offline-first Android gallery, screenshot organizer, and photo/video editor.**

No accounts, no cloud uploads, no subscriptions. Everything runs locally on your phone—including OCR search, translation, photo retouching, and video editing.

[![Release](https://img.shields.io/github/v/release/2738720/VaultShot?style=flat-square&color=2DD4BF&label=release)](https://github.com/2738720/VaultShot/releases/latest)
[![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](https://github.com/2738720/VaultShot/releases)
[![Kotlin](https://img.shields.io/badge/Kotlin-Compose%20M3-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](#tech-stack)
[![Offline](https://img.shields.io/badge/100%25-On--Device-0F172A?style=flat-square)](#offline-models--languages)

[Screenshots](#screenshots) • [Features](#features) • [Download](#download--updates) • [Offline Models](#offline-models--languages) • [Build from Source](#building-from-source)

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
        <img src="docs/screenshots/detail-actions.jpg" alt="Detail view with smart actions and personal notes" width="210" />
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

## Features

### Gallery, Search & Organization
- **Full-device indexing & folder control:** Index your whole gallery or pick exact folders in **Settings → Monitored Folders** (with a one-tap **Screenshots Only** preset).
- **Instant offline OCR & FTS4 search:** ML Kit extracts text and labels from photos, screenshots, and video keyframes locally so you can find any receipt, note, or chat in milliseconds.
- **Personal Notes:** Jot down quick context on any item (like `"Parking level 3B"` or `"Gate B"`) inside the swipe-down Info sheet—notes auto-save locally and are indexed for search.
- **1-Tap Smart Action Chips:** Automatically spots URLs, phone numbers, emails, addresses, and codes in OCR text so you can open, call, copy, or map them in one tap.
- **Custom Collections & Auto-Sort:** Create collections (`Receipts`, `Study Notes`, `Recipes`) with optional comma-separated keywords that automatically file matching captures as they come in.
- **Multi-Select Export (PDF & Markdown):** Select items from the grid to bundle them into a clean multi-page PDF or a Markdown digest with extracted OCR text and notes.
- **Everyday tools:** Flexible **Masonry / Comfortable / Compact** grids, interactive recipe/list **Checklists**, side-by-side **Compare Mode**, full-brightness **Show Pass** QR/barcode mode, **Duplicate Cleaner** (64-bit dHash), **Expiring Cleanup Queue**, and 3 Android home screen widgets (`Search`, `Expiring Next`, `Latest Media`).
- **Built-in Video Player & Android Integration:** Videos play directly inside the detail pager via Media3 ExoPlayer (with seek, mute, and clean memory release). VaultShot also registers as a default gallery viewer, system media picker, and share target.

### Pro Photo Studio
Tap **Edit** on any photo or screenshot to open a full offline editor:
- **Tune & AI Auto-Enhance:** 10 live sliders (Exposure, Contrast, Highlights, Shadows, Saturation, Vibrance, Warmth, Tint, Sharpness, Vignette) plus a one-tap histogram/color-balance Auto-Enhance.
- **Crop & Geometry:** Freeform and preset ratios (`1:1`, `4:3`, `16:9`, `Original`), `-45°` to `+45°` straighten slider, 90° rotate, and horizontal/vertical flip.
- **Filters & Markup:** 8 presets (`Original`, `Vivid`, `Warm`, `Cool`, `B&W`, `High Contrast`, `Cinematic`, `Document Scan`) plus crisp vector drawing (Pen, Highlighter, Arrow, Rectangle, Circle), draggable/pinchable Text layers, and Selective Blur / Pixelate brushes.
- **Pinch-to-Zoom everywhere:** Zoom up to `6×` and pan with two fingers in every mode—including Draw, Blur/Pixelate, Retouch, and Magic Eraser—with a floating **Reset Zoom** chip.
- **Background Cutout:** One-tap ML Kit Subject Segmentation to export transparent PNGs, swap solid backgrounds, or add portrait background blur.
- **AI Retouch & Magic Eraser:** Runs the optional **LaMa-Dilated** model locally on GPU (with fast 4-thread CPU XNNPACK fallback) on native-resolution 512×512 patches, or switch to **Quick Non-AI Mode** if you'd rather not download the model.
- **Non-destructive history & flexible saving:** Undo/Redo stack, press-and-hold **Compare**, and save either as a new copy (default) or overwrite the original.

### Pro Video Studio
Tap **Edit** on any video to edit completely offline using Media3 Transformer:
- **Timeline & Multi-Clip:** Live ExoPlayer preview with draggable Start/End trim handles, split at playhead, delete unwanted segments, reorder clips, or append more clips from your device.
- **Audio Mixing:** Mute original audio or mix in a local music track with independent volume sliders.
- **Framing, Text, Speed & Filters:** Aspect ratio presets (`Original`, `9:16`, `16:9`, `1:1`, `4:5`), 90° rotation, draggable text overlays, playback speed (`0.5×`, `1×`, `1.5×`, `2×`), and color filters.

### Privacy & On-Device Vision
- **Biometric Lockbox:** Move sensitive screenshots (passwords, 2FA backup codes, IDs, banking info) into private app storage protected by Fingerprint, Face, or PIN, with an option to delete the public gallery copy.
- **Share Safe Auto-Redaction:** Automatically detects emails, phone numbers, card numbers, prices, addresses, and OTP/Wi-Fi codes and masks them before sharing—tap boxes to toggle or draw extra redactions without modifying the original.
- **1-Tap Smart Translate:** Translates text directly on top of the image while matching font size and background color across 59 offline ML Kit languages.
- **AI Smart Crop & Ask This Image:** Auto-detect receipts/products or draw a quick Circle-to-Crop lasso, and run local Q&A or summaries on any capture using LiteRT-LM.

---

## Download & Updates

Grab the latest APK from [**GitHub Releases**](https://github.com/2738720/VaultShot/releases/latest) (Android **7.0 / API 24** or higher):

| APK | Target devices |
| :--- | :--- |
| **`VaultShot-*-arm64.apk`** | Modern 64-bit Android phones *(recommended for almost everyone)* |
| **`VaultShot-*-arm32.apk`** | Older 32-bit Android devices |

**In-App Updates (Optional):** VaultShot includes an optional GitHub Releases checker under **Settings → About & Updates**. It shows release notes before downloading, picks the matching `arm64`/`arm32` build automatically, and uses deterministic APK signing so updates install right over your existing app. Turn off **Automatically check for updates** if you want zero network calls to GitHub.

---

## Offline Models & Languages

To keep the APK small, VaultShot does **not** bundle any LLMs, inpainting weights, or translation dictionaries. Everything works out of the box with fast local heuristics, and extra models can be downloaded on demand in Settings:

### Local AI Models (`Settings → Manage & Download Local AI Models`)
| Model | Purpose | Download Size | RAM Guidance |
| :--- | :--- | :---: | :--- |
| **LaMa-Dilated** | Photo Studio AI Retouch & Magic Eraser | ~174 MB | 4 GB+ RAM |
| **Qwen3 0.6B** | Ask This Image & summaries | ~328 MB | 4 GB+ RAM |
| **LFM2.5 450M** | Ultra-light local Q&A & vision | ~410 MB | 3–4 GB RAM |
| **LFM2.5 1.2B** | Fast CPU Q&A | ~736 MB | 4–6 GB RAM |
| **Qwen3 1.7B** | Balanced summaries & extraction | ~932 MB | 6 GB+ RAM |
| **Gemma 4 E2B** | Richer local document reasoning | ~1.5 GB | 6–8 GB RAM |
| **Qwen3 4B** | Highest accuracy (flagships) | ~2.5 GB | 10 GB+ RAM |

You can also sideload your own `.litertlm` file directly from storage.

### Offline Translation (`Settings → Translation Languages`)
Search and manage all **59 ML Kit language packs** (~30 MB each), check total storage used, delete packs anytime, and optionally restrict downloads to Wi-Fi only.

---

## Tech Stack

- **UI & Architecture:** Kotlin, Jetpack Compose, Material 3, Navigation Compose, Coroutines & Flow, Coil
- **Local Data & Background:** Room (with FTS4 full-text search), DataStore Preferences, WorkManager, AndroidX Biometric
- **Media & Editing:** Media3 (`ExoPlayer`, `Transformer`, `Effect`), Android `PdfDocument`
- **On-Device ML:** ML Kit (Text Recognition, Image Labeling, Object Detection, Barcode Scanning, Subject Segmentation, Language ID, Translate), LiteRT + GPU Delegate, LiteRT-LM
- **Networking (Optional):** OkHttp (only used when you download models or check GitHub Releases)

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
