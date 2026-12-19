# Japanese Learning Fork — Product & Technical Specification (`spec.md`)

## 1. Project Overview
This project is a personal Android fork based on **Yomihon / Mihon** (Kotlin, Jetpack Compose, SQLDelight, multi-module architecture). The goal is to turn the manga reader into a low-friction Japanese immersion environment by adding:
1. **Mid-chapter JP ↔ EN switching** (Hold-to-Peek "X-Ray" & toggle) with page-offset alignment.
2. **Zero-latency OCR & frictionless AnkiDroid sentence mining** (Background Pre-OCR + End-of-Chapter Lookup Recap).
3. **Contextual AI grammar/slang explanations** and **character-count immersion analytics**.
4. **Automated page alignment (pHash)**, **known-word highlighting**, and **furigana controls**.

> **Note to Coding Agent (Google Antigravity):**
> Before planning or modifying any code, inspect the actual repository structure (`app`, `domain`, `data`, `core`, `presentation-core`, etc.), existing DI setup, SQLDelight schemas, and existing OCR/dictionary modules (if forked from Yomihon). Adapt class names, package paths, and DI bindings to match the existing codebase conventions. **Do not** break existing Mihon extension compatibility, reader modes, or backup/restore functionality.

---

## 2. Core UX & Engineering Principles
* **Zero Flow Interruption:** Core actions (peeking at English, looking up a word, logging a word for Anki) must take 1 tap or 1 press-and-hold.
* **Strict Phase Isolation:** Implement and verify **one phase at a time** on a dedicated Git branch. Do not scaffold later phases prematurely.
* **Graceful Fallbacks:** If no English companion exists, no API key is configured, or AnkiDroid is not installed, features must degrade silently without crashing or cluttering the reader UI.
* **Settings-Driven:** Every new feature must be toggleable under a dedicated **Settings → Japanese Learning** screen.

---

## 3. Feature Specifications (Phased Roadmap)

### Phase 1: Companion Manga Linking & Hold-to-Peek JP ↔ EN Switch (MVP)
**Goal:** Allow reading a Japanese raw chapter while instantly peeking at the corresponding English page without leaving the reader.

#### 1.1 Data Layer (`data` & `domain`)
* **Database Schema (`companion_manga.sq`):**
  * `companion_manga` table:
    * `primary_manga_id` (INTEGER, PRIMARY KEY, FK to `mangas._id` ON DELETE CASCADE)
    * `companion_manga_id` (INTEGER, NOT NULL, FK to `mangas._id` ON DELETE CASCADE)
    * `created_at` (INTEGER)
  * `chapter_page_offset` table:
    * `primary_chapter_id` (INTEGER, PRIMARY KEY)
    * `companion_chapter_id` (INTEGER, NOT NULL)
    * `page_offset` (INTEGER, DEFAULT 0) — represents `enIndex = jpIndex + page_offset`
* **Auto-Pairing (Same-Source, e.g., MangaDex):**
  * When opening a Japanese chapter (`lang == "ja"`), check if the same manga entry has a chapter with the matching `chapter_number` and `lang == "en"`.
* **Manual Companion Linking (Cross-Source Fallback):**
  * Add a **"Link English Companion"** action in the Manga Details screen overflow menu.
  * Opens a searchable picker of manga currently in the user's library (filtered or searchable by title) to pair a JP raw entry from one extension with an EN entry from another.
  * Match chapters between paired entries by normalized `chapter_number`.

#### 1.2 Reader Integration (`app`)
* **Background Companion Loader:**
  * In `ReaderViewModel`, when a JP chapter loads and a paired EN chapter exists, lazily fetch the EN chapter's `PageList` in a background coroutine (`Dispatchers.IO`) so it never delays JP page rendering.
  * Pre-cache the EN image for `currentPageIndex + page_offset` (and `±1` adjacent pages) when the feature is active.
* **Hold-to-Peek ("X-Ray") Interaction:**
  * Add a configurable trigger in the reader:
    1. **Toolbar Peek Button:** Press-and-hold swaps the active page image to the paired EN page; releasing immediately snaps back to the JP page.
    2. **Optional Tap-to-Toggle Mode:** Configurable in settings for users who prefer tapping to stay on EN until tapped again.
    3. **Optional Volume-Key Hold:** Long-pressing Volume Up/Down triggers Hold-to-Peek.
* **Manual Page-Offset Stepper:**
  * Scanlations frequently add credit pages or split spreads differently.
  * While peeking (or via a compact pill in the reader bottom bar), show a `-1 / +1` offset stepper (e.g., `EN Offset: +1`).
  * Adjusting the offset immediately swaps the displayed EN page and persists `page_offset` for that chapter in `chapter_page_offset`.

