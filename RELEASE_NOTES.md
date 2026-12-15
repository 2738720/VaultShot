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

## What's New in VaultShot v2.5.0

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

## What's New in VaultShot v2.4.0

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

## What's New in VaultShot v2.3.0

* **On-Device People & Pets Grouping:** Automatically detects and clusters faces and pets locally on your device—no biometric data is ever uploaded to the cloud.
* **Custom Names & Group Management:** Name, rename, merge duplicate clusters, or hide background strangers right from the new People & Pets view.
* **Multi-Person & Combined Search:** Search two or more names together to find photos with everyone in the same shot, or pair names with keywords (like `"Max beach"`).

## What's New in VaultShot v2.2.7

* **Hidden Rich Search Keywords:** Smart AI Indexing now generates 25–35 hidden synonyms, concepts, and visual attributes per photo to power much stronger offline search.
* **AI Query Expansion:** Natural-language searches automatically expand into related terms and synonyms so you can find photos without matching the exact AI summary wording.
* **Cleaner Release Notes:** Fixed the release workflow to publish only the current version's concise bullet-point changelog.

## What's New in VaultShot v2.2.3

- **Overhauled In-Image Translation Overlay:** Upgraded both the live preview and exported/copied images to a strict 2-pass renderer that splits text boxes across background color boundaries, masks original letters cleanly using outer-perimeter median background sampling, and auto-fits translated text with word-boundary wrapping, readable sizing, and strict clipping so no letters bleed through or overflow.
- **Structured AI Translation Text Tab:** When online with a configured Vision AI model, the Text tab now formats translations directly from the image into clean headings, aligned schedule/table layouts, and bullet lists with full text selection and one-tap Copy All. When offline, OCR lines are grouped by spatial proximity into compact, readable rows and paragraphs.
- **Gallery Layout & Indexing Polish:** Added the "List (Details)" view and persistent "Group by date" toggle in the gallery layout menu, fixed the "1 photo left" indexing counter mismatch, and updated GitHub Releases to publish only the latest version's release notes.

## What's New in VaultShot v2.2.0

- **Native Material 3 UI Redesign:** Replaced custom teal card borders and dark navy chrome with clean Material 3 neutral tonal surfaces, refined elevation hierarchy, and standard tonal controls across the gallery, Expiring, Lockbox, and Settings screens.
- **Cleaner Copy Across Settings, Expiring & Lockbox:** Removed repetitive badges, technical jargon, numbered step circles, and duplicate status text in favor of concise, human-friendly labels and a streamlined gallery search bar and indexing progress banner.
- **Resilient Smart AI Indexing:** Added strict JSON mode and automatic retry on malformed responses, plus automatic 1-by-1 batch fallback and graceful skip handling when an AI provider blocks an image due to content-policy or safety filters—keeping the rest of your library indexing uninterrupted with a clear summary note on completion.

## What's New in VaultShot v2.1.0

- **AI-first OCR & Translation with offline ML Kit fallback:** Uses your configured AI model when online for much cleaner text extraction (both during Smart AI Indexing and via "Extract & Copy Text") and fast, accurate translation, automatically falling back to on-device ML Kit when offline—plus fixed ML Kit language pack downloads.
- **Dedicated Archived Gallery:** View archived photos from the Vault top bar or Settings, restore individual items or everything at once back to your Vault, or permanently delete them.
- **Dynamic AI Indexing Batch Size & Auto-Retry:** Automatically adapts batch sizes per provider (5 images/batch for Gemini/OpenAI/Claude/OpenRouter, 2 images/batch for Groq/Qwen), auto-lowers batch size on HTTP 400 image-limit errors, retries HTTP 429 rate limits, and adds an optional batch-size override in Advanced Settings.
- **Re-index All Photos:** Switch AI models anytime with a new "Re-index All Photos" action in Settings that clears old AI tags, summaries, categories, and stale deadline flags before starting a fresh pass.
- **Fixed Fast-Scroll Timeline Scrubber:** Improved right-edge touch handling so dragging the fast-scroll thumb smoothly scrubs through your gallery with a live Month/Year bubble and haptic ticks.
- **Looping Videos & Cleaner Category Organization:** Videos now loop continuously by default, the pinned "+" new collection button sits on the left edge of the category bar, and hardcoded preset categories and the Checklist tool have been removed in favor of your own collections and dynamic AI categories.
- **Accurate Expiring Tab & Badge:** Automatically purges legacy false-positive on-device expiring dates and keeps the bottom navigation Expiring badge synced directly to visible Expiring items.
- **Settings Reliability Fix:** Fixed the AI provider selector in Settings so it always reflects your saved provider instead of resetting to Offline when opened.
- **Instant Gallery Sync & Floating Bottom Bar:** New photos and screenshots appear immediately without waiting for AI indexing, paired with a cleaner top header, compact floating/docked bottom bar toggle, "On This Day" memories, and proper search Back-button handling.


