## v2.6.0

* **New AI Object Remover:** Roughly brush over unwanted objects, distractions, or photobombers in Photo Studio—AI understands the full object and its shadow and removes it cleanly as if it was never there (with an offline Local mode too).
* **Upgraded AI Blemish Remover & Precision Brush:** Mark multiple spots and heal them all in one single AI pass for natural, pore-accurate skin reconstruction, backed by a smudge-free offline Poisson mode, high-contrast mask visuals, and finer pinpoint brush sizes.
* **Upgraded Smart Crop:** More accurate subject and framing detection for cleaner, better-balanced crops in a single tap.
* **Improved Smart Photo Editor:** Smoother, more responsive editing tools with noticeably better enhancements and adjustments.
* **Polish & Stability:** General performance improvements and bug fixes for a faster, smoother experience across your vault.

## What's New in VaultShot v2.6.0

* **Upgraded AI Blemish Remover:** Remove acne, spots, and blemishes right inside Photo Studio with generative AI skin reconstruction (using your Gemini, OpenAI, or OpenRouter key) that preserves natural pores and surrounding details—plus a smudge-free offline Local heal mode and a quick **AI Gen / Local** toggle.
* **Upgraded Smart Crop:** More accurate subject and framing detection for cleaner, better-balanced crops in a single tap.
* **Improved Smart Photo Editor:** Smoother, more responsive editing tools with noticeably better enhancements and adjustments.
* **Polish & Stability:** General performance improvements and bug fixes for a faster, smoother experience across your vault.

## What's New in VaultShot v2.5.6

- **Silky-smooth fast scrolling:** Thumbnails now load faster when flicking quickly through your gallery without slowing down your screen.
- **Steady timeline scrollbar:** Dragging the side scrollbar past month headers now glides evenly without jumping or stuttering.
- **Crisper 4-column grid:** Simplified tile rendering so dense photo grids stay fast and responsive.

## What's New in VaultShot v2.5.5

- **Smoother, faster scrolling:** Scrolling through large photo and video libraries is now noticeably smoother with less lag and stuttering.
- **More responsive fast-scroll bar:** Dragging the side scrollbar to jump through your timeline now moves smoothly without freezing.
- **Lower memory usage:** Thumbnails now use less memory while browsing, helping the app stay fast and responsive on all devices.

## What's New in VaultShot v2.5.4

- **Fixed video thumbnails:** Videos now show proper preview frames instead of black boxes across the Vault grid, Lockbox, and Cleanup Studio.
- **Video previews in Swipe Clean:** Videos now play automatically (muted and looping) on the active card so you can see what you're keeping or trashing.
- **Faster startup and scrolling:** Thumbnails now cache to disk and load immediately when opening the app.

## VaultShot v2.5.0

### New Features
- **Multi-Provider Cloud Backup & Storage Saver:** Back up your library to **Google Drive** (restricted `drive.file` scope in a dedicated `VaultShot` folder), **S3-compatible storage** (Cloudflare R2, Backblaze B2, AWS S3, Wasabi, MinIO), **WebDAV** (Nextcloud, Synology, Koofr, pCloud), or a **Local/External Folder**. Includes scheduled auto-backup (Off, 6h, Daily, Weekly), Wi-Fi-only and charging-only toggles, and on-device **Storage Saver** compression to cut cloud usage by 50–70%.
- **Smart Temporary Share Link:** Share photos, videos, or batches via short URL or QR code with a **4-provider Auto router** (`send.vis.ee` end-to-end encrypted, `storage.to`, `gofile.io`, and `litterbox.catbox.moe`). Automatically routes sensitive items (Lockbox, IDs, passwords, 2FA codes) to on-device E2EE sharing, with manual mode and expiry controls.
- **Cleanup Tab (Smart Junk, Exact Duplicates & Swipe Clean):** Replaced legacy Expiring alerts with a dedicated Cleanup hub featuring high-precision local junk detection, SHA-256 byte-identical duplicate grouping, and a **Tinder-style Swipe Clean** review deck—protecting Favorites, Lockbox, camera photos, and People & Pets by default.
- **Silent System Trash & Favorites:** Heart your favorite items with a dedicated Favorites filter chip, and delete non-Lockbox media cleanly to Android's 30-day Trash with Undo, Restore, and Empty Trash controls.
- **Swipe Lock (Hand-Over Mode):** Lock the media viewer to the current photo or selection with a discreet lock indicator before handing your phone to someone, requiring biometric or PIN unlock to swipe away.
- **Strip Location & Camera Info on Share:** Automatically removes GPS coordinates, camera model, and serial EXIF tags from shared photos across both Share Links and the system share sheet (configurable in Settings → Privacy).
- **Universal AI Smart Crop & AI Auto-Editor:** Suggests smart, subject-aware framing crops and one-tap AI lighting/tone adjustments right from the editor and latest-media widget.
- **Quick Folders & AI Analysis Picker:** Choose specific device folders for gallery monitoring and separately pick which folders receive Cloud AI indexing to keep indexing fast and focused.

