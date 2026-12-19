# Phase 2: Background Pre-OCR & End-of-Chapter Lookup Recap

*   **Author:** DownMD
*   **Status:** Proposed
*   **Date:** 2026-12-04

--------------------------------------------------------------------------------

## Overview

Reading raw Japanese manga for language immersion requires frequent dictionary lookups and optional flashcard creation in AnkiDroid. Today in Yomihon (this Mihon-based fork), unless the user manually queues an entire chapter for OCR scanning ahead of time, looking up an unknown word requires entering manual OCR selection mode, dragging a box over the speech bubble, waiting for recognition to finish, and—if the user wants to mine the word—tapping to export a card mid-page, which breaks reading flow.

Phase 2 introduces two coordinated capabilities on top of Yomihon's existing OCR cache and AnkiDroid integration:

1.  **Background Pre-OCR:** While the user reads page `N`, the reader silently pre-scans pages `N + 1` and `N + 2` in the background at low priority so that speech-bubble tap overlays are ready before the user turns the page.
2.  **Session Lookup Logger & End-of-Chapter Recap:** Every dictionary lookup made during a chapter is recorded passively in memory with its sentence context and cropped panel image. When the user finishes the chapter, a recap sheet lists all looked-up words so the user can review them and batch-export the selected words to AnkiDroid in one action.

## The Problem

Two friction points interrupt Japanese manga immersion in the current reader:

1.  **Unprepared pages force manual box-dragging and wait times:** Yomihon already supports tap-to-lookup overlays for pages stored in its OCR cache, and supports queuing full chapters in the background via `OcrScanManager`. However, when a user opens a chapter without pre-scanning it first, pages have no cached OCR regions. The user must switch into manual OCR drag mode on every unfamiliar bubble and wait for recognition to complete.
2.  **Mid-chapter AnkiDroid mining breaks reading momentum:** Exporting words one by one from the dictionary sheet while reading forces the learner to decide on card creation, wait for optional image cropping or audio prefill, and dismiss feedback toasts in the middle of a scene. Many learners skip mining altogether because stopping mid-chapter disrupts comprehension and enjoyment.
3.  **Reinventing existing infrastructure creates drift:** Yomihon already has a persistent OCR cache (`OcrCacheStore`), prioritized OCR task queue (`PrioritizedTaskQueue`), full AnkiDroid deck/model/field settings (`SettingsAnkiScreen`), and card builder (`DictionaryTermCard`). Duplicating these subsystems would split user configuration and double maintenance cost.

Phase 2 solves these problems by reusing Yomihon's existing OCR and AnkiDroid pipelines to pre-populate page OCR two pages ahead and defer AnkiDroid card creation to a single batch review at chapter end.

## Goals

*   **Look-ahead Pre-OCR (`N + 1`, `N + 2`):** When enabled in settings and the user views page `N`, automatically enqueue pages `N + 1` and `N + 2` for full-page OCR at lower priority than manual OCR and explicit chapter scans, cancelling stale work on fast page flips and skipping pages that are already cached.
*   **Immediate overlay readiness:** When pre-OCR finishes for a page, make its cached OCR regions available for tap-to-lookup in the reader—including refreshing the active page holder if the user already turned to that page before scanning finished.
*   **Passive per-chapter lookup logging:** Automatically record words looked up in the reader's dictionary overlay during the active chapter (expression, reading, primary definition/glossary data, full bubble sentence, and panel crop), deduplicated within the chapter session.
*   **End-of-Chapter Recap & Batch AnkiDroid Export:** When the user finishes a chapter and has at least one logged lookup (and recap is enabled), show a Compose bottom sheet (`ChapterRecapSheet`) displaying thumbnails, sentences, and selectable checkboxes (all checked by default) with **"Send Selected to AnkiDroid"** and **"Dismiss"** actions.
*   **Reuse existing Yomihon infrastructure:** Reuse `OcrRepository`, `AnkiDroidRepository`, `AnkiDroidPreferences`, `DictionaryTermCard`, `OcrPageBitmapDecoder`, `ImageSaver`, and `SettingsAnkiScreen` rather than creating parallel OCR caches, image pipelines, or duplicate AnkiDroid configuration screens.
*   **Silent degradation & settings control:** Expose toggles for Background Pre-OCR (opt-in, default off), End-of-Chapter Lookup Recap, and a direct link to AnkiDroid Deck & Field Mapping under **Settings → Japanese Learning**. Fail silently without crashing or blocking reading when offline, when local full-page detection is unavailable and fallback is disabled, or when AnkiDroid is not installed / permission is denied.

## Non-Goals

*   **Local on-device text-region detection model:** `OcrRepositoryImpl` currently has `UnavailableDetOcrEngine` for local detection. Implementing a new local detection model is out of scope for Phase 2; pre-OCR delegates to `OcrRepository.scanPage()` using the user's configured OCR engine and fallback rules.
*   **Persistent cross-session lookup history:** Lookup entries are scoped to the active chapter reading session in memory and are cleared when the chapter changes or the reader closes. Persisting lookup history to SQLite is out of scope.
*   **Batch audio prefilling during recap export:** Audio prefill remains part of immediate single-card export in `DictionarySearchScreenModel`; batch recap export omits network audio downloads to keep export latency bounded and avoid adding audio dependencies to `ReaderViewModel`.
*   **AI grammar explanations or character-count immersion analytics** (deferred to Phase 3).
*   **Perceptual-hash (pHash) page alignment, known-word highlighting, or furigana controls** (deferred to Phase 4).
*   **Replacing or removing single-card Anki export:** Users can still export an individual word immediately from the dictionary overlay if they choose.
*   **Backup & restore changes:** No new database tables are introduced for backup/restore in Phase 2.

## Open Questions

None. All Phase 2 architectural and review questions have been resolved.

## Critical User Journeys (CUJs)

### CUJ 1: Zero-Spinner Tap-to-Lookup via Background Pre-OCR
*   **Given**: Background Pre-OCR is enabled in **Settings → Japanese Learning**, the user has a working full-page OCR path configured (`GLENS`, `OWOCR`, or local model with fallback enabled), and the user opens an uncached Japanese chapter at page 1.
*   **When**: The user reads page 1 while background pre-OCR scans page 2, then flips to page 2 and taps a Japanese speech bubble.
*   **Then**: Page 2's OCR regions are already cached in `OcrCacheStore`, and tapping the speech bubble opens the dictionary overlay with no OCR loading spinner.