---

### Phase 2: Background Pre-OCR & End-of-Chapter Lookup Recap
**Goal:** Eliminate OCR loading spinners and remove the friction of stopping mid-chapter to create Anki flashcards.

#### 2.1 Background Pre-OCR (`app` & `domain`)
* Hook into the reader's `ChapterLoader` page-ready lifecycle.
* Whenever the user views `page N`, silently enqueue `page N + 1` and `page N + 2` for on-device OCR on `Dispatchers.Default` (low priority, cancellable on fast scrolling).
* Store extracted text + normalized bounding boxes in a bounded in-memory LRU cache (e.g., last 10–15 pages) keyed by `(chapterId, pageIndex)`.
* When the user invokes OCR on the current page, serve immediately from cache if available.

#### 2.2 Session Lookup Logger & End-of-Chapter Recap (`app`)
* **Passive Logging:**
  * Maintain an in-memory `List<LookupEntry>` in `ReaderViewModel` scoped to the active chapter session.
  * Every time the user taps a word in the built-in dictionary popup, silently record:
    * `word` (dictionary form & surface form)
    * `reading` (kana / furigana)
    * `definition` (primary gloss)
    * `sentence` (full OCR'd text of the active speech bubble)
    * `croppedPanelPath` (temporary cached crop of the panel/region around the bubble)
* **End-of-Chapter Recap Modal (`ChapterRecapSheet`):**
  * When the user finishes a chapter (reaches the transition screen) and `lookupList.isNotEmpty()`, display a Jetpack Compose bottom sheet/dialog:
    * Header: *"You looked up X words this chapter"*
    * List of looked-up words with thumbnail preview, sentence context, and checkboxes (all checked by default, or user-selectable).
    * Primary CTA: **"Send Selected to AnkiDroid"**
    * Secondary CTA: **"Dismiss"**
* **AnkiDroid Batch Export (`data`):**
  * Integrate with AnkiDroid's official `ContentProvider` API (`com.ichi2.anki.api.AddContentApi`).
  * Allow the user to map target **Deck**, **Note Type**, and **Fields** (`Word`, `Reading`, `Meaning`, `Sentence`, `Image`) in **Settings → Japanese Learning → AnkiDroid**.

---

### Phase 3: Contextual AI Grammar Explainer & Immersion Analytics
**Goal:** Help intermediate learners decode heavy contractions, slang, and dropped subjects, and track real reading volume.

#### 3.1 "Explain This Bubble" LLM Integration (`data`, `domain`, `app`)
* **UI Entry Point:** Add an **"Explain"** button/tab inside the existing OCR/dictionary popup sheet.
* **Context Assembly:**
  * Gather the active speech bubble's OCR text plus up to 2 spatially nearest neighbor bubbles on the same page (to provide subject/conversational context).
* **LLM Client (`data`):**
  * Build a lightweight `OkHttp` client supporting:
    1. **Gemini API** (default model: `gemini-2.5-flash` or user-editable model string, authenticated via user-supplied Google AI Studio API key stored securely in encrypted preferences).
    2. **Custom OpenAI-Compatible Endpoint** (optional, for local Ollama/LM Studio servers).
  * System prompt constraint: *"Explain the grammar, contractions, slang, and implied subject of the target Japanese manga bubble in 2–4 concise bullet points. Keep it brief and practical for a Japanese learner."*
* **UI Rendering:** Stream or display the concise explanation inside the dictionary bottom sheet with a loading indicator and error fallback.

#### 3.2 Character-Count Immersion Stats (`data` & `app`)
* **Database Schema (`immersion_stats.sq`):**
  * `daily_immersion_stats` table:
    * `date_epoch_day` (INTEGER, PRIMARY KEY)
    * `characters_read` (INTEGER, DEFAULT 0)
    * `pages_read` (INTEGER, DEFAULT 0)
    * `lookups_count` (INTEGER, DEFAULT 0)
    * `reading_time_ms` (INTEGER, DEFAULT 0)
* **Tracking Logic:**
  * When a user stays on a JP page for `>= 3 seconds` and OCR text is available in cache, count Japanese characters matching Unicode ranges for Hiragana (`\u3040-\u309F`), Katakana (`\u30A0-\u30FF`), and CJK Unified Ideographs (`\u4E00-\u9FFF`).
  * Deduplicate per `(chapterId, pageIndex)` per session so flipping back and forth does not double-count.
* **Stats UI:** Add a compact **Japanese Immersion** card to the existing Stats screen showing today's characters read, 7-day streak/total, and total lookups.

---

### Phase 4: Smart Alignment & Visual Reading Aids
**Goal:** Automate page alignment and add visual scaffolding for kanji and vocabulary retention.

#### 4.1 Perceptual Hash (pHash) Auto-Alignment (`domain`)
* Implement a lightweight 64-bit perceptual hash (`dHash` or `pHash` via 8x8/32x32 grayscale downsampling + DCT/gradient comparison) in pure Kotlin (`Dispatchers.Default`).
* When a paired EN chapter loads and no manual `page_offset` exists yet:
  * Compute hashes for the first 5–8 pages of both JP and EN chapters.
  * Find the integer offset `k` in `[-3, +5]` that minimizes average Hamming distance across matched pairs.
  * Auto-apply `k` as the chapter's `page_offset` (still overridable via the Phase 1 `-1 / +1` stepper).

#### 4.2 Known-Word Highlighting (`data`, `domain`, `app`)
* **Sync Engine:**
  * Local `known_words` SQLite table (`word TEXT PRIMARY KEY`, `status INTEGER` — Known / Learning).
  * Sync source 1: Pull vocabulary from a user-selected AnkiDroid deck/field via `ContentProvider`.
  * Sync source 2 (optional): Import via JPDB API key.
* **Visual Overlay:**
  * In `OcrOverlayView`, tokenize cached OCR text and draw subtle, low-opacity underlines beneath unknown or learning words (color-coded, toggleable in reader settings).

#### 4.3 Furigana Controls (`app`)
* **Furigana Blur (Kanji Recall Mode):** Optional reader toggle that detects small kana strips adjacent to kanji bounding boxes in `OcrOverlayView` and applies a subtle blur/mask until tapped.
* **Generated Furigana Overlay:** Optional toggle for seinen/no-furigana manga that renders small ruby readings above kanji bounding boxes using the dictionary/OCR reading.

---

### Phase 5: On-Device Local Text Detection (`DetOcrEngine`)
**Goal:** Replace upstream Yomihon's `UnavailableDetOcrEngine` stub in `OcrRepositoryImpl` with a bundled/on-device LiteRT text-region detector so full-page OCR and Phase 2 background pre-OCR work 100% offline without falling back to Glens or OwOCR.

#### 5.1 Local Detection Engine (`data`)
* Bundle or load a LiteRT-compatible manga text/bubble detection model (e.g., quantized comic-text-detector / DBNet) and implement `DetOcrEngine.detectTextRegions(bitmap)` to return normalized `OcrBoundingBox` regions ordered for manga reading flow.
* Replace `UnavailableDetOcrEngine()` in `OcrRepositoryImpl.detectionEngine()` when the local model is present, while keeping graceful fallback to Glens/OwOCR only if explicitly enabled by the user or if LiteRT initialization fails.
* Verify latency, peak RAM, and bounding-box accuracy on `workout_phone` against real Japanese manga pages.

---

## 4. Settings Screen Specification
Add **Settings → Japanese Learning** containing:
* **Bilingual Peek:**
  * Enable JP ↔ EN Companion Mode (Toggle)
  * Interaction Mode (`Hold to Peek` / `Tap to Toggle`)
  * Volume-Key Hold to Peek (Toggle)
  * Auto-Align Pages with pHash (Toggle — Phase 4)
* **OCR & Mining:**
  * Background Pre-OCR Next 2 Pages (Toggle)
  * Show End-of-Chapter Lookup Recap (Toggle)
  * AnkiDroid Deck & Field Mapping (Sub-screen)
* **AI Grammar Explainer:**
  * Provider (`Gemini API` / `Custom OpenAI-Compatible`)
  * API Key (Masked input) & Model Name
* **Reading Aids & Stats:**
  * Track Japanese Character Count (Toggle)
  * Known-Word Underlines & Sync Now (Phase 4)
  * Furigana Mode (`Off` / `Blur Existing` / `Overlay Generated` — Phase 4)

---

## 5. Agent Execution Protocol (For Google Antigravity)
1. **Discovery First:** Before writing code for any phase, inspect the repo's Gradle setup, SQLDelight file locations, DI framework, and existing reader/OCR classes.
2. **Plan Before Editing:** Produce an Implementation Plan listing exact files to create/modify for the current phase only, and wait for user approval.
3. **Incremental Verification:** After implementing a phase, run `./gradlew :app:assembleDebug` (or the repo's equivalent debug build task) and fix any compilation or lint errors before finishing.
4. **Git Hygiene:** Keep changes modular and clean so the user can commit after each verified phase.