## What's New

- Much faster library scanning — bulk indexing now uses fast on-device ML Kit (OCR, visual labels, QR/barcodes), 64-bit perceptual hashing, and local rules only, saving the local LLM strictly for when you ask questions or summarize a specific photo.
- True background indexing — gallery scans now run in a foreground WorkManager service with a quiet live progress notification (`Indexing VaultShot: X / Y`), so scanning keeps going when you switch apps and never freezes when you come back.
- Added a **Stop** button right on the scanning progress bar (and in the notification) so you can pause an active scan anytime.