### CUJ 2: Fast Scrolling Does Not Stall Manual OCR or Reading
*   **Given**: Background Pre-OCR is enabled and the user flips rapidly through pages 1 → 10.
*   **When**: The user stops on page 10 and triggers manual region OCR on a bubble that has not been pre-scanned yet.
*   **Then**: Pending pre-OCR work for skipped pages (2–9) is cancelled and tombstoned before dequeue, and manual region OCR runs at `HIGH` priority ahead of any queued pre-OCR work for pages 11–12.

### CUJ 3: End-of-Chapter Recap & Batch AnkiDroid Export
*   **Given**: End-of-Chapter Lookup Recap is enabled, AnkiDroid is installed with permission granted and deck/field mappings configured in **Settings → AnkiDroid**, and the user looked up 4 words during Chapter 5.
*   **When**: The user finishes the last page of Chapter 5 and reaches the next-chapter transition screen (or advances directly to Chapter 6 when chapter transitions are disabled).
*   **Then**: `ChapterRecapSheet` opens showing *"You looked up 4 words this chapter"* with each word's reading, primary gloss, sentence context, cropped panel thumbnail, and a checked checkbox. The user unchecks 1 word and taps **"Send Selected to AnkiDroid"**. The 3 selected notes are exported to AnkiDroid using the user's configured deck, note type, and field mappings, a summary toast reports the result, and the sheet dismisses.

### CUJ 4: Graceful Degradation When AnkiDroid Is Unavailable
*   **Given**: End-of-Chapter Lookup Recap is enabled, the user looked up 3 words during a chapter, and AnkiDroid is either not installed or database permission is not granted.
*   **When**: The user finishes the chapter and taps **"Send Selected to AnkiDroid"** in `ChapterRecapSheet`.
*   **Then**: The app does not crash; it shows an AnkiDroid-unavailable toast and closes the sheet without altering reader state.

--------------------------------------------------------------------------------

## Technical Plan (Architecture)

Phase 2 extends Yomihon's existing reader, OCR, and AnkiDroid layers across `domain`, `data`, and `app`, isolating Phase 2 reader orchestration into two controllers (`ReaderPreOcrController` and `SessionLookupController`) owned by `ReaderViewModel` (mirroring Phase 1's `CompanionPeekController`).

### High-Level Component Architecture

```mermaid
flowchart TD
    subgraph Reader["app: Reader Layer"]
        RV["ReaderActivity + PagerViewer / WebtoonViewer"]
        RVM["ReaderViewModel"]
        PRE["ReaderPreOcrController"]
        LOG["SessionLookupController"]
        RECAP["ChapterRecapSheet (Compose)"]
        PH["PagerPageHolder / WebtoonPageHolder"]
        DSM["DictionarySearchScreenModel"]
    end

    subgraph Domain["domain: Interactors & Contracts"]
        SCAN["ScanPageOcr (OcrScanPriority)"]
        GETC["GetCachedPageOcr"]
        ADDB["AddDictionaryCards"]
        JLP["JapaneseLearningPreferences"]
    end

    subgraph Data["data: OCR & AnkiDroid"]
        OCR["OcrRepositoryImpl + PrioritizedTaskQueue (HIGH/NORMAL/LOW)"]
        CACHE["OcrCacheStore (ocr_cache.db)"]
        ANKI["AnkiDroidRepositoryImpl (AddContentApi)"]
    end

    RV -->|"onPageSelected(page)"| RVM
    RV -->|"onChapterTransitionSelected(Next)"| RVM
    RVM --> PRE
    RVM --> LOG
    PRE -->|"check cache"| GETC
    PRE -->|"scan N+1, N+2 (LOW)"| SCAN
    SCAN --> OCR
    GETC --> OCR
    OCR --> CACHE
    OCR -->|"cachedPageUpdates SharedFlow"| PH
    PH -->|"reload overlay if page visible"| CACHE

    DSM -->|"Event.SearchResolved"| RV
    RV -->|"recordLookup(...)"| LOG
    DSM -->|"Event.AnkiCardAdded"| LOG
    RVM -->|"Dialog.ChapterRecap(snapshot)"| RECAP
    RECAP -->|"Send Selected"| ADDB
    ADDB --> ANKI
```

---

### 1. Background Pre-OCR (`ReaderPreOcrController` + `OcrRepository`)

#### 1.1 Priority Isolation & Safe Cancellation in `PrioritizedTaskQueue` and `OcrRepository`
Yomihon's `OcrRepositoryImpl` serializes OCR engine calls through `PrioritizedTaskQueue` with `HIGH` (manual `recognizeText`) and `NORMAL` (explicit chapter scans). Phase 2 extends this queue with two invariants:
*   **Three-tier priority (`HIGH` > `NORMAL` > `LOW`):** Speculative pre-OCR submits at `OcrScanPriority.LOW` (mapped to `PrioritizedTaskQueue.Priority.LOW`), which is dequeued only when `HIGH` and `NORMAL` queues are empty. All fallback paths (`scanLocalOrFallback`, `scanOwOcrOrFallback`, and both `submitTask` steps in `scanLocally`) forward the caller's priority so `LOW` work never escalates on fallback.
*   **Cancellation-safe bitmap ownership:** `PrioritizedTaskQueue.submit()` cancels its `CompletableDeferred` when the awaiting caller is cancelled so abandoned pre-OCR tasks are tombstoned before dequeue. `OcrRepositoryImpl.scanPage()` moves `OcrImage.useBitmap` **inside** `submitTask` (matching `recognizeText`), ensuring a cancelled caller can never recycle a `Bitmap` while the worker is using or about to use it.

#### 1.2 Live Cache-Update Notification for Visible Pages
`OcrRepository` exposes `val cachedPageUpdates: SharedFlow<Pair<Long, Int>>`, emitted by `OcrRepositoryImpl` after `cacheStore.upsert(result)` succeeds. Both `PagerPageHolder` and `WebtoonPageHolder` collect `cachedPageUpdates` as a sibling coroutine inside their existing `loadPageAndProcessStatus()` `supervisorScope`, refreshing `loadCachedOcrResult()` whenever the currently displayed `(chapterId, pageIndex)` completes scanning.

#### 1.3 Look-Ahead Scheduling (`ReaderPreOcrController`)
Owned by `ReaderViewModel` and cleaned up in `onCleared()`:
*   **Guards:** Skips execution when `backgroundPreOcrEnabled` is `false`, when `source == null`, or when `source !is LocalSource && source.lang != "ja"` (explicitly skipping `"all"` multi-language sources to avoid wasted requests on non-Japanese entries).
*   **Per-Page Window & Serialized Decoding:** Tracks active jobs per `(chapterId, pageIndex)` so advancing from `N` to `N + 1` cancels only jobs outside `{N + 1, N + 2}` while preserving an in-flight scan for `N + 2`. New page scheduling is debounced, and decode + scan is serialized via a `Mutex` (with stream/bitmap decode on `Dispatchers.IO`) so peak memory never holds two full-page `ARGB_8888` bitmaps simultaneously.
*   **Session Circuit Breaker:** Terminal capability errors (`DetectionUnavailable`, `InitializationError`) trip a session-scoped `disabledForSession` flag; transient errors (`ConnectionError`, `OutOfMemoryError`) set a fixed 30 s cooldown so offline or unconfigured sessions stop churning CPU on every page turn.

