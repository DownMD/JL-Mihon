<div align="center">

<img src="./.github/assets/logo.png" alt="JL-Mihon logo" width="128" height="128" />

# JL-Mihon
### Japanese-Learning Manga Reader for Android

A fork of [Yomihon](https://github.com/yomihon/yomihon) (built on [Mihon](https://github.com/mihonapp/mihon)) designed for reading Japanese manga with fast on-device OCR, instant bilingual peek, AnkiDroid integration, AI grammar explanations, and immersion tracking.

[![CI](https://img.shields.io/github/actions/workflow/status/DownMD/JL-Mihon/build.yml?labelColor=27303D)](https://github.com/DownMD/JL-Mihon/actions/workflows/build.yml)
[![Release](https://img.shields.io/github/v/release/DownMD/JL-Mihon?maxAge=3600&label=Release&labelColor=06599d&color=043b69)](https://github.com/DownMD/JL-Mihon/releases/latest)
[![License: Apache-2.0](https://img.shields.io/badge/License-Apache--2.0-0877d2?labelColor=27303D)](./LICENSE)

*Requires Android 8.0 or higher.*

</div>

---

## Features

JL-Mihon adds five Japanese-learning workflows on top of Mihon and Yomihon:

| Feature | Description |
| :--- | :--- |
| **1. JP/EN Companion Peek + dHash Auto-Align** | Link a Japanese chapter with its English counterpart and peek at the translated page in-reader. Automatic perceptual-hash (`dHash`) alignment keeps pages synced even when cover/credits pages differ, with manual offset controls. |
| **2. Background Pre-OCR & Chapter Recap** | Pre-OCR upcoming pages in the background so dictionary lookups feel instant as you read. Generates chapter recaps from cached OCR text to reinforce comprehension. |
| **3. AI Grammar Explainer & Immersion Stats** | Explain tricky sentences and grammar patterns directly from the reader using your own Gemini or OpenAI API key, and track pages read, lookups, and reading sessions on a visual Immersion Stats card. |
| **4. AnkiDroid Known-Word Underlines & Generated Furigana** | Sync known vocabulary from AnkiDroid to subtly underline words you already know or are learning, and generate furigana readings above kanji without relying on manual ruby tags. |
| **5. On-Device Offline OCR** | Fast, offline Japanese manga text detection and recognition powered by bundled TFLite models (`ocr_det`, `ocr_fast`, and `ocr`). |

---

## Screenshots

| Library | Settings → Japanese Learning |
| :---: | :---: |
| ![Library Dark](docs/qa/screenshots/01_library_dark.png) | ![Japanese Learning Settings](docs/qa/screenshots/settings_jl_top_dark_polished.png) |

| Companion Peek | Immersion Stats Card |
| :---: | :---: |
| ![Companion Peek](docs/qa/screenshots/reader_peek_dark.png) | ![Immersion Stats](docs/qa/screenshots/phase3_stats_card.png) |

---

## Quick-Start Setup

1. **Install the APK:** Download the latest release from [GitHub Releases](https://github.com/DownMD/JL-Mihon/releases/latest) (`arm64-v8a` for most modern phones, or `universal` if unsure).
2. **Add Manga (Local or Online):**
   - For local manga, select a storage folder during onboarding and place chapters under `<storage>/local/<Title>/<Chapter>/`.
   - For online manga, configure your preferred Mihon-compatible extension repositories.
3. **Offline Fast OCR:** On-device OCR models are bundled in the release APK. Open **Settings → Japanese Learning** to enable Background Pre-OCR or switch between fast/standard OCR engines.
4. **AI Grammar Explainer & Recap (Optional):** In **Settings → Japanese Learning**, enter your own **Gemini** or **OpenAI** API key. Keys are stored locally on your device.
5. **AnkiDroid Integration (Optional):** Install [AnkiDroid](https://github.com/ankidroid/Anki-Android), grant the AnkiDroid database permission when prompted in **Settings → Japanese Learning → AnkiDroid**, and select the deck/field to sync known words.

---

## Issues & Contributing

Before opening an issue, please search [existing issues](https://github.com/DownMD/JL-Mihon/issues).

---

## Credits & Licensing

JL-Mihon is licensed under the [Apache License 2.0](./LICENSE). It builds upon the work of:

- **[Mihon](https://github.com/mihonapp/mihon)** — the core open-source manga reader.
- **[Yomihon](https://github.com/yomihon/yomihon)** — upstream Japanese-learning fork and OCR foundation.
- **ML Models & Attribution:**
  - [MODEL_ATTRIBUTION.md](./MODEL_ATTRIBUTION.md) — manga OCR recognition models (`ocr/` and `ocr_fast/`).
  - [docs/models/ocr_det_attribution.md](./docs/models/ocr_det_attribution.md) — on-device text/panel detector model (`ocr_det/model.tflite`, AGPL-3.0 YOLO26 base model trained on `hal-utokyo/Manga109-s`).
