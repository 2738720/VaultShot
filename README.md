<div align="center">

# VaultShot

**A private, Material 3 Android gallery and screenshot organizer powered by Bring-Your-Own-Key (BYOK) AI.**

[![Latest Release](https://img.shields.io/github/v/release/2738720/VaultShot?style=for-the-badge&color=00A896)](https://github.com/2738720/VaultShot/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/2738720/VaultShot/total?style=for-the-badge&color=4F6D7A)](https://github.com/2738720/VaultShot/releases)
[![Android](https://img.shields.io/badge/Platform-Android%208.0+-3DDC84?style=for-the-badge&logo=android&logoColor=white)](#installation)
[![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](#tech-stack)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white)](#tech-stack)

[Download Latest APK](https://github.com/2738720/VaultShot/releases/latest) · [Website](https://vaultshot.app/) · [Report a Bug](https://github.com/2738720/VaultShot/issues) · [Release Notes](RELEASE_NOTES.md)

<br/>

<a href="https://buymeacoffee.com/ovi33" target="_blank">
  <img src="https://cdn.buymeacoffee.com/buttons/v2/default-yellow.png" alt="Buy Me A Coffee" height="50" />
</a>

</div>

---

## Overview

VaultShot organizes your screenshots, photos, and videos without requiring an account, subscription, or middleman server. Connect your own API key from providers like Google Gemini, OpenAI, Anthropic, or OpenRouter to index, search, categorize, and translate your library, or run it completely offline whenever you want.

## Screenshots

<table width="100%">
  <tr>
    <td width="50%" align="center"><b>Gallery</b><br/><img src="docs/screenshots/vault_grid.png" alt="Vault Gallery" width="100%"/></td>
    <td width="50%" align="center"><b>AI Search</b><br/><img src="docs/screenshots/ask_ai.png" alt="AI Search" width="100%"/></td>
  </tr>
  <tr>
    <td width="50%" align="center"><b>Translation</b><br/><img src="docs/screenshots/translation.png" alt="Live Translation" width="100%"/></td>
    <td width="50%" align="center"><b>Cleanup</b><br/><img src="docs/screenshots/cleanup.png" alt="Cleanup Tools" width="100%"/></td>
  </tr>
  <tr>
    <td width="50%" align="center"><b>Lockbox</b><br/><img src="docs/screenshots/lockbox.png" alt="Secure Lockbox" width="100%"/></td>
    <td width="50%" align="center"><b>Settings</b><br/><img src="docs/screenshots/settings.png" alt="App Settings" width="100%"/></td>
  </tr>
</table>

## Features

### AI Indexing and Search
- **Bring-Your-Own-Key (BYOK) Cloud AI:** Plug in your own API key and talk directly to your chosen provider. Switch to Offline Only mode at any time.
- **Smart Batch Indexing:** Automatically generates summaries, tags, and dynamic categories across your library. Includes strict JSON schema handling, automatic retries, and 1-by-1 fallback if a provider's safety filter blocks an individual image.
- **Natural Language Search:** Find receipts, Wi-Fi passwords, notes, or specific moments using plain-English queries.
- **Re-index Anytime:** Switched models or providers? Clear old AI metadata and re-index your library with one tap in Settings.

### OCR and Image Translation
- **AI-First Text Extraction and Translation:** Uses your configured vision model for accurate OCR and translation when online, and falls back to offline language packs automatically when you have no connection.
- **Overlay and Full-Text Views:** View translations directly over the original image with padded background masking, or switch to a clean, scrollable full-text view for dense schedules and tables.

### Gallery and Media Experience
- **Flexible Layouts:** Switch between Masonry (2-column), Comfortable (3-column), Compact (4-column), and List (Details) views, plus an optional **Group by date** toggle.
- **Fast-Scroll Timeline Scrubber:** Drag the right-edge scrollbar to jump through large libraries with a live Month/Year indicator.
- **On-Device People & Pets Grouping:** Privately detects and clusters faces and pets locally on your device—name, merge, or search multiple people together without sending biometric data to the cloud.
- **Favorites & 30-Day Trash:** Heart your favorite photos/videos with a dedicated Favorites filter chip, and recover deleted items for up to 30 days via Android's native Trash with Restore and Empty Trash controls.
- **Instant Sync and Looping Videos:** New photos and screenshots appear immediately via MediaStore, and videos loop continuously by default.
- **Dedicated Archived View:** Archive clutter out of your main grid and browse, restore, or permanently delete archived items anytime.

### Cloud Backup and Sharing
- **Multi-Provider Cloud Backup & Storage Saver:** Back up your gallery to **Google Drive**, **S3-compatible storage** (Cloudflare R2, Backblaze B2, AWS S3, Wasabi, MinIO, etc.), **WebDAV** (Nextcloud, Synology, Koofr, pCloud), or a **Local/External Folder**. Includes scheduled auto-backup (Off, 6h, Daily, Weekly), Wi-Fi-only and charging-only toggles, and a **Storage Saver** mode that smartly compresses photos and videos on-device before upload to save 50–70% cloud space.
- **Smart Temporary Share Link:** Share one or multiple photos/videos across any device with a short URL or QR code. Automatically detects sensitive content locally (Lockbox items, passwords, IDs, 2FA codes) to choose between **Private End-to-End Encrypted** (`send.vis.ee`) and **Quick Web Gallery** (`storage.to`), with manual mode override.
- **Strip Location & Camera Info on Share:** Automatically strips GPS coordinates, camera model, and serial numbers from photos before sharing via Share Link or the Android share sheet (configurable in Settings → Privacy).

### Privacy and Cleanup
- **Biometric Lockbox:** Move sensitive items (passwords, recovery codes, IDs, bank screenshots) into private internal storage locked behind biometrics. Lockbox items are excluded from the main grid and search.
- **Swipe Lock (Hand-Over Mode):** Lock the viewer to a single photo with a discreet lock icon and zero distracting banners when handing your phone to someone, requiring biometric unlock to swipe away.
- **Smart Cleanup & Expiring Items:** High-precision local junk detector that finds expired/one-time screenshots (2FA codes, tracking updates, old passes), exact duplicates, and throwaway clutter—with strict safeguards that never touch Favorites, Lockbox, People & Pets, or camera photos. Supports 1-tap Move to Trash and a "Keep" button to dismiss items permanently.
- **Native Material 3 Design:** Supports Dark Mode, Light Mode, Material You dynamic colors, an optional floating bottom bar, and built-in GitHub update checks.

## Supported AI Providers

| Provider | Vision Indexing & Search | OCR & Translation | Notes |
| :--- | :---: | :---: | :--- |
| **Google Gemini** | Yes | Yes | Free tier supported (no credit card required) |
| **OpenRouter** | Yes | Yes | Access to Gemini, GPT, Claude, and other models with one key |
| **OpenAI** | Yes | Yes | Supports GPT-4o / GPT-4.1 vision models |
| **Anthropic Claude** | Yes | Yes | Supports Claude vision models |
| **Custom Endpoint** | Yes | Yes | Any OpenAI-compatible API (e.g. Groq, self-hosted) |
| **Offline Only** | Basic | Yes | Zero cloud calls; uses on-device OCR and downloaded language packs |

## Why v2 Moved Away from Local LLMs

VaultShot v1 attempted to run everything using on-device local LLMs. After heavy real-world testing on Android phones, the trade-offs of mobile local vision models were too limiting:

- **Storage and RAM:** Local vision models require gigabytes of storage and heavy RAM usage, leading to slowdowns and out-of-memory crashes on mid-range devices.
- **Speed and Battery:** Indexing a few hundred screenshots on-device took far too long and drained battery quickly.
- **Accuracy:** Dense text extraction, categorization, and summaries were noticeably less accurate than modern cloud vision models.

Moving to BYOK cloud AI in v2 solves all three problems. Indexing hundreds of photos takes minutes instead of hours, costs nothing on Gemini's free tier (or pennies on OpenRouter), and produces much better search results. Your device connects directly to the API provider you choose, with no VaultShot servers in between.

### Still want the local LLM version?

If you strictly want an on-device local LLM setup, you can download the final v1 release here:

**[VaultShot v1.1.13 (Legacy Local LLM)](https://github.com/2738720/VaultShot/releases/tag/v1.1.13)**

Please note that **v1.1.13 has known bugs and will not be updated or fixed**, as the project is moving in a different direction with v2 and beyond.

## Installation

1. Download the latest `.apk` from the [Releases](https://github.com/2738720/VaultShot/releases/latest) page.
2. Open the APK on your Android device to install it (enable "Install unknown apps" for your browser or file manager if prompted).
3. Launch VaultShot and grant media/photo permissions.
4. *(Optional)* Go to **Settings > AI Assistant**, choose your provider, paste your API key, and tap **Test & Connect**.

## Building from Source

### Prerequisites
- [Android Studio](https://developer.android.com/studio) (Ladybug or newer recommended)
- JDK 17
- Android SDK (API 34+ / Android 14+)

### Steps

1. Clone the repository:
   ```bash
   git clone https://github.com/2738720/VaultShot.git
   cd VaultShot
   ```

2. Build a debug APK from the command line:
   ```bash
   ./gradlew assembleDebug
   ```
   *(On Windows, run `gradlew.bat assembleDebug`.)*

3. Or build a release APK:
   ```bash
   ./gradlew assembleRelease
   ```

4. You can also open the folder directly in Android Studio, wait for Gradle sync to finish, and run the `app` configuration on a connected device or emulator.

The compiled APK will be located in `app/build/outputs/apk/`.

## Privacy and Security

- **No Accounts or Tracking:** VaultShot has no login, no analytics, and no backend servers.
- **Local-First Storage:** Your database, search index, categories, and Lockbox files remain stored locally on your device.
- **Opt-In Cloud AI:** Cloud AI is disabled until you add your own API key. When Smart AI Indexing is turned on, VaultShot sends compressed thumbnails directly to your chosen provider.

## Tech Stack

- **Language:** Kotlin
- **UI:** Jetpack Compose and Material 3
- **Local Storage:** Room Database (with FTS full-text search) and Jetpack DataStore
- **Background Processing:** WorkManager
- **Media Playback:** AndroidX Media3 (ExoPlayer)
- **Networking & Serialization:** OkHttp / Ktor and Kotlinx Serialization

---

## Keep VaultShot Free, Ad-Free & Independent

Almost every gallery and AI photo app on Android forces you into **$5–$10/month subscriptions**, locks basic cleanup tools behind paywalls, or mines your private screenshots on their servers to pay the bills.

**VaultShot will never do that.** There are no ads, no trackers, no "Pro" tier paywalls, and zero investor money pulling the strings. It is built late at night by one independent student developer who just wanted a fast, private gallery that respects the user.

If VaultShot saved you gigabytes of storage, helped you find an important receipt in two seconds, or replaced a paid subscription app on your phone, consider buying me a coffee. Even **$3 or $5** directly covers domain renewals (`vaultshot.app`), test devices, and late-night coffee while shipping new updates—and keeps the app 100% free for everyone else.

<div align="center">

<br/>

<a href="https://buymeacoffee.com/ovi33" target="_blank">
  <img src="https://cdn.buymeacoffee.com/buttons/v2/default-yellow.png" alt="Buy Me A Coffee" height="64" />
</a>

<br/>

<sub>**Direct link:** <a href="https://buymeacoffee.com/ovi33">buymeacoffee.com/ovi33</a> · No account required · Every contribution goes straight back into VaultShot</sub>

</div>

---

## Contributing and Issues

Found a bug or have a feature idea? Open an issue on the [GitHub Issues](https://github.com/2738720/VaultShot/issues) page. Pull requests are welcome for bug fixes and UI improvements.
