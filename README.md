<div align="center">

# VaultShot

**A fast, 100% offline Android screenshot & media organizer powered by on-device AI.**

No cloud accounts. No subscriptions. Built to stay smooth even on budget 4 GB RAM phones.

[![Release](https://img.shields.io/badge/Release-v1.1.0-blue?style=for-the-badge)](../../releases)
[![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)](../../releases)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](#tech-stack)
[![Offline](https://img.shields.io/badge/Privacy-100%25%20Offline-black?style=for-the-badge)](#offline-models--language-packs)

[Download APK](#download--installation) • [Features](#features) • [Offline AI & Languages](#offline-models--language-packs) • [Build from Source](#building-from-source)

</div>

---

## Features

### On-Device AI & Vision
| Feature | What it does |
| :--- | :--- |
| **Offline OCR & Labeling** | Indexes screenshots, photos, and 1-second video keyframes locally via ML Kit for instant full-text and tag search. |
| **Ask This Image** | Ask questions, summarize, or pull key details from any photo, screenshot, or video keyframe using your local LiteRT-LM model (runs on CPU and frees RAM when done). |
| **AI Smart Crop** | Crop in one tap with **Auto** mode (detects products, receipts, passes, and text blocks) or **Circle-to-Crop** (draw a rough lasso to snap a clean crop). |
| **1-Tap Smart Translate** | Detects text and language on any image and overlays the translation matching the original size and background color. Press & hold to peek at the original, tap any block to copy, or export the translated image. |

### Privacy & Sharing
* **Biometric Lockbox:** Flags sensitive captures (passwords, 2FA/recovery codes, bank details, IDs) and moves them to private internal storage behind Fingerprint, Face, or PIN (`BiometricPrompt`), with an option to remove the public gallery copy.
* **Share Safe Auto-Redaction:** Automatically detects emails, phone numbers, card numbers, prices, addresses, and OTP/Wi-Fi codes and covers them before sharing. Tap to toggle boxes or drag to draw extra redactions without touching the original file.
* **Clipboard Copy:** Copy a single photo/video from the Detail screen, or multi-select items in the grid to copy them all to Android's clipboard at once.

### Organization & Cleanup
* **Flexible Grid Layouts:** Switch between **Masonry** (2-column, original aspect ratios), **Comfortable** (3-column square), and **Compact** (4-column dense) views with instant search and category filters.
* **Checklists & Compare Mode:** Turn recipes or lists into interactive local checkboxes, or select 2–3 items to compare their extracted text side by side.
* **Show Pass Mode:** Detects QR codes and barcodes on tickets or boarding passes and opens a high-contrast full-screen view at 100% brightness (restoring brightness on close).
* **Self-Destruct & Expiring Reminders:** Classifies temporary captures (24h, 7d, event-based, or permanent), sends local deadline alerts, and lets you swipe-to-trash or swipe-to-keep in the **Cleanup Queue**.
* **Duplicate & Near-Match Cleaner:** Uses a lightweight 64-bit perceptual hash (dHash) to group exact and similar shots side by side, marks the sharpest/newest as **Best (Keep)**, and batch-deletes extras via Android's system delete prompt.

### Home Screen Widgets
* **VaultShot Search (`4×1`):** Pill-shaped search bar that jumps straight into active search, plus a 1-tap Biometric Lockbox shortcut.
* **Expiring Next (`4×2`):** Shows up to 3 upcoming deadlines with live countdown badges (`2d left`) that open directly to each item.
* **Latest Media Quick Actions (`4×2`):** Displays your latest capture with one-tap **Share Safe**, **Smart Crop**, and **Copy** buttons.

---

## Download & Installation

Grab the latest **v1.1.0** APK from the [**GitHub Releases**](../../releases) page (requires **Android 7.0 / API 24** or newer):

| File | Best For |
| :--- | :--- |
| **`VaultShot-v1.1.0-arm64.apk`** | Modern 64-bit Android phones (**recommended for most users**) |
| **`VaultShot-v1.1.0-arm32.apk`** | Older 32-bit Android devices |

Open the downloaded `.apk` on your phone and allow installation from your browser or file manager if prompted.

---

## Offline Models & Language Packs

> [!NOTE]
> To keep the APK small, VaultShot ships with **zero** bundled LLMs or translation dictionaries. Everything downloads on demand inside Settings and stays stored locally for offline use.

### Local AI Models
Go to **`Settings → Manage & Download Local AI Models`** to download an open-access Qwen3 `.litertlm` model or import your own `.litertlm` file. Out of the box, VaultShot works without any downloaded model using fast local heuristics.

| Model | Download Size | Recommended RAM |
| :--- | :---: | :---: |
| **Qwen3 0.6B** | ~328 MB | 4 GB+ RAM |
| **Qwen3 1.7B** | ~932 MB | 6 GB+ RAM |
| **Qwen3 4B** | ~2.5 GB | 10 GB+ RAM |

### Translation Languages
Go to **`Settings → Translation Languages`** to search all **59 ML Kit language packs** (~30 MB each), download or delete packs in one tap, track total storage used, and toggle **Download over Wi-Fi only** (on by default).

---

## Tech Stack

* **Language & UI:** Kotlin, Jetpack Compose, Material 3, Navigation Compose, Coil
* **Storage & Background:** Room (FTS4 full-text search), DataStore Preferences, WorkManager, AndroidX Biometric
* **On-Device ML & AI:** Google ML Kit (Text Recognition, Image Labeling, Object Detection, Barcode Scanning, Language ID, On-Device Translate) & Google AI Edge LiteRT-LM
* **CI / Releases:** GitHub Actions (automated R8-minified `arm64-v8a` and `armeabi-v7a` split release APKs)

---

## Building from Source

<details>
<summary><strong>Click to expand build instructions (JDK 17 & Android SDK API 36)</strong></summary>

```bash
git clone [https://github.com/](https://github.com/)2738720/VaultShot.git
cd VaultShot

# Prepare a local signing keystore matching the release config
# (or export your own KEYSTORE_PATH / STORE_PASSWORD / KEY_PASSWORD)
base64 -d debug.keystore.base64 > my-upload-key.jks
keytool -changealias -keystore my-upload-key.jks -storepass android -alias androiddebugkey -destalias upload -keypass android

# Build minified 64-bit and 32-bit release APKs
KEYSTORE_PATH="$PWD/my-upload-key.jks" STORE_PASSWORD=android KEY_PASSWORD=android ./gradlew assembleRelease
```

The split release APKs will be generated at:
```text
app/build/outputs/apk/release/app-arm64-v8a-release.apk
app/build/outputs/apk/release/app-armeabi-v7a-release.apk
```

</details>
