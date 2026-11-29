# VaultShot

VaultShot is a fast, 100% offline Android screenshot and media organizer powered by on-device AI. Everything—OCR search, translation, smart cropping, duplicate cleanup, and local Q&A—runs directly on your phone with no cloud accounts, built to stay smooth even on budget 4 GB RAM devices.

---

## Features

### On-Device AI & Vision
- **Offline OCR & Visual Labeling:** Indexes screenshots, camera photos, and 1-second video keyframes locally using ML Kit Text Recognition and Image Labeling for fast full-text and tag search.
- **"Ask This Image" Local Q&A:** Ask questions, summarize, or extract key details from any screenshot, photo, or video keyframe using your local LiteRT-LM model (runs on CPU with low RAM usage and releases memory when done).
- **AI Smart Crop:** Snap-crop images in one tap with **Auto** mode (detects products, receipts, QR cards, and text blocks) or **Circle-to-Crop** (draw a rough lasso around anything to snap a clean crop).
- **1-Tap Offline Smart Translate Overlay:** Auto-detects the language on any image and renders translated text right over the original boxes, matching the sampled background color, text contrast, and font size. Press and hold anywhere to peek at the original, tap any block to compare and copy text, or export the translated image via **Copy Image**, **Share**, or **Save Copy**.

### Privacy & Sharing
- **Biometric Lockbox:** Automatically flags sensitive captures (passwords, 2FA/recovery codes, bank details, IDs) and moves them into private internal storage behind Fingerprint, Face, or Device PIN (`BiometricPrompt`), prompting to remove the public gallery copy.
- **Share Safe Auto-Redaction:** Detects emails, phone numbers, card/account numbers, prices, addresses, and OTP/Wi-Fi codes and covers them with redaction boxes before sharing. Tap any box to toggle it or drag to draw extra redactions without modifying the original file.
- **Clipboard Copy for Photos & Videos:** Copy a single item from the Detail screen, or long-press in the grid to copy multiple selected photos and videos to Android's clipboard in one tap.

### Organization & Cleanup
- **Flexible Grid Layouts:** Switch between **Masonry** (2-column, original aspect ratios), **Comfortable** (3-column square), and **Compact** (4-column dense) views with instant search and category filtering.
- **Interactive Checklists & Compare Mode:** Turn recipe ingredients or bulleted lists into tappable checkboxes saved locally, or select 2–3 items in the grid to compare their extracted text side by side.
- **"Show Pass" Mode:** Detects QR codes and barcodes on tickets or boarding passes and opens a high-contrast full-screen pass view at 100% screen brightness (restoring brightness on close).
- **Self-Destruct Timers & Expiring Reminders:** Classifies temporary items (24h, 7d, event-based, or permanent), sends local deadline notifications, and lets you triage expired captures in a fast swipe-to-trash / swipe-to-keep **Cleanup Queue**.
- **Duplicate & Near-Match Cleaner:** Computes a lightweight 64-bit perceptual hash (dHash) during indexing to group exact and near-identical shots side by side, automatically marks the highest-resolution or newest copy as **Best (Keep)**, and batch-deletes the rest via Android's system delete prompt.

### Home Screen Widgets
- **VaultShot Search (4×1):** Pill-shaped search bar that jumps straight into active search, plus a quick shortcut to your Biometric Lockbox.
- **Expiring Next (4×2):** Displays up to 3 upcoming deadlines with live countdown badges (`2d left`) that open directly to each item.
- **Latest Media Quick Actions (4×2):** Shows your most recent capture with one-tap **Share Safe**, **Smart Crop**, and **Copy** shortcuts.

---

## Download & Installation

1. Open the [**GitHub Releases**](../../releases) page and grab the latest **v1.1.0** APK for your phone:
   - **`VaultShot-v1.1.0-arm64.apk`** — For modern 64-bit Android phones (**recommended for most users**).
   - **`VaultShot-v1.1.0-arm32.apk`** — For older 32-bit Android devices.
2. Open the downloaded `.apk` on your device (Android 7.0 / API 24 or newer) and allow installation from your browser or file manager if prompted.

---

## Offline Models & Language Packs

To keep the APK small, VaultShot ships with **zero** bundled LLMs or translation dictionaries. Everything downloads on demand only when you want it, and stays stored locally for offline use:

- **Local AI Models (`Settings → Manage & Download Local AI Models`):** Choose from open-access Qwen3 `.litertlm` models (`0.6B` ~328 MB for 4 GB+ RAM phones, `1.7B` ~932 MB for 6 GB+ RAM, or `4B` ~2.5 GB for 10 GB+ RAM), or import your own `.litertlm` file. Out of the box, VaultShot works without downloading any model using fast local NLP heuristics.
- **Translation Languages (`Settings → Translation Languages`):** Browse and search all 59 ML Kit translation packs (~30 MB each), download or delete packs in one tap, check total storage used, and toggle **Download over Wi-Fi only** (enabled by default).

---

## Tech Stack

- **Language & UI:** Kotlin, Jetpack Compose, Material 3, Navigation Compose, Coil
- **Local Data & Background Jobs:** Room (with FTS4 full-text search), DataStore Preferences, WorkManager, AndroidX Biometric
- **On-Device ML & AI:** Google ML Kit (Text Recognition, Image Labeling, Object Detection, Barcode Scanning, Language ID, On-Device Translate) and Google AI Edge LiteRT-LM
- **CI / Releases:** GitHub Actions (automated minified `arm64-v8a` and `armeabi-v7a` split release APKs)

---

## Building from Source

Requires **JDK 17** and **Android SDK (API 36)**.

```bash
git clone https://github.com/<your-username>/VaultShot.git
cd VaultShot

# Prepare a local signing keystore matching the release config (or export your own KEYSTORE_PATH / STORE_PASSWORD / KEY_PASSWORD)
base64 -d debug.keystore.base64 > my-upload-key.jks
keytool -changealias -keystore my-upload-key.jks -storepass android -alias androiddebugkey -destalias upload -keypass android

# Build minified 64-bit and 32-bit release APKs
KEYSTORE_PATH="$PWD/my-upload-key.jks" STORE_PASSWORD=android KEY_PASSWORD=android ./gradlew assembleRelease
```

The split release APKs will be output to:

```text
app/build/outputs/apk/release/app-arm64-v8a-release.apk
app/build/outputs/apk/release/app-armeabi-v7a-release.apk
```
