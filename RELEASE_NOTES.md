## What's New

- **Minimalist App Icon:** Redesigned the launcher icon with a clean obsidian gradient background, crisp viewfinder corners framing a vault silhouette, a subtle cyan center dot, and a matching monochrome vector for Android 13+ Material You themed icons.
- **Expanded Local AI Model Catalog:** Grew the downloadable `.litertlm` lineup from 3 to 6 tiers — adding **LFM2.5 450M** (~410 MB, 3–4 GB RAM), **LFM2.5 1.2B Instruct** (~736 MB, fast CPU decode), and **Gemma 4 E2B** alongside the Qwen3 lineup, with dynamic Hugging Face API URL lookup so downloads don't break.
- **Low-RAM / Cool CPU Mode:** Added a dedicated toggle on the Local AI Models screen (on by default for 4 GB RAM devices) that caps context at 1,024 tokens, tunes sampling to avoid repetition loops, keeps inference on background CPU threads, clears KV-cache after each Q&A turn, and unloads the engine as soon as you leave Ask This Image.