---

### 2. Passive Session Lookup Logger (`SessionLookupController`)

#### 2.1 Data Model (`ChapterLookupEntry`)
Scoped strictly in memory to the active chapter reading session:

```kotlin
data class ChapterLookupEntry(
    val key: String,                     // "$expression|$reading"
    val chapterId: Long,
    val expression: String,
    val reading: String,
    val surfaceForm: String,
    val primaryGloss: String,            // Plain-text summary for recap UI
    val sentence: String,                // Full OCR bubble text
    val croppedPanelUri: String,         // FileProvider content:// URI (or "")
    val termCard: DictionaryTermCard,    // Full card for AnkiDroid batch export
    val alreadyInAnki: Boolean = false,  // Captured at lookup time if known
)
```

#### 2.2 Event-Driven Passive Logging Flow
*   **Context Carried on `Dialog.OcrResult`:** `ReaderViewModel.Dialog.OcrResult` carries `boundingBox: OcrBoundingBox?` and `pageIndex: Int?` populated from `selection.boundingBox` and `selection.page.pageIndex` in `ReaderActivity.showOcrResult(selection)` regardless of `POPUP` vs `SHEET` presentation mode (so `SHEET` mode no longer loses `boundingBox` when `activeOcrOverlaySession` is cleared).
*   **One-Shot Event Emission:** When `DictionarySearchScreenModel.search()` resolves non-empty results, it emits a one-shot `Event.SearchResolved` carrying `query`, `highlightRange`, `primaryGroup`, `termMetaMap`, `dictionaries`, and whether `expression` is in `existingTermExpressions`. `ReaderActivity` collects `dictionarySearchScreenModel.events` in a lifecycle coroutine (not inside a Compose `LaunchedEffect`), verifies `event.query == dialog.queryText`, builds the `DictionaryTermCard` via a shared helper, derives `sentence` (`event.query` if distinct from `expression`) and `surfaceForm` (`event.query.substring(start, end)`), and calls `viewModel.recordLookup(...)`.
*   **Deduplication & Mid-Chapter Export Exclusion:** `SessionLookupController` returns immediately if `!chapterRecapEnabled()`. It deduplicates by `"$expression|$reading"` and excludes keys added to `manuallyExportedKeys` when `DictionarySearchScreenModel` emits `Event.AnkiCardAdded(expression, reading)`.

#### 2.3 Panel Crop Capture & Bounded Snapshot Wait
*   For cached-page lookups (`boundingBox != null`), `SessionLookupController` asynchronously crops a padded region around `boundingBox` from `page.stream` on `Dispatchers.IO`, reusing `OcrPageBitmapDecoder` region/fallback helpers and saving via `ImageSaver` (`Location.Cache`) / `File.getUriCompat` under `cacheDir/jl_recap_crops/`.
*   For manual drag-OCR lookups (`boundingBox == null`), it falls back to `viewModel.getCurrentPageUri()`.
*   When snapshotting at chapter end, `SessionLookupController.consumeSnapshotIfEligible(chapterId)` awaits any still-pending crop jobs for that chapter with a bounded `withTimeoutOrNull(1_500L)` before returning the immutable `List<ChapterLookupEntry>`. `Dialog.ChapterRecap` therefore stays strictly immutable without live-patching callbacks.
*   Temporary crop files are deleted when `ChapterRecapSheet` is dismissed/exported and in `SessionLookupController.cleanup()` (`ReaderViewModel.onCleared()`).

---

### 3. End-of-Chapter Recap Trigger & UI (`ChapterRecapSheet`)

#### 3.1 Chapter-End Triggers & Session Reset
*   **Trigger A (`ChapterTransition.Next`):** `PagerViewer.onTransitionSelected` and `WebtoonViewer.onTransitionSelected` call `activity.onChapterTransitionSelected(transition)` → `viewModel.onChapterTransitionSelected(transition)`. When `transition is ChapterTransition.Next`, `ReaderViewModel` invokes `maybeShowChapterRecap(transition.from)`.
*   **Trigger B (Direct Forward Page Advance):** In `ReaderViewModel.onPageSelected(page)`, when `selectedChapter != getCurrentChapter()` and `selectedChapter == state.value.viewerChapters?.nextChapter`, `ReaderViewModel` invokes `maybeShowChapterRecap(previousChapter)` before advancing.
*   **Session Reset (Including Toolbar Navigation):** `ReaderViewModel.init` observes `state.map { it.viewerChapters?.currChapter }.distinctUntilChanged()` (matching `CompanionPeekController`) and calls `sessionLookupController.onActiveChapterChanged(chapter.chapter.id)`. Toolbar `loadNextChapter()` / `loadPreviousChapter()` jumps therefore reset the lookup session silently without opening `ChapterRecapSheet`.
*   `shownRecapChapterIds` prevents showing the recap more than once per chapter.

#### 3.2 `ChapterRecapSheet` UI
A Jetpack Compose `ModalBottomSheet` rendered in `ReaderActivity` when `state.dialog is ReaderViewModel.Dialog.ChapterRecap`, showing the word count header, Select All / Deselect All toggle, scrollable list of `ChapterLookupEntry` rows (checkbox defaulting checked unless `alreadyInAnki == true`, optional thumbnail, expression/reading, primary gloss, sentence), and footer with **"Send Selected to AnkiDroid (N)"** and **"Dismiss"**.

---

### 4. AnkiDroid Batch Export (`AnkiDroidRepository.addCards`)

`AnkiDroidRepository` adds `BatchResult` and `suspend fun addCards(cards: List<DictionaryTermCard>): BatchResult`, wrapped by `AddDictionaryCards`. `AnkiDroidRepositoryImpl` shares a single private deck/model/field resolution helper across `addCard`, `findExistingNotes`, and `addCards`. For `addCards`, it validates availability/permission once, resolves deck/model/fields once, checks existing duplicates via `api.findDuplicateNotes` plus an in-batch seen-expressions set, imports media with collision-safe monotonic filenames, inserts non-duplicate notes via `api.addNote`, and returns exact `addedCount`, `duplicateCount`, `failedCount`, and `notAvailable` status.

---

### 5. Settings Integration (`SettingsJapaneseLearningScreen`)

*   Extend `JapaneseLearningPreferences` with `backgroundPreOcrEnabled()` (default `false`, opt-in) and `chapterRecapEnabled()` (default `true`).
*   Add an **"OCR & Mining"** `PreferenceGroup` in `SettingsJapaneseLearningScreen` with switches for both preferences and a **"AnkiDroid Deck & Field Mapping"** entry pushing `SettingsAnkiScreen` via `LocalNavigator.currentOrThrow.push(SettingsAnkiScreen)`.

--------------------------------------------------------------------------------

## Risks & Mitigations

| Risk | Impact | Mitigation |
| :--- | :--- | :--- |
| **Remote OCR Privacy & Metered Data Usage** | Because `OcrRepositoryImpl` currently uses `UnavailableDetOcrEngine` for local detection, `scanPage()` falls back to `GlensOcrEngine` (network) or uses `OWOCR`, transmitting unviewed pages over the network. | Default `backgroundPreOcrEnabled` to `false` (explicit user opt-in), restrict pre-OCR strictly to `source.lang == "ja"` and `LocalSource` (skipping `"all"` and non-Japanese sources), and note network usage in the setting subtitle. |
| **Unbounded `ocr_cache.db` Disk Growth** | Writing pre-OCR results to persistent `OcrCacheStore` accumulates SQLite rows over time without automatic LRU eviction. | Explicitly accepted trade-off for Phase 2 to avoid duplicating storage; users can clear cached OCR data using Yomihon's existing OCR cache management setting. |
| **Peak RAM Spikes from Full-Page Bitmap Decoding** | Decoding multiple full-resolution `ARGB_8888` manga pages concurrently alongside reader rendering can trigger OOM on low-RAM devices. | Serialize decode+scan via a `Mutex` in `ReaderPreOcrController`, move `OcrImage.useBitmap` inside `submitTask`, recycle bitmaps immediately in `finally`, and apply a 30 s cooldown on `OutOfMemoryError`. |
| **Cancelled Pre-OCR Operating on Recycled Bitmaps** | Without queue cancellation support, cancelling a pre-OCR coroutine recycles the bitmap while the queued task still executes. | Cancel `CompletableDeferred` on caller `CancellationException` in `PrioritizedTaskQueue.submit()` and keep `useBitmap` scoped inside the worker lambda. |
| **Orphaned Panel Crop Files on Process Death** | App termination while a chapter session is active can leave JPEGs in `cacheDir/jl_recap_crops/`. | Cap crops at `1080 px` JPEG (`quality = 85`), delete on dismiss/export/`onCleared()`, and sweep stale files in `jl_recap_crops/` on `SessionLookupController` initialization. |

--------------------------------------------------------------------------------

## Alternatives Considered

### Alternative A: Separate Bounded In-Memory LRU Cache (10–15 Pages) Instead of `OcrCacheStore`
*   **Pros:** Bounded memory footprint with zero disk I/O during a reading session.
*   **Cons:** Duplicates Yomihon's existing `OcrCacheStore` (`ocr_cache.db`) that `PagerPageHolder` and `WebtoonPageHolder` already read; loses pre-OCR results when the user closes and reopens a chapter; introduces cache-coherence logic between two stores.
*   **Reason for Rejection:** Writing exclusively through Yomihon's existing `OcrCacheStore` reuses the existing reader overlay pipeline, persists results across reader sessions, and avoids maintaining a parallel cache.

### Alternative B: Single Cancellable `lookaheadJob` per Page Turn Instead of Per-Page Windowed Jobs
*   **Pros:** Simpler job lifecycle (one `Job?` field cancelled and replaced on every `onPageSelected`).
*   **Cons:** When reading sequentially from page `N` to `N + 1`, cancelling the single job aborts any in-progress OCR scan for page `N + 2` and forces it to restart from scratch, wasting CPU, battery, and network calls.
*   **Reason for Rejection:** Tracking jobs in `Map<Pair<Long, Int>, Job>` and cancelling only keys outside the new `{N + 1, N + 2}` window preserves in-flight work during normal sequential reading.

### Alternative C: Explicit "Bookmark for Recap" Button Instead of Passive Lookup Logging
*   **Pros:** Recap list contains only words the user consciously flagged, avoiding noise from accidental taps or already-known words.
*   **Cons:** Adds an extra tap to every lookup during reading, recreating the mid-chapter mining friction Phase 2 is meant to eliminate.
*   **Reason for Rejection:** Passive logging of the primary resolved term (deduplicated per chapter and excluding mid-chapter manual Anki exports) keeps reading uninterrupted while `ChapterRecapSheet` checkboxes let users drop unwanted entries in one review pass.

### Alternative D: Triggering `ChapterRecapSheet` Only on `ChapterTransition.Next`
*   **Pros:** Single trigger point in `PagerViewer` and `WebtoonViewer` with no interaction with `onPageSelected` chapter switching.
*   **Cons:** When `alwaysShowChapterTransition` is disabled and the next chapter is preloaded, Mihon skips the transition view and advances directly to page 0 of the next chapter, causing the recap sheet to never appear.
*   **Reason for Rejection:** Triggering on both `ChapterTransition.Next` and direct forward chapter advances (guarded by `shownRecapChapterIds` and snapshotting before resetting the session list) ensures consistent behavior regardless of the user's transition setting.

### Alternative E: Building a New AnkiDroid Deck/Field Mapping Screen Under `SettingsJapaneseLearningScreen`
*   **Pros:** Keeps all Japanese Learning settings visually self-contained in one file.
*   **Cons:** Duplicates `SettingsAnkiScreen` and `AnkiSettingsScreenModel`, which already configure AnkiDroid deck, note type, field mappings, audio prefill, and media options via `AnkiDroidPreferences`.
*   **Reason for Rejection:** Reusing `SettingsAnkiScreen` via a navigation entry in `SettingsJapaneseLearningScreen` preserves a single source of truth and eliminates duplicate maintenance.

### Alternative F: Single `AddContentApi.addNotes()` Call vs. Single-Resolution Per-Note Loop
*   **Pros:** One ContentProvider bulk insert call for all selected notes.
*   **Cons:** `addNotes()` returns only a total inserted count without per-note status, making it harder to report partial failures cleanly alongside duplicate filtering and per-card media import.
*   **Reason for Rejection:** Resolving deck, model, fields, and duplicates once per batch and inserting non-duplicate notes via `api.addNote()` keeps IPC overhead low for chapter-sized batches (typically 1–30 words) while providing exact `addedCount`, `duplicateCount`, and `failedCount` totals.

--------------------------------------------------------------------------------

## Non-Functional Requirements

*   **Performance & Memory:** Pre-OCR bitmaps are decoded on `Dispatchers.IO`, serialized one page at a time, and recycled in `finally`. Panel crops are capped at `1080 px` JPEG (`quality = 85`) in `cacheDir/jl_recap_crops/` and cleaned up on sheet dismiss/export and `ReaderViewModel.onCleared()`.
*   **Priority & Responsiveness:** Queued `LOW` pre-OCR tasks are never dequeued ahead of pending `HIGH` or `NORMAL` tasks, and pre-OCR skips non-Japanese and `"all"` sources (`source !is LocalSource && source.lang != "ja"`).
*   **Graceful Degradation:** Pre-OCR failures are caught and logged at `DEBUG` with session circuit breaking/cooldown so they do not surface UI errors or abort reading. Batch AnkiDroid export returns `BatchResult(notAvailable = true)` when AnkiDroid is uninstalled or permission is missing.
*   **Backward Compatibility:** `OcrRepository.scanPage` defaults `priority = OcrScanPriority.NORMAL` so existing callers (`OcrChapterScanner`, tests) remain compatible. No existing Mihon reader modes, extension APIs, or backup/restore schemas are altered.

--------------------------------------------------------------------------------

## Detailed Implementation Plan

The implementation is partitioned into four incremental phases; each phase leaves the project buildable and testable.

### Phase A: Domain Contracts & Data Repositories

#### 1. `domain/src/main/java/mihon/domain/ocr/model/OcrModels.kt` (Modify)
*   **Type / Scope**: Domain Model
*   **Proposed Changes**: Add `enum class OcrScanPriority { NORMAL, LOW }`.

#### 2. `domain/src/main/java/mihon/domain/ocr/repository/OcrRepository.kt` (Modify)
*   **Type / Scope**: Domain Repository Contract
*   **Proposed Changes**:
    *   Add `val cachedPageUpdates: SharedFlow<Pair<Long, Int>>`.
    *   Add `priority: OcrScanPriority = OcrScanPriority.NORMAL` parameter to `scanPage(...)`.

#### 3. `domain/src/main/java/mihon/domain/ocr/interactor/ScanPageOcr.kt` (Modify)
*   **Type / Scope**: Domain Interactor
*   **Proposed Changes**: Add `priority: OcrScanPriority = OcrScanPriority.NORMAL` parameter to `await(...)` and forward to `ocrRepository.scanPage(...)`.

#### 4. `domain/src/main/java/mihon/domain/ankidroid/repository/AnkiDroidRepository.kt` (Modify)
*   **Type / Scope**: Domain Repository Contract
*   **Proposed Changes**:
    *   Add `data class BatchResult(val addedCount: Int = 0, val duplicateCount: Int = 0, val failedCount: Int = 0, val notAvailable: Boolean = false)`.
    *   Add `suspend fun addCards(cards: List<DictionaryTermCard>): BatchResult`.

#### 5. `domain/src/main/java/mihon/domain/ankidroid/interactor/AddDictionaryCards.kt` (Create)
*   **Type / Scope**: Domain Interactor
*   **Proposed Changes**: Interactor wrapping `AnkiDroidRepository.addCards(cards: List<DictionaryTermCard>): AnkiDroidRepository.BatchResult`.

#### 6. `domain/src/main/java/mihon/domain/companion/service/JapaneseLearningPreferences.kt` (Modify)
*   **Type / Scope**: Domain Preferences
*   **Proposed Changes**: Add `fun backgroundPreOcrEnabled(): Preference<Boolean>` (`"pref_jl_background_pre_ocr_enabled"`, default `false`) and `fun chapterRecapEnabled(): Preference<Boolean>` (`"pref_jl_chapter_recap_enabled"`, default `true`).

#### 7. `data/src/main/java/mihon/data/ocr/PrioritizedTaskQueue.kt` (Modify)
*   **Type / Scope**: Data Concurrency Utility
*   **Proposed Changes**:
    *   Add `Priority.LOW` and `lowPriorityTasks = ArrayDeque<suspend () -> Unit>()`, drained only when `highPriorityTasks` and `normalPriorityTasks` are empty.
    *   In `submit()`, wrap `result.await()` in `try { return result.await() } catch (e: CancellationException) { result.cancel(e); throw e }` so cancelled tasks are tombstoned and skipped on dequeue.
    *   Update `isIdle()` to include `lowPriorityTasks.isEmpty()`.

#### 8. `data/src/main/java/mihon/data/ocr/OcrRepositoryImpl.kt` (Modify)
*   **Type / Scope**: Data Repository Implementation
*   **Proposed Changes**:
    *   Expose `private val _cachedPageUpdates = MutableSharedFlow<Pair<Long, Int>>(extraBufferCapacity = 32)` as `override val cachedPageUpdates`.
    *   Accept `priority: OcrScanPriority` in `scanPage(...)`, map to `PrioritizedTaskQueue.Priority`, and forward through `scanWithGlens`, `scanWithOwOcr`, `scanLocalOrFallback`, `scanOwOcrOrFallback`, and both `submitTask` calls inside `scanLocally`.
    *   Move `image.useBitmap { bitmap -> ... }` **inside** the `submitTask` execution lambdas (passing `OcrImage` instead of a caller-owned `Bitmap`) so bitmap recycling is bound to the executing worker slot and cannot race with cancellation.
    *   After `cacheStore.upsert(result)` succeeds, call `_cachedPageUpdates.tryEmit(chapterId to pageIndex)`.

#### 9. `data/src/main/java/mihon/data/ankidroid/AnkiDroidRepositoryImpl.kt` (Modify)
*   **Type / Scope**: Data Repository Implementation
*   **Proposed Changes**:
    *   Add an internal constructor seam (defaulting to production `AddContentApi(appContext)`, package/permission checks, and media import lambdas) so batch logic is JVM-testable without Robolectric.
    *   Extract a shared private helper `resolveExportTarget(): ExportTarget?` (resolving `deckId`, `modelId`, `modelFields`, `fieldMappings`, `additionalTag`) reused by `addCard`, `findExistingNotes`, and `addCards`.
    *   Implement `addCards(cards: List<DictionaryTermCard>): BatchResult` on `Dispatchers.IO`:
        1. If `cards.isEmpty()`, return `BatchResult()`.
        2. If AnkiDroid is not installed or `READ_WRITE_PERMISSION` is missing, return `BatchResult(notAvailable = true)`.
        3. Resolve export target once; if `null` or `modelFields.isEmpty()`, return `BatchResult(failedCount = cards.size)`.
        4. Query `api.findDuplicateNotes(modelId, cards.map { it.expression })` (treating `null` or exceptions as an empty set) and initialize `seenExpressions: MutableSet<String>` with existing expressions.
        5. For each card: if `!seenExpressions.add(card.expression)`, increment `duplicateCount` and skip; otherwise wrap media import + `buildFieldValues(...)` + `api.addNote(...)` in `runCatching` so per-card exceptions increment `failedCount` and continue the loop.
    *   Add a monotonic `private val mediaSeq = AtomicInteger(0)` suffix to `preferredName`:
        *   `importPicture`: `"yomihon-${System.currentTimeMillis()}-${mediaSeq.incrementAndGet()}.$extension"`
        *   `importAudio`: `"yomihon-audio-${System.currentTimeMillis()}-${mediaSeq.incrementAndGet()}.$extension"`

#### 10. `app/src/main/java/eu/kanade/domain/DomainModule.kt` (Modify)
*   **Type / Scope**: Dependency Injection
*   **Proposed Changes**: Register `addFactory { AddDictionaryCards(get()) }`.

*   **Phase A Checkpoint:** `./gradlew :domain:compileKotlin :data:testDebugUnitTest --tests "mihon.data.ocr.PrioritizedTaskQueueTest" --tests "mihon.data.ankidroid.AnkiDroidRepositoryImplTest"`

---

### Phase B: Background Pre-OCR & Live Page Overlay Refresh

#### 11. `app/src/main/java/eu/kanade/tachiyomi/ui/reader/ReaderPreOcrController.kt` (Create)
*   **Type / Scope**: Reader Feature Controller
*   **Proposed Changes**:
    *   Constructor accepts `JapaneseLearningPreferences`, `GetCachedPageOcr`, `ScanPageOcr`, `scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)`, `ioDispatcher: CoroutineDispatcher = Dispatchers.IO`, and `decodePageImage: suspend (ReaderPage) -> OcrImage?` (default implementation decodes `page.stream?.invoke()?.use { BitmapFactory.decodeStream(...) }` on `ioDispatcher`, converts via `toOcrImage()`, and recycles bitmap in `finally`).
    *   Exposes `onPageSelected(page: ReaderPage, source: Source?)` and `cleanup()` (cancels `scope`).
    *   Guards: returns early if `!backgroundPreOcrEnabled().get()`, `disabledForSession`, `System.currentTimeMillis() < transientCooldownUntilMs`, `source == null`, or `(source !is LocalSource && source.lang != "ja")` (explicitly skipping `"all"` sources).
    *   Window management: tracks `activeJobs: MutableMap<Pair<Long, Int>, Job>` under a `Mutex`, cancels only keys outside `{(chapterId, N + 1), (chapterId, N + 2)}` (skipping `InsertPage`), debounces new launches (`delay(250)`), checks `getCachedPageOcr`, triggers `pageLoader?.loadPage(targetPage)` when queued, awaits `Page.State.Ready` (`15_000 ms` timeout), serializes `decodePageImage` + `scanPageOcr.await(..., priority = OcrScanPriority.LOW)` under a `decodeScanMutex`, trips `disabledForSession = true` on `DetectionUnavailable`/`InitializationError`, sets `transientCooldownUntilMs = now + 30_000L` on `ConnectionError`/`OutOfMemoryError`, and logs non-cancellation failures at `LogPriority.DEBUG`.

#### 12. `app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/pager/PagerPageHolder.kt` & `app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webtoon/WebtoonPageHolder.kt` (Modify)
*   **Type / Scope**: Reader Page Holders
*   **Proposed Changes**: Inside the existing `supervisorScope` of `loadPageAndProcessStatus()` in both holders, launch a sibling coroutine collecting `ocrRepository.cachedPageUpdates`, filtering for `(chapterId, page.index)`, and calling `loadCachedOcrResult()` on match. Because `loadJob` is already cancelled on `onDetachedFromWindow()` (`PagerPageHolder`) and `bind()`/`recycle()` (`WebtoonPageHolder`), no new `Job?` field or manual lifecycle hook is required.

*   **Phase B Checkpoint:** `./gradlew :app:testDebugUnitTest --tests "eu.kanade.tachiyomi.ui.reader.ReaderPreOcrControllerTest"`

---

### Phase C: Passive Session Lookup Logger, `ChapterRecapSheet`, & Batch Export

#### 13. `app/src/main/java/eu/kanade/tachiyomi/ui/reader/model/ChapterLookupEntry.kt` (Create)
*   **Type / Scope**: Reader UI Model
*   **Proposed Changes**: Define immutable `ChapterLookupEntry` (`key`, `chapterId`, `expression`, `reading`, `surfaceForm`, `primaryGloss`, `sentence`, `croppedPanelUri`, `termCard`, `alreadyInAnki`).

#### 14. `app/src/main/java/eu/kanade/tachiyomi/ui/reader/SessionLookupController.kt` (Create)
*   **Type / Scope**: Reader Feature Controller
*   **Proposed Changes**:
    *   Constructor accepts `context: Application`, `japaneseLearningPreferences: JapaneseLearningPreferences`, `imageSaver: ImageSaver`, `scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)`. Sweeps stale files in `cacheDir/jl_recap_crops/` on init.
    *   `recordLookup(chapterId: Long, entry: ChapterLookupEntry, page: ReaderPage?, boundingBox: OcrBoundingBox?, fallbackPageUri: () -> Uri?)`:
        *   Returns early if `!japaneseLearningPreferences.chapterRecapEnabled().get()`, `entry.key in manuallyExportedKeys`, or `entries.containsKey(entry.key)`.
        *   Inserts `entry` into `entries` (scoped to `activeChapterId`).
        *   Launches a crop job tracked in `pendingCropJobs[chapterId]`: if `boundingBox != null && page != null`, crops padded region (`+20%` margin clamped to `[0f, 1f]`) using `OcrPageBitmapDecoder` region/fallback helpers, downscales to max `1080 px`, saves JPEG (`quality = 85`) into `cacheDir/jl_recap_crops/` via `File.getUriCompat(context)` (or `ImageSaver` `Location.Cache`), and updates `entries[key]`'s `croppedPanelUri` + `termCard.pictureUrl`. If `boundingBox == null` (manual drag-OCR), invokes `fallbackPageUri()` (`viewModel.getCurrentPageUri()`) and stores that URI.
    *   `markManuallyExported(expression: String, reading: String)`: adds `"$expression|$reading"` to `manuallyExportedKeys` and removes it from `entries`.
    *   `suspend fun consumeSnapshotIfEligible(chapterId: Long, cropWaitTimeoutMs: Long = 1_500L): List<ChapterLookupEntry>?`: checks `chapterRecapEnabled()`, `chapterId !in shownRecapChapterIds`, and non-empty `entries`; runs `withTimeoutOrNull(cropWaitTimeoutMs)` to join any `pendingCropJobs[chapterId]`; records `chapterId` in `shownRecapChapterIds`; returns an immutable snapshot of `entries.values.toList()`.
    *   `onActiveChapterChanged(newChapterId: Long)`: cancels `pendingCropJobs` for the old chapter, resets `activeChapterId`, `entries`, and `manuallyExportedKeys`.
    *   `deleteCropFiles(entries: List<ChapterLookupEntry>)` and `cleanup()`: cancels `scope` and deletes temporary files under `cacheDir/jl_recap_crops/`.

