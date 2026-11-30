<div align="center">

# 📸 VaultShot

### Your 100% Offline, AI-Powered Gallery, Screenshot Vault & Media Studio for Android.

[![Latest Release](https://img.shields.io/github/v/release/2738720/VaultShot?style=for-the-badge&color=00C896&label=Download)](https://github.com/2738720/VaultShot/releases/latest)
[![Platform](https://img.shields.io/badge/Android-10%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)](#installation)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](#tech-stack)
[![Offline](https://img.shields.io/badge/100%25%20Offline-Zero%20Cloud-1E293B?style=for-the-badge&logo=shield&logoColor=white)](#privacy--offline-ai)

**Stop scrolling through thousands of screenshots to find one receipt, password, or meme.**  
VaultShot turns your Android gallery into an instantly searchable, private media hub—complete with a built-in **Pro Photo Studio**, **Pro Video Studio**, and **on-device AI retouching**.

[Download Latest APK](https://github.com/2738720/VaultShot/releases/latest) • [Features](#-what-makes-vaultshot-different) • [Local AI Models](#-on-demand-local-ai) • [Build from Source](#-build-from-source)

</div>

---

## 📱 Preview

> *Add your screenshots to `docs/screenshots/` to display them here.*

<div align="center">
  <table>
    <tr>
      <td align="center"><img src="docs/screenshots/vault_grid.png" width="200" alt="Vault Grid"/><br/><b>Smart Vault & OCR Search</b></td>
      <td align="center"><img src="docs/screenshots/detail_chips.png" width="200" alt="Detail Screen"/><br/><b>1-Tap Smart Chips & Notes</b></td>
      <td align="center"><img src="docs/screenshots/photo_studio.png" width="200" alt="Photo Studio"/><br/><b>Pro Photo Studio + AI</b></td>
      <td align="center"><img src="docs/screenshots/video_studio.png" width="200" alt="Video Studio"/><br/><b>Pro Video Studio</b></td>
    </tr>
  </table>
</div>

---

## ✨ What Makes VaultShot Different?

| 🔍 Smart Search & Organization | 🎨 Pro Photo Studio (Offline AI) |
| :--- | :--- |
| **Instant OCR & FTS4 Search:** Search any word inside your screenshots, receipts, or documents in milliseconds. | **AI Retouch & Magic Eraser:** Paint over acne, blemishes, or unwanted objects using on-device **LaMa-Dilated** inpainting. |
| **1-Tap Smart Action Chips:** Auto-detects links, addresses, dates, phone numbers, and tracking #s right from OCR text. | **1-Tap Background Remover:** Cut out people, pets, or objects into transparent PNGs via **ML Kit Subject Segmentation**. |
| **Custom Collections & Auto-Sort:** Set keyword rules (e.g., `invoice, tax`) so new screenshots file themselves automatically. | **AI Auto-Enhance & Full Tune Suite:** Auto-optimize Exposure, Contrast, Highlights, Shadows, Warmth, Vibrance & more. |
| **Searchable Notes & Self-Destruct:** Add personal notes to any photo or set `24h` / `7d` / `30d` auto-delete timers. | **Pinch-to-Zoom Markup:** Zoom up to 6× while drawing, highlighting, adding text, or blurring sensitive info. |

| 🎬 Pro Video Studio | 🛡️ Default Gallery & System Integration |
| :--- | :--- |
| **Built-In ExoPlayer:** Watch videos natively inside the app—no bouncing out to external players. | **Default Gallery App:** Set VaultShot as your primary photo & video viewer across Android. |
| **Multi-Clip Timeline:** Split clips at the playhead, trim, delete middle segments, reorder, or append extra clips. | **Searchable Picture Picker:** Pick photos in other apps using VaultShot's full OCR search. |
| **Audio Mixing & Overlays:** Mute audio, mix in local background music, add text overlays, and adjust speed (`0.5×`–`2×`). | **Share-to-VaultShot & Export:** Share directly into VaultShot, or batch-export selections to **PDF** or **Markdown**. |
| **Hardware-Accelerated Export:** Fast `720p` / `1080p` MP4 exports powered by **Jetpack Media3 Transformer**. | **Folder Picker:** Scan your whole gallery or flip on **Screenshots-Only Mode** to stay focused. |

---

## 🧠 On-Demand Local AI (Small APK, Big Power)

VaultShot is engineered to run smoothly even on **4 GB RAM** devices. Heavy AI models are **never bundled in the APK**—download only what you want, whenever you want, straight from Settings:

| Feature | Engine | Storage Impact | Runs Offline? |
| :--- | :--- | :--- | :---: |
| **OCR & Smart Action Chips** | Google ML Kit Text & Entity Extraction | Bundled (Lightweight) | ✅ |
| **Background Removal** | ML Kit Subject Segmentation | ~200 KB (Play Services) | ✅ |
| **Offline Translation** | ML Kit Translate | ~30 MB per language (On-Demand) | ✅ |
| **AI Retouch & Magic Eraser** | LaMa-Dilated (`.tflite` via LiteRT) | ~174 MB (Optional Download) | ✅ |
| **On-Device AI Summaries** | LiteRT-LM (e.g., Qwen 3 0.6B) | Optional Download | ✅ |

---

## 🔒 Privacy First

* **Zero Cloud Uploads:** Your photos, OCR text, notes, and AI edits never leave your phone.
* **Zero Trackers or Ads:** 100% open-source with no telemetry.
* **Optional Auto-Updater:** VaultShot includes an optional in-app GitHub Releases updater with release notes preview and one-tap APK install. Turn it off in Settings and the app makes **zero network requests**.

---

## 📥 Installation

1. Head to the [**Latest Release**](https://github.com/2738720/VaultShot/releases/latest) page.
2. Download the APK for your device:
   * **`VaultShot-vX.X.X-arm64.apk`** — For almost all modern Android phones *(recommended)*.
   * **`VaultShot-vX.X.X-arm32.apk`** — For older 32-bit Android devices.
3. Install the APK. Future updates can be installed directly inside the app via **Settings → Check for Updates**.

---

## 🛠️ Tech Stack & Architecture

<details>
<summary><b>Click to expand technical details & build instructions</b></summary>

### Tech Stack
* **UI:** Kotlin, Jetpack Compose, Material 3
* **Database & Search:** Room Database with **FTS4** full-text indexing & Jetpack DataStore
* **Background Indexing:** WorkManager foreground service with live progress notifications
* **Media Playback & Editing:** Jetpack **Media3** (`ExoPlayer`, `Transformer`, `Effect`, `Composition`)
* **On-Device AI:** Google ML Kit (OCR, Translation, Subject Segmentation) & LiteRT / TFLite (`LaMa-Dilated`)
* **CI/CD:** Automated split-APK builds & semantic releases via GitHub Actions

### Build from Source
```bash
git clone [https://github.com/2738720/VaultShot.git](https://github.com/2738720/VaultShot.git)
cd VaultShot
./gradlew assembleDebug
</details>
<div align="center">
<b>Built for speed, privacy, and total control over your media.</b>

⭐ Star the repo if you find VaultShot useful!
</div>
