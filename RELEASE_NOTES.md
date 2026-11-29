## What's New

- **Biometric Lockbox:** Added a new Lockbox tab protected by Fingerprint, Face unlock, or your device PIN (`BiometricPrompt`) so private screenshots stay out of your main Vault grid and search results.
- **Sensitive Content Detection:** Indexing now flags screenshots containing passwords, 2FA/recovery/backup codes, bank or routing numbers, SIN/SSN, passport info, or card numbers, showing a quick banner (plus an optional prompt toggle in Settings) to move them straight into the Lockbox.
- **Private Storage & Gallery Cleanup:** Moving an item to the Lockbox copies it into private app storage and prompts Android's delete confirmation (`MediaStore.createDeleteRequest`) to clean up the public gallery copy.
- **Lockbox Actions:** Inside the unlocked Lockbox, you can view items, run Share Safe redaction, export them back to your gallery, or delete them permanently.
