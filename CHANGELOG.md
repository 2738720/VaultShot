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