#### 15. `app/src/main/java/eu/kanade/tachiyomi/ui/dictionary/DictionarySearchScreenModel.kt` (Modify)
*   **Type / Scope**: ScreenModel / Shared Card Builder
*   **Proposed Changes**:
    *   Add top-level (or `companion object`) helpers in `DictionarySearchScreenModel.kt`:
        *   `buildGroupedTermCard(terms, query, highlightRange, termMetaMap, dictionaries, pictureUrl, audioPath): DictionaryTermCard` (updating `formatFrequencyText` to accept `dictionaries` as a parameter instead of reading `state.value.dictionaries`).
        *   `extractPrimaryGloss(terms: List<DictionaryTerm>): String`: returns the first non-blank `GlossaryEntry.TextDefinition.text` from `terms.first().glossary`, falling back to stripping HTML tags from `terms.first().glossary.toHtml()` and collapsing whitespace.
    *   Add two `Event` variants:
        *   `data class SearchResolved(val query: String, val highlightRange: Pair<Int, Int>, val primaryGroup: List<DictionaryTerm>, val termMetaMap: Map<String, List<DictionaryTermMeta>>, val dictionaries: List<Dictionary>, val alreadyInAnki: Boolean) : Event` — emitted at the end of `search()` when `items.isNotEmpty()` (both cache-hit and fresh-search paths).
        *   `data class AnkiCardAdded(val expression: String, val reading: String) : Event` — emitted in `handleAnkiResult(result, expression, reading)` on `AnkiDroidRepository.Result.Added`.

#### 16. `app/src/main/java/eu/kanade/tachiyomi/ui/reader/ReaderViewModel.kt` (Modify)
*   **Type / Scope**: Reader ViewModel
*   **Proposed Changes**:
    *   Inject `getCachedPageOcr: GetCachedPageOcr`, `scanPageOcr: ScanPageOcr`, `addDictionaryCards: AddDictionaryCards`, `japaneseLearningPreferences: JapaneseLearningPreferences`, and `imageSaver: ImageSaver` (already present or `injectLazy()`).
    *   Add `private fun getReaderSource(): Source? = manga?.source?.let { sourceManager.getOrStub(it) }`.
    *   Instantiate `preOcrController: ReaderPreOcrController` and `sessionLookupController: SessionLookupController`; call `cleanup()` on both in `onCleared()`.
    *   In `init`, observe `state.map { it.viewerChapters?.currChapter }.distinctUntilChanged()` to call `sessionLookupController.onActiveChapterChanged(chapter.chapter.id)` (silently resetting on toolbar `loadNextChapter()`/`loadPreviousChapter()` jumps).
    *   In `onPageSelected(page)`:
        *   Call `preOcrController.onPageSelected(page, getReaderSource())`.
        *   When `selectedChapter != getCurrentChapter()` and `selectedChapter == state.value.viewerChapters?.nextChapter`, launch `maybeShowChapterRecap(previousChapter)` before switching chapters.
    *   Add `onChapterTransitionSelected(transition: ChapterTransition)`: when `transition is ChapterTransition.Next`, launch `maybeShowChapterRecap(transition.from)`.
    *   Extend `Dialog.OcrResult` with `val boundingBox: OcrBoundingBox? = null` and `val pageIndex: Int? = null` (and update `showOcrResult(...)` accordingly).
    *   Add `Dialog.ChapterRecap(val chapterId: Long, val chapterName: String, val entries: List<ChapterLookupEntry>, val isExporting: Boolean = false)`.
    *   Add `Event.ChapterRecapExportResult(val result: AnkiDroidRepository.BatchResult) : Event`.
    *   Add `recordLookup(event: DictionarySearchScreenModel.Event.SearchResolved, dialog: Dialog.OcrResult)` resolving the `ReaderPage` from `state.value.currentChapter?.pages?.getOrNull(dialog.pageIndex ?: (state.value.currentPage - 1))`, building `ChapterLookupEntry` (with `sentence = if (event.query != expression) event.query else ""`, `surfaceForm` from `event.highlightRange`, `primaryGloss = extractPrimaryGloss(event.primaryGroup)`, `termCard = buildGroupedTermCard(...)`), and delegating to `sessionLookupController.recordLookup(...)` with `fallbackPageUri = ::getCurrentPageUri`.
    *   Add `exportRecapEntriesToAnki(selectedEntries: List<ChapterLookupEntry>)` (sets `isExporting = true`, calls `addDictionaryCards(selectedEntries.map { it.termCard })`, deletes crop files, closes dialog, sends `Event.ChapterRecapExportResult(result)`) and `dismissChapterRecap()` (deletes crop files and closes dialog).

#### 17. `app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/pager/PagerViewer.kt` & `app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webtoon/WebtoonViewer.kt` (Modify)
*   **Type / Scope**: Reader Viewers
*   **Proposed Changes**: In `onTransitionSelected(transition: ChapterTransition)`, call `activity.onChapterTransitionSelected(transition)`.

#### 18. `app/src/main/java/eu/kanade/presentation/reader/ChapterRecapSheet.kt` (Create)
*   **Type / Scope**: Jetpack Compose UI
*   **Proposed Changes**: Implement `ModalBottomSheet` displaying the word count header, Select All / Deselect All button, scrollable `LazyColumn` of `ChapterLookupEntry` rows (checkbox initialized checked unless `alreadyInAnki == true`, optional `64 dp` Coil thumbnail, expression + reading, "In Anki" badge, primary gloss, sentence), and footer with **"Send Selected to AnkiDroid (N)"** (inline spinner while `isExporting`) and **"Dismiss"**.