### Improvements & Fixes
- **Optimized AI Indexing Prompts:** Compact prompt formatting and tighter output schemas cut per-batch token usage while producing cleaner dynamic categories and richer search keywords.
- **UI/UX Polish & Codebase Cleanup:** Refined Material 3 surfaces, spacing, and Settings navigation; removed orphaned Expiring/Self-Destruct/Reminder code, unused screens/resources, and stale references.
- **Package Migration & Privacy Documentation:** Completed migration to `com.vaultshot.app`, added `PRIVACY.md` for Google OAuth branding, and verified all Room database migrations cleanly upgrade from v2.4.2.

## VaultShot v2.4.0

### New Features
- **Multi-Provider Cloud Backup & Storage Saver:** Back up your gallery to **Google Drive**, **S3-compatible storage** (Cloudflare R2, Backblaze B2, AWS S3, Wasabi, MinIO, etc.), **WebDAV** (Nextcloud, Synology, Koofr, pCloud), or a **Local/External Folder**. Includes scheduled auto-backup (Off, 6h, Daily, Weekly), Wi-Fi-only and charging-only toggles, and a **Storage Saver** mode that smartly compresses photos and videos on-device before upload to save 50–70% cloud space.
- **Smart Temporary Share Link:** Share one or multiple photos/videos across any device with a short URL or QR code. Automatically detects sensitive content locally (Lockbox items, passwords, IDs, 2FA codes) to choose between **Private End-to-End Encrypted** (`send.vis.ee`) and **Quick Web Gallery** (`storage.to`), with manual mode override.
- **Smart Cleanup:** High-precision local junk detector that finds expired/one-time screenshots (2FA codes, tracking updates, old passes), exact duplicates, and throwaway clutter—with strict safeguards that never touch Favorites, Lockbox, People & Pets, or camera photos. Supports 1-tap Move to Trash and a "Keep" button to dismiss items permanently.
- **Swipe Lock (Hand-Over Mode):** Lock the viewer to a single photo with a discreet lock icon and zero distracting banners when handing your phone to someone, requiring biometric unlock to swipe away.
- **Favorites & 30-Day Trash:** Heart your favorite photos/videos with a dedicated Favorites filter chip, and recover deleted items for up to 30 days via Android's native Trash with Restore and Empty Trash controls.
- **Strip Location & Camera Info on Share:** Automatically strips GPS coordinates, camera model, and serial numbers from photos before sharing via Share Link or the Android share sheet (configurable in Settings → Privacy).

### Improvements & Fixes
- Migrated app package ID to `com.vaultshot.app` (note: installs cleanly as a fresh package alongside older builds).
- Verified and consolidated Room database migrations for Favorites, Trash, Cloud Backup, and Smart Cleanup.
- Cleaned up unused files, dead code, and leftover boilerplate across the project.


