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