#### 19. `app/src/main/java/eu/kanade/tachiyomi/ui/reader/ReaderActivity.kt` (Modify)
*   **Type / Scope**: Reader Activity
*   **Proposed Changes**:
    *   Add `fun onChapterTransitionSelected(transition: ChapterTransition)` forwarding to `viewModel.onChapterTransitionSelected(transition)`.
    *   In `showOcrResult(selection: ReaderOcrRegionSelection)`, pass `boundingBox = selection.boundingBox` and `pageIndex = selection.page.pageIndex` to `viewModel.showOcrResult(...)` regardless of `POPUP` vs `SHEET` presentation.
    *   In a lifecycle coroutine collecting `dictionarySearchScreenModel.events`:
        *   On `Event.SearchResolved`: if `val dialog = viewModel.state.value.dialog as? ReaderViewModel.Dialog.OcrResult` and `event.query == dialog.queryText`, call `viewModel.recordLookup(event, dialog)`.
        *   On `Event.AnkiCardAdded`: call `viewModel.sessionLookupController.markManuallyExported(event.expression, event.reading)`.
    *   Render `ChapterRecapSheet` when `state.dialog is ReaderViewModel.Dialog.ChapterRecap`.
    *   Handle `ReaderViewModel.Event.ChapterRecapExportResult` with explicit toast mapping: `notAvailable` → `MR.strings.anki_add_not_available`; `addedCount > 0` → `MR.plurals.chapter_recap_export_added` (appending duplicate/failed counts if non-zero); `addedCount == 0 && duplicateCount > 0` → `MR.strings.anki_add_duplicate`; else → `MR.strings.anki_add_failed`.

*   **Phase C Checkpoint:** `./gradlew :app:testDebugUnitTest --tests "eu.kanade.tachiyomi.ui.reader.SessionLookupControllerTest"`

---

### Phase D: Settings UI, Localization, & Unit Tests

#### 20. `app/src/main/java/eu/kanade/presentation/more/settings/screen/SettingsJapaneseLearningScreen.kt` (Modify)
*   **Type / Scope**: Settings UI
*   **Proposed Changes**: Add an **"OCR & Mining"** `PreferenceGroup` with:
    *   `SwitchPreference` bound to `preferences.backgroundPreOcrEnabled()`
    *   `SwitchPreference` bound to `preferences.chapterRecapEnabled()`
    *   `TextPreference` **"AnkiDroid Deck & Field Mapping"** navigating to `SettingsAnkiScreen` via `LocalNavigator.currentOrThrow.push(SettingsAnkiScreen)`.

#### 21. `i18n/src/commonMain/moko-resources/base/strings.xml` (Modify)
*   **Type / Scope**: Localization Strings
*   **Proposed Changes**: Add string/plural resources:
    *   `pref_jl_ocr_mining_group`, `pref_jl_background_pre_ocr_enabled`, `pref_jl_background_pre_ocr_enabled_summary`, `pref_jl_chapter_recap_enabled`, `pref_jl_chapter_recap_enabled_summary`, `pref_jl_ankidroid_mapping`, `pref_jl_ankidroid_mapping_summary`
    *   Plurals `chapter_recap_title` (*"You looked up %d word(s) this chapter"*) and `chapter_recap_export_added` (*"Added %d card(s) to AnkiDroid"*)
    *   Strings `chapter_recap_select_all`, `chapter_recap_deselect_all`, `chapter_recap_in_anki_badge`, `chapter_recap_send_selected` (*"Send Selected to AnkiDroid (%d)"*), `chapter_recap_dismiss`, `chapter_recap_export_partial`

#### 22. Unit Tests (Create / Modify)
*   `data/src/test/java/mihon/data/ocr/PrioritizedTaskQueueTest.kt` (Modify): Verify `HIGH` > `NORMAL` > `LOW` ordering, `onIdle` after all three drain, and caller cancellation tombstoning queued tasks.
*   `data/src/test/java/mihon/data/ankidroid/AnkiDroidRepositoryImplTest.kt` (Modify): Verify `addCards` empty list, unavailable/no-permission short-circuit, existing & in-batch duplicate skipping, per-card failure tallying, and collision-free `yomihon-` / `yomihon-audio-` filenames.
*   `app/src/test/java/eu/kanade/tachiyomi/ui/reader/ReaderPreOcrControllerTest.kt` (Create): Verify `{N + 1, N + 2}` per-page window cancellation, source language guard (`"ja"` & `LocalSource` allowed; `"en"`, `"all"`, `null` skipped), cache-hit skipping, serialized decode+scan, terminal `disabledForSession` breaker, and 30 s transient cooldown.
*   `app/src/test/java/eu/kanade/tachiyomi/ui/reader/SessionLookupControllerTest.kt` (Create): Verify `chapterRecapEnabled` guard, per-chapter deduplication, mid-chapter manual export exclusion, `shownRecapChapterIds` guard, bounded crop wait on snapshot, silent reset on `onActiveChapterChanged`, and `extractPrimaryGloss` / `buildGroupedTermCard` formatting.
*   `data/src/test/java/mihon/data/ocr/OcrScanPriorityTest.kt` (Create, or extend existing OCR tests): Verify `OcrScanPriority` mapping and `cachedPageUpdates` emission on cache upsert.

---

### Verification Plan

*   **Compilation/Build:**
    ```powershell
    ./gradlew :domain:compileKotlin :data:compileDebugKotlin :app:assembleDebug
    ```
*   **Unit Tests:**
    ```powershell
    ./gradlew :data:testDebugUnitTest --tests "mihon.data.ocr.PrioritizedTaskQueueTest" --tests "mihon.data.ankidroid.AnkiDroidRepositoryImplTest"
    ./gradlew :app:testDebugUnitTest --tests "eu.kanade.tachiyomi.ui.reader.ReaderPreOcrControllerTest" --tests "eu.kanade.tachiyomi.ui.reader.SessionLookupControllerTest"
    ```
*   **Manual Verification Checklist:**
    1.  Open **Settings → Japanese Learning** → verify **OCR & Mining** toggles persist (Pre-OCR defaults `false`, Recap defaults `true`) and **AnkiDroid Deck & Field Mapping** opens `SettingsAnkiScreen`.
    2.  Enable Background Pre-OCR, open an uncached Japanese chapter, wait for page 2 pre-OCR to finish, flip to page 2 → verify cached tap-to-lookup overlays load without an OCR spinner.
    3.  Open an English or `"all"` multi-language chapter → verify no background pre-OCR requests are triggered.
    4.  Look up 3+ words in a Japanese chapter (export 1 mid-chapter manually, and test both `POPUP` and `SHEET` presentation modes plus manual drag-OCR), reach `ChapterTransition.Next` (and also test with `alwaysShowChapterTransition` disabled) → verify `ChapterRecapSheet` lists only the remaining looked-up words with thumbnails and sentences, deselect 1, tap **"Send Selected to AnkiDroid"**, and verify the notes + images appear in AnkiDroid with the configured deck/fields.
    5.  Verify toolbar Next/Previous chapter jumps reset the lookup session silently without opening `ChapterRecapSheet`.
    6.  Revoke AnkiDroid permission (or test without AnkiDroid) → verify the AnkiDroid-unavailable toast is shown and the recap sheet closes without an uncaught exception.

---

*Drafted with EGM*
