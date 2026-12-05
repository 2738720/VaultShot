# VaultShot Privacy Policy

VaultShot is a local-first, open-source Android gallery, screenshot organizer, and media vault. Your photos, screenshots, videos, and index data belong strictly to you.

## 1. Zero Telemetry or Data Collection
- VaultShot operates **without any VaultShot-hosted backend, analytics SDKs, ad trackers, or crash-reporting telemetry**.
- We do not collect, store, sell, or share your personal information, media files, OCR text, face/pet clusters, or usage habits.

## 2. On-Device Processing
- Media scanning, ML Kit OCR, perceptual duplicate hashing, People & Pets clustering, Smart Cleanup detection, EXIF stripping, and Biometric Lockbox encryption run **locally on your device**.
- Biometric Lockbox items stay in app-private storage and are excluded from public gallery views and search unless you explicitly unlock them.

## 3. Bring-Your-Own-Key (BYOK) Cloud AI
- Optional AI features (Smart AI Indexing, Ask AI, Universal Smart Crop, AI Auto-Editor, and AI Translation) are **Bring-Your-Own-Key**.
- When enabled, your device sends requests directly to the AI provider you select (such as Google Gemini, OpenAI, Anthropic Claude, OpenRouter, or your own custom endpoint) using **your own API key**.
- API keys are stored locally in encrypted/app-private preferences on your device and are never transmitted to VaultShot developers. Requests are governed solely by your chosen AI provider's privacy policy.

## 4. Google Drive Backup (`drive.file` Scope)
- Cloud Backup to Google Drive is strictly **optional and user-initiated**.
- VaultShot uses the restricted **`https://www.googleapis.com/auth/drive.file`** OAuth scope, which grants access **only** to files and the dedicated **`VaultShot`** backup folder created by VaultShot itself. VaultShot cannot see, read, or modify any other files in your Google Drive.
- Backup files are uploaded directly from your device to your own Google Drive account (and optionally compressed on-device via Storage Saver before upload). No VaultShot servers ever relay or store your Drive tokens or backups.

## 5. Temporary Share Links & External Hosts
- Optional temporary Share Links upload only the items you explicitly select to your chosen host (auto-routed across `send.vis.ee` with on-device end-to-end encryption, `storage.to`, `gofile.io`, or `litterbox.catbox.moe`).
- Sensitive media (Lockbox items, passwords, IDs, 2FA codes) automatically defaults to end-to-end encrypted (`send.vis.ee`) sharing where the decryption key stays inside your share URL fragment. Location and camera EXIF metadata can be stripped on-device prior to upload or sharing.

## 6. Contact & Open-Source Transparency
- Source code and issue tracking: [https://github.com/2738720/VaultShot](https://github.com/2738720/VaultShot)
