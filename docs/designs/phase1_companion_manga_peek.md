# Phase 1: Companion Manga Linking & Hold-to-Peek JP ↔ EN Switch

*   **Author:** DownMD
*   **Status:** Proposed
*   **Date:** 2026-11-30

--------------------------------------------------------------------------------

## Overview

Japanese learners reading raw manga in Mihon/Yomihon frequently hit passages—slang, idioms, handwritten sound effects, or ambiguous dialogue—that take too long to decode with a dictionary alone. Today, checking an official or fan English translation requires leaving the reader, finding the English manga entry in the library, opening the matching chapter, scrolling to the equivalent page, and then navigating back to the Japanese raw.

Phase 1 introduces **Companion Manga Linking** and **Hold-to-Peek JP ↔ EN Switching** directly inside the reader. Users pair a Japanese manga entry with an English companion entry (either automatically when a matching library entry exists or manually from Manga Details). While reading a Japanese chapter, the reader loads the paired English chapter in the background and lets the user swap the active page to its English counterpart with a single press-and-hold (or tap toggle / volume-key hold), with a manual `-1 / +1` page-offset control to correct for extra credit pages or split spreads.

## The Problem

Reading Japanese raw manga for language immersion breaks down when comprehension stalls:

1.  **High context-switching cost:** Leaving the Japanese chapter to locate the same page in an English entry breaks reading momentum and discourages learners from checking meaning only when needed.
2.  **Cross-source fragmentation:** Japanese raws and English translations rarely live under the same Mihon manga entry. Even on multi-language platforms such as MangaDex, Mihon exposes each language as a distinct `Source` with its own `mangas` row.
3.  **Page-index drift between releases:** Scanlations and raw releases routinely differ by 1–3 pages due to credit pages, cover inserts, or double-page spreads split into single pages. A fixed 1:1 page mapping shows the wrong English page unless the user can adjust the offset per chapter.

Phase 1 solves these problems by persisting manga-level companion links and per-chapter integer page offsets, lazily loading the paired English chapter in the background, and exposing a single-gesture peek interaction in the reader that degrades silently when no English companion is available.

## Goals

*   **Single-gesture JP ↔ EN peek:** Allow users to view the corresponding English page for the current Japanese page via press-and-hold on a reader toolbar button, an optional tap-to-toggle mode, or an optional volume-key long press, returning immediately to the Japanese page on release (or second tap).
*   **Zero delay to Japanese reading:** Opening and flipping through Japanese pages must never wait on the English companion chapter or network requests.
*   **Per-chapter page alignment:** Provide a `-1 / +1` offset stepper while peeking (or in the reader bottom bar) that immediately updates the displayed English page and persists `page_offset` (`enIndex = jpIndex + page_offset`) per chapter pair.
*   **Reliable companion pairing:** Support manual linking of any library manga as an English companion from the Manga Details overflow menu, plus automatic pairing when a matching English companion can be resolved without altering Mihon's extension contract.
*   **Silent degradation & settings control:** Hide or disable peek controls when no companion chapter exists or when the feature is disabled under **Settings → Japanese Learning**, without breaking existing reader modes, extensions, or backup/restore.

## Non-Goals

*   **Automated perceptual-hash (pHash) page alignment** (deferred to Phase 4).
*   **Background Pre-OCR, lookup logging, End-of-Chapter Recap, or AnkiDroid batch export** (deferred to Phase 2).
*   **AI grammar explanations or character-count immersion analytics** (deferred to Phase 3).
*   **Known-word highlighting or furigana blur/overlay** (deferred to Phase 4).
*   **Webtoon/continuous-scroll viewers:** Phase 1 supports Pager viewers only (R2L, L2R, Vertical Pager). Webtoon/Continuous Vertical viewers are out of scope for Phase 1.
*   **Backup & restore integration:** `companion_manga` and `chapter_page_offset` remain local-only in Phase 1 MVP; protobuf backup/restore serialization is out of scope.
*   **Modifying Mihon extension APIs** or requiring extensions to expose per-chapter language metadata.

## Open Questions

None. All Phase 1 architectural questions (auto-pairing scope, viewer modes, and backup/restore) have been resolved.

## Critical User Journeys (CUJs)

### CUJ 1: Manual Companion Linking
*   **Given**: The user has a Japanese raw manga and an English translation of the same series in their library (potentially from different extensions).
*   **When**: The user opens the Japanese manga's Details screen, opens the overflow menu, selects **"Link English Companion"**, searches for the English entry, and selects it.
*   **Then**: The link is saved in `companion_manga`. Opening the overflow menu again reflects the linked companion (and allows unlinking or replacing it).

### CUJ 2: Hold-to-Peek JP ↔ EN in the Reader
*   **Given**: Bilingual Peek is enabled in **Settings → Japanese Learning** (with `Hold to Peek` mode active), and the user opens Chapter 12 of a Japanese manga that has a linked English companion with a matching Chapter 12.
*   **When**: The Japanese chapter opens and the user presses and holds the reader's Peek button (or holds a configured volume key).
*   **Then**: The reader displays the English page at `jpIndex + page_offset` (default `0`). Releasing the button immediately restores the Japanese page without losing zoom or scroll position.

### CUJ 3: Adjusting Page Offset Mid-Chapter
*   **Given**: The user is peeking at an English page in Chapter 12, and the English scanlation includes 1 extra credit page at the start, so the displayed English page is 1 page behind the Japanese page.
*   **When**: The user taps `+1` on the offset stepper (`EN Offset: +1`).
*   **Then**: The displayed English page immediately advances by 1 page, and `page_offset = 1` is persisted for `(primary_chapter_id, companion_chapter_id)` so subsequent pages and future sessions in Chapter 12 use `+1`.

### CUJ 4: Graceful Fallback When Unpaired or Missing Chapter
*   **Given**: The user opens a Japanese chapter that has no linked companion manga, or whose paired English manga does not yet have a chapter matching `chapter_number`.
*   **When**: The reader loads the chapter.
*   **Then**: The Japanese chapter loads normally with no error dialogs, and the Peek button / offset stepper remain hidden (or disabled without cluttering the toolbar).

## Technical Plan (Architecture)

Phase 1 follows the existing `mihon.domain.*` / `mihon.data.*` / `eu.kanade.*` module boundaries and Injekt DI conventions used by the OCR and AnkiDroid subsystems.

### 1. Architecture & Data Flow

```text
+-----------------------------------------------------------------------------+
|                           Manga Details Screen                              |
|  MangaToolbar ("Link English Companion") -> LinkCompanionDialog             |
|        |                                                                    |
|        v                                                                    |
|  MangaScreenModel -> CompanionMangaRepository (set/remove/subscribe)        |
+-----------------------------------------------------------------------------+
                                      |
                                      v
+-----------------------------------------------------------------------------+
|                        Domain & Data Layer (SQLDelight)                     |
|  companion_manga.sq + 18.sqm (companion_manga, chapter_page_offset)         |
|  CompanionMangaRepositoryImpl (mihon.data.companion, injects Database)      |
|  ResolveCompanionChapter (:app, eu.kanade.domain.companion.interactor):     |
|    1. Check explicit link in companion_manga                                |
|    2. If primarySource.lang == "ja", fallback auto-pair via GetFavorites    |
|       (same url, id != primaryId, sourceManager.get(source)?.lang == "en")  |
|    3. Match chapter by normalized chapter_number (downloaded -> newest)     |
+-----------------------------------------------------------------------------+
                                      |
                                      v
+-----------------------------------------------------------------------------+
|                             Reader (app)                                    |
|  ReaderViewModel -> owns CompanionPeekController (SupervisorJob IO scope):  |
|    - Observes currChapter & viewer type (PagerViewer only)                  |
|    - Resolves companion chapter & saved page_offset                         |
|    - Instantiates companion ChapterLoader -> loads List<ReaderPage> lazily  |
|    - Pre-caches EN pages at clamped [target - 1, target, target + 1]        |
|    - Exposes CompanionPeekState (isAvailable, isPeeking, pageOffset, ...)   |
|                                                                             |
|  ReaderActivity (Pager viewers only: R2L / L2R / Vertical Pager):           |
|    - CompanionPeekOverlay rendered above PagerViewer (preserves JP zoom/OCR)|
|    - FloatingPeekButton mounted above overlay (single on-screen trigger)    |
|    - Volume-key long press (dispatchKeyEvent)                               |
|    - EN Offset Stepper (-1 / +1) in both CompanionPeekOverlay & Reader HUD  |
+-----------------------------------------------------------------------------+
```

### 2. Data & Domain Layer (`data`, `domain`, & `:app` interactor)

*   **SQLDelight Schema (`data/src/main/sqldelight/tachiyomi/data/companion_manga.sq`) & Migration (`18.sqm`):**
    *   `companion_manga`: `primary_manga_id INTEGER NOT NULL PRIMARY KEY`, `companion_manga_id INTEGER NOT NULL`, `created_at INTEGER NOT NULL`, both referencing `mangas(_id) ON DELETE CASCADE`.
    *   `chapter_page_offset`: `primary_chapter_id INTEGER NOT NULL`, `companion_chapter_id INTEGER NOT NULL`, `page_offset INTEGER NOT NULL DEFAULT 0`, with composite `PRIMARY KEY (primary_chapter_id, companion_chapter_id)` and `ON DELETE CASCADE` foreign keys to `chapters(_id)` so replacing a companion manga never applies a stale offset and deleted chapters leave no orphaned rows.
    *   `18.sqm` upgrades existing user databases from schema version **18** to **19**.
*   **Companion Resolution (`ResolveCompanionChapter` in `:app`):**
    *   Placed in `:app` (`eu.kanade.domain.companion.interactor`) so it can directly inject `DownloadManager`, `SourceManager`, `GetFavorites`, `GetChaptersByMangaId`, and `CompanionMangaRepository`.
    1.  Verify that Bilingual Peek is enabled in `JapaneseLearningPreferences` and the active viewer is a `PagerViewer` (R2L, L2R, or Vertical Pager).
    2.  Look up an explicit `companion_manga_id` for `primaryManga.id` in `CompanionMangaRepository`.
    3.  If no explicit link exists and `sourceManager.get(primaryManga.source)?.lang == "ja"`, run **Same-URL Auto-Pairing** by calling `GetFavorites` and finding a favorite manga where `url == primaryManga.url`, `id != primaryManga.id`, and `sourceManager.get(source)?.lang == "en"`.
    4.  Fetch chapters for the resolved companion manga and match by normalized `chapter_number` (exact `Double` comparison with `1e-4` epsilon, ignoring unrecognized `-1.0` chapter numbers). If multiple scanlators exist for the same chapter number, prefer downloaded chapters first (via `DownloadManager`), then the most recently uploaded chapter.
    5.  Load the persisted `page_offset` for `(primaryChapter.id, companionChapter.id)` from `chapter_page_offset` (default `0`).
*   **Preferences (`JapaneseLearningPreferences`):**
    *   Stored in `PreferenceStore` (matching `AnkiDroidPreferences` / `ReaderPreferences`), registered in `DomainModule`:
        *   `bilingualPeekEnabled: Preference<Boolean>` (default `true`)
        *   `bilingualPeekMode: Preference<BilingualPeekMode>` (`HOLD_TO_PEEK` | `TAP_TO_TOGGLE`, default `HOLD_TO_PEEK`)
        *   `bilingualPeekVolumeKey: Preference<Boolean>` (default `false`)

### 3. Manual Companion Linking UI (`app`)

*   **Manga Details Overflow Menu (`MangaToolbar` / `MangaScreen`):**
    *   Add an overflow action: **"Link English Companion"** (or **"Change / Unlink English Companion"** when already linked).
*   **Library Picker Dialog (`LinkCompanionDialog`):**
    *   Displays a searchable list of `CompanionCandidate(manga, sourceLang)` entries from the user's library (excluding the current manga), showing cover thumbnail, title, and source language badge (e.g., `EN`).
    *   Includes an **"Unlink"** button when a companion is already linked.
    *   Selecting an entry calls `MangaScreenModel.setCompanionManga(companionId)` which upserts into `companion_manga` via `CompanionMangaRepository`.

### 4. Reader Integration (`app`)

*   **Background Companion Controller (`CompanionPeekController` owned by `ReaderViewModel`):**
    *   Encapsulates its own `SupervisorJob` + `Dispatchers.IO` coroutine scope, `ChapterLoader`/`PageLoader` lifecycle, 3-page pre-cache window, and `StateFlow<CompanionPeekState>`.
    *   Reacts to `viewerChapters?.currChapter` changes and `viewer` attach/change transitions (clearing and recycling on switch to `WebtoonViewer`, triggering resolution on switch to `PagerViewer`).
    *   Guards page-selection updates to standard `ReaderPage` instances (ignoring `InsertPage` and chapter transition items).
    *   Reuses Mihon's existing `ChapterLoader` (constructed with the companion `Manga` and `sourceManager.getOrStub(companionManga.source)`) to load `ReaderChapter(companionChapter.toDbChapter())` into `ReaderChapter.State.Loaded(pages: List<ReaderPage>)`. If `basePreferences.downloadedOnly.get()` is `true` and the companion chapter is neither downloaded nor local, skips `HttpPageLoader` initialization and degrades silently.
    *   Separates the unclamped `targetEnIndex = jpPageIndex + pageOffset` (used for bounds checking and `activePage` selection, returning `null` when out of bounds) from the clamped pre-cache window `[targetEnIndex - 1, targetEnIndex, targetEnIndex + 1]` (filtered to `0..enPages.lastIndex`).
    *   On chapter transition, switch to `WebtoonViewer`, or `ReaderViewModel.onCleared()`, immediately resets `isPeeking = false`, cancels the active companion job (awaiting any in-flight decode cancellation), and releases the previous `ReaderChapter` via `unref()` / `pageLoader?.recycle()` to prevent stream races and leaked downloads.
*   **Non-Destructive Peek Overlay (`CompanionPeekOverlay` in `ReaderActivity`):**
    *   Rather than mutating `PagerPageHolder` (which owns JP zoom state, OCR bounding boxes, and panel detection), `ReaderActivity` renders a full-screen `CompanionPeekOverlay` directly above the viewer container when `isPeeking == true`.
    *   Consumes all pointer events on its opaque scrim background (even in `HOLD_TO_PEEK` mode) so touches cannot fall through to `PagerViewer`. When `isPeeking == true`, any open reader HUD bars (`ReaderAppBars`) are temporarily hidden so the English page is unobstructed.
    *   Decodes `activePage.stream` off the main thread (`Dispatchers.IO`) using `InputStream.use {}` with `BitmapFactory` downsampling capped to display dimensions, backed by a bounded in-memory `LruCache` keyed by `(companionChapterId, enIndex)` so repeated peeks avoid re-decoding and large spreads cannot trigger `GL_MAX_TEXTURE_SIZE`/OOM. Renders with `ContentScale.Fit`, showing a loading indicator while downloading and a fallback notice on `Page.State.Error`, null decode, or out-of-bounds `targetEnIndex`.
    *   Releasing the peek trigger immediately hides the overlay, restoring the underlying JP `PagerPageHolder` at its exact zoom/pan state without re-decoding the JP page.
*   **Triggers & Controls:**
    1.  **Floating Peek Button (`FloatingPeekButton`):** The single on-screen Peek trigger, mounted above `CompanionPeekOverlay` whenever `companionPeek.isAvailable && (!menuVisible || isPeeking)` so it stays mounted during hold-to-peek and `detectTapGestures(onPress = ...)` is never cancelled mid-hold. In `TAP_TO_TOGGLE` mode, tapping either the button or the overlay background dismisses peeking. (No duplicate Peek button is placed in `ReaderBottomBar`.)
    2.  **Volume-Key Long Press (`ReaderActivity.dispatchKeyEvent`):** When `bilingualPeekVolumeKey` is enabled and `companionPeek.isAvailable`, intercept `KEYCODE_VOLUME_UP` / `KEYCODE_VOLUME_DOWN`: on `ACTION_DOWN` (`repeatCount == 0`), store the `downEvent` and start a `ViewConfiguration.getLongPressTimeout()` timer (consuming repeated `ACTION_DOWN` events while active). If the timer fires before `ACTION_UP`, activate peek and consume `ACTION_UP` (deactivating peek on release). If `ACTION_UP` arrives before the timeout, cancel the timer and replay the stored `downEvent` + `ACTION_UP` through normal reader/system handling without re-intercepting. Cancel any pending timer and call `setPeeking(false)` in `onPause()` and `onWindowFocusChanged(false)`.
    3.  **Manual Page-Offset Stepper:** Exposed in two places: (a) a compact floating pill at the bottom of `CompanionPeekOverlay` while `isPeeking == true`, and (b) a compact `-1 / +1` offset stepper row in the reader HUD (`ReaderAppBars`) when the HUD is open and `companionPeek.isAvailable`, enabling easy one-handed adjustment in `HOLD_TO_PEEK` mode. Tapping `-1` or `+1` immediately updates `pageOffset` in `CompanionPeekController` and persists it to `chapter_page_offset` asynchronously.

### 5. Settings Screen (`app`)

*   Add **Japanese Learning** (`SettingsJapaneseLearningScreen`) to `SettingsMainScreen` (and `SettingsSearchScreen` index), containing the Phase 1 **Bilingual Peek** preference group:
    *   Enable JP ↔ EN Companion Mode (`SwitchPreference`)
    *   Interaction Mode (`ListPreference`: `Hold to Peek` / `Tap to Toggle`)
    *   Volume-Key Hold to Peek (`SwitchPreference`)

## Alternatives Considered

### Alternative A: Mutating `PagerPageHolder` Image In-Place
*   **Pros:** Reuses `PagerPageHolder`'s existing `SubsamplingScaleImageView`, border cropping, and automatic background color pipeline without adding an overlay view.
*   **Cons:** Swapping the stream inside `PagerPageHolder` resets zoom/pan state, forces re-decoding of the JP page on release, and interferes with Yomihon's existing OCR bounding-box overlay and panel detection lifecycle attached to `PagerPageHolder`.
*   **Reason for Rejection:** Rejected by author: a non-destructive `CompanionPeekOverlay` above the viewer preserves JP zoom/OCR state and snaps back to JP in 0ms on release.

### Alternative B: Per-Chapter Language Detection Within a Single `manga_id`
*   **Pros:** Would allow auto-pairing without querying other library entries if extensions exposed per-chapter `lang`.
*   **Cons:** Mihon's `chapters` table has no `lang` column; language is a property of `Source` (`sources.lang`). Multi-language extensions like MangaDex expose `ja` and `en` as separate `Source` IDs, creating separate `mangas` rows.
*   **Reason for Rejection:** Rejected by author: incompatible with Mihon's extension and database schema. Same-URL library matching (`url` + `source.lang == "en"`) with manual linking fallback works within existing Mihon conventions.

### Alternative C: Supporting Webtoon / Continuous Vertical Viewers in Phase 1
*   **Pros:** Covers all Mihon reading modes from day one.
*   **Cons:** Webtoon viewers render multiple variable-height pages simultaneously in a `RecyclerView`, making "current page" ambiguous and requiring per-item image swapping rather than a single full-screen overlay.
*   **Reason for Rejection:** Rejected by author: deferred beyond Phase 1 MVP to keep the initial implementation focused on Pager viewers (R2L, L2R, Vertical Pager).

--------------------------------------------------------------------------------

## Non-Functional Requirements

*   **Performance & Latency:** Companion chapter resolution and `PageLoader` pre-caching run strictly on `Dispatchers.IO` and never block JP chapter opening or page transitions. Pre-caching is bounded to 3 pages (`enIndex - 1`, `enIndex`, `enIndex + 1`) to limit memory and network overhead.
*   **Resource Cleanup:** Switching chapters or closing the reader immediately cancels the companion coroutine and recycles the companion `PageLoader` to prevent leaked file descriptors or background downloads.
*   **Backward Compatibility & Rollback:** Database migration `18.sqm` only adds two new tables (`companion_manga`, `chapter_page_offset`) with `ON DELETE CASCADE` foreign keys and does not alter existing tables or protobuf backup schemas. Disabling **Enable JP ↔ EN Companion Mode** in settings completely disables companion loading and hides all reader peek controls.

--------------------------------------------------------------------------------

## Detailed Implementation Plan

### Target Files to Create/Modify

#### 1. `data/src/main/sqldelight/tachiyomi/data/companion_manga.sq` (Create)
*   **Type / Scope:** SQLDelight Schema & Queries
*   **Proposed Changes:** Define `companion_manga` (`primary_manga_id INTEGER NOT NULL PRIMARY KEY`, `companion_manga_id INTEGER NOT NULL`, `created_at INTEGER NOT NULL`, both `REFERENCES mangas(_id) ON DELETE CASCADE`) and `chapter_page_offset` (`primary_chapter_id INTEGER NOT NULL`, `companion_chapter_id INTEGER NOT NULL`, `page_offset INTEGER NOT NULL DEFAULT 0`, `PRIMARY KEY (primary_chapter_id, companion_chapter_id)`, both `REFERENCES chapters(_id) ON DELETE CASCADE`). Add queries: `getCompanionByPrimaryId`, `upsertCompanion`, `deleteCompanion`, `getPageOffset`, and `upsertPageOffset`.

#### 2. `data/src/main/sqldelight/tachiyomi/migrations/18.sqm` (Create)
*   **Type / Scope:** SQLDelight Migration
*   **Proposed Changes:** Additive migration creating `companion_manga` and `chapter_page_offset` tables matching `companion_manga.sq` for existing user databases upgrading from schema version **18** to **19**.

#### 3. `domain/src/main/java/mihon/domain/companion/model/CompanionManga.kt` (Create)
*   **Type / Scope:** Domain Models
*   **Proposed Changes:** Define `ResolvedCompanionChapter(companionManga: Manga, companionChapter: Chapter, pageOffset: Int, isAutoPaired: Boolean)` and `BilingualPeekMode` enum (`HOLD_TO_PEEK`, `TAP_TO_TOGGLE`).

#### 4. `domain/src/main/java/mihon/domain/companion/repository/CompanionMangaRepository.kt` (Create)
*   **Type / Scope:** Domain Repository Interface
*   **Proposed Changes:** Declare suspend/Flow methods: `getCompanionMangaId(primaryMangaId: Long): Long?`, `subscribeCompanionMangaId(primaryMangaId: Long): Flow<Long?>`, `setCompanionManga(primaryMangaId: Long, companionMangaId: Long)`, `removeCompanionManga(primaryMangaId: Long)`, `getPageOffset(primaryChapterId: Long, companionChapterId: Long): Int`, and `setPageOffset(primaryChapterId: Long, companionChapterId: Long, pageOffset: Int)`.

#### 5. `data/src/main/java/mihon/data/companion/CompanionMangaRepositoryImpl.kt` (Create)
*   **Type / Scope:** Data Repository Implementation
*   **Proposed Changes:** Implement `CompanionMangaRepository` injecting `tachiyomi.data.Database` directly and using SQLDelight async queries (`awaitAsOneOrNull()`, `subscribeToOneOrNull()`), matching `MangaRepositoryImpl`.

#### 6. `domain/src/main/java/mihon/domain/companion/service/JapaneseLearningPreferences.kt` (Create)
*   **Type / Scope:** Domain Preferences
*   **Proposed Changes:** Wrap `PreferenceStore` with `bilingualPeekEnabled()` (Boolean, default `true`), `bilingualPeekMode()` (`BilingualPeekMode`, default `HOLD_TO_PEEK`), and `bilingualPeekVolumeKey()` (Boolean, default `false`).

#### 7. `app/src/main/java/eu/kanade/domain/companion/interactor/ResolveCompanionChapter.kt` (Create)
*   **Type / Scope:** App-Level Domain Interactor
*   **Proposed Changes:** Inject `CompanionMangaRepository`, `GetManga`, `GetFavorites`, `GetChaptersByMangaId`, `SourceManager`, and `DownloadManager`. `await(primaryManga: Manga, primaryChapter: Chapter): ResolvedCompanionChapter?` checks explicit link first; if none and `sourceManager.get(primaryManga.source)?.lang == "ja"`, falls back to `GetFavorites` filtered by `url == primaryManga.url && id != primaryManga.id && sourceManager.get(source)?.lang == "en"`; matches `chapter_number` within `1e-4` epsilon (ignoring `-1.0`), prefers downloaded chapters (via `DownloadManager`) then newest `dateUpload`, and loads the persisted `page_offset` for `(primaryChapter.id, companionChapter.id)`.

#### 8. `app/src/main/java/eu/kanade/domain/DomainModule.kt` (Modify)
*   **Type / Scope:** Dependency Injection (Injekt)
*   **Proposed Changes:** Register `CompanionMangaRepositoryImpl` as `CompanionMangaRepository`, `JapaneseLearningPreferences`, and `ResolveCompanionChapter`.

#### 9. `i18n/src/commonMain/moko-resources/base/strings.xml` (Modify)
*   **Type / Scope:** String Resources
*   **Proposed Changes:** Add strings for Settings (**Japanese Learning**, **Bilingual Peek**, **Enable JP ↔ EN Companion Mode**, **Interaction Mode**, **Hold to Peek**, **Tap to Toggle**, **Volume-Key Hold to Peek**), Manga Details (**Link English Companion**, **Change English Companion**, **Unlink Companion**, search placeholder), and Reader (**Peek English**, **EN Offset: %1$s**, **No matching English page**).

#### 10. `app/src/main/java/eu/kanade/presentation/manga/components/LinkCompanionDialog.kt` (Create)
*   **Type / Scope:** Compose UI Dialog
*   **Proposed Changes:** Define `CompanionCandidate(val manga: Manga, val sourceLang: String)`. Render a searchable modal dialog listing `List<CompanionCandidate>` (excluding the current manga) with cover thumbnail, title, and source language badge, plus an **Unlink** action when a companion is already linked.

#### 11. `app/src/main/java/eu/kanade/presentation/manga/components/MangaToolbar.kt` & `app/src/main/java/eu/kanade/presentation/manga/MangaScreen.kt` (Modify)
*   **Type / Scope:** Manga Details UI
*   **Proposed Changes:** Add `onClickLinkCompanion: (() -> Unit)?` and `hasCompanionManga: Boolean` parameters to `MangaToolbar` and `MangaScreen`, adding an `AppBar.OverflowAction` for linking/changing the English companion.

#### 12. `app/src/main/java/eu/kanade/tachiyomi/ui/manga/MangaScreenModel.kt` & `app/src/main/java/eu/kanade/tachiyomi/ui/manga/MangaScreen.kt` (Modify)
*   **Type / Scope:** Manga Details State & Wiring
*   **Proposed Changes:** Inject `CompanionMangaRepository` and `SourceManager` in `MangaScreenModel`; subscribe to `subscribeCompanionMangaId`, add `Dialog.LinkCompanion(candidates: List<CompanionCandidate>, currentCompanionId: Long?)`, expose `showLinkCompanionDialog()`, `setCompanionManga(companionId)`, and `removeCompanionManga()`, and render `LinkCompanionDialog` in `MangaScreen`.

#### 13. `app/src/main/java/eu/kanade/tachiyomi/ui/reader/CompanionPeekController.kt` & `app/src/main/java/eu/kanade/tachiyomi/ui/reader/ReaderViewModel.kt` (Create / Modify)
*   **Type / Scope:** Reader Companion Controller & ViewModel Wiring
*   **Proposed Changes:**
    *   Create `CompanionPeekController` owning a `SupervisorJob` + `Dispatchers.IO` scope, `StateFlow<CompanionPeekState>` (`isAvailable`, `isPeeking`, `pageOffset`, `activePage: ReaderPage?`, `isOutOfBounds`, `totalEnPages`), and a bounded `LruCache<Pair<Long, Int>, ImageBitmap>` for downsampled companion pages.
    *   In `ReaderViewModel`, observe `viewerChapters?.currChapter` and `viewer` attach/change transitions to call `companionPeekController.onChapterChanged(manga, chapter, viewer)` (clearing/recycling on `WebtoonViewer`, resolving on `PagerViewer`), forward standard `ReaderPage` selections via `onPageChanged(page.index)` (ignoring `InsertPage`/transitions), expose `setPeeking(Boolean)`, `togglePeeking()`, and `adjustCompanionOffset(delta: Int)`, and call `companionPeekController.close()` in `onCleared()`.
    *   Respect `basePreferences.downloadedOnly`: skip `HttpPageLoader` when Downloaded Only is enabled and the companion chapter is not downloaded or local. Separate unclamped `targetEnIndex = jpPageIndex + pageOffset` from the clamped 3-page pre-cache window, and release previous `ReaderChapter` via `unref()` / `pageLoader?.recycle()` after awaiting decode cancellation.

#### 14. `app/src/main/java/eu/kanade/presentation/reader/CompanionPeekOverlay.kt` (Create)
*   **Type / Scope:** Reader Compose Overlay & Floating Peek Button
*   **Proposed Changes:**
    *   `CompanionPeekOverlay`: Full-screen Compose overlay over an opaque scrim consuming all background pointer events (preventing fall-through to `PagerViewer`). Observes `activePage.statusFlow`, decodes `activePage.stream` on `Dispatchers.IO` via `InputStream.use {}` with `BitmapFactory` downsampling capped to display dimensions (cached in `CompanionPeekController`'s `LruCache`), and renders with `ContentScale.Fit`. Shows a loading indicator while downloading, and a fallback notice on `isOutOfBounds`, `Page.State.Error`, or null decode. Renders the floating `EN Offset: ±N` stepper pill (`-1` / `+1`) at the bottom. In `TAP_TO_TOGGLE` mode, tapping the overlay background dismisses peeking.
    *   `FloatingPeekButton`: Compact, semi-transparent corner button rendered above `CompanionPeekOverlay` whenever `companionPeek.isAvailable && (!menuVisible || isPeeking)` so it stays mounted during hold-to-peek and `detectTapGestures(onPress = ...)` is never cancelled mid-hold. Supports both `HOLD_TO_PEEK` and `TAP_TO_TOGGLE`.

#### 15. `app/src/main/java/eu/kanade/presentation/reader/appbars/ReaderAppBars.kt` (Modify)
*   **Type / Scope:** Reader HUD Bars
*   **Proposed Changes:** Suppress `ReaderAppBars` visibility while `isPeeking == true` so the English page is unobstructed. When the HUD is open and `companionPeek.isAvailable`, render a compact `EN Offset: ±N` (`-1` / `+1`) stepper pill above `ReaderBottomBar` so users can adjust alignment one-handed in `HOLD_TO_PEEK` mode. (`ReaderBottomBar.kt` does not need a duplicate Peek button.)

#### 16. `app/src/main/java/eu/kanade/tachiyomi/ui/reader/ReaderActivity.kt` (Modify)
*   **Type / Scope:** Reader Activity & Volume-Key Handling
*   **Proposed Changes:** Host `CompanionPeekOverlay` and `FloatingPeekButton` in the reader Compose root above the viewer container. In `dispatchKeyEvent`, when `bilingualPeekVolumeKey` is enabled and `companionPeek.isAvailable`, guard `ACTION_DOWN` with `event.repeatCount == 0`, store `downEvent`, start a `ViewConfiguration.getLongPressTimeout()` timer, consume repeated `ACTION_DOWN` events while active, and on short press (`ACTION_UP` before timeout) replay `downEvent` + `ACTION_UP` through normal handling without re-intercepting. Cancel any pending timer and call `viewModel.setPeeking(false)` in `onPause()` and `onWindowFocusChanged(false)`.

#### 17. `app/src/main/java/eu/kanade/presentation/more/settings/screen/SettingsJapaneseLearningScreen.kt` (Create)
*   **Type / Scope:** Settings Screen
*   **Proposed Changes:** Implement `SearchableSettings` screen with the **Bilingual Peek** preference group (`bilingualPeekEnabled`, `bilingualPeekMode`, `bilingualPeekVolumeKey`).

#### 18. `app/src/main/java/eu/kanade/presentation/more/settings/screen/SettingsMainScreen.kt` & `app/src/main/java/eu/kanade/presentation/more/settings/screen/SettingsSearchScreen.kt` (Modify)
*   **Type / Scope:** Settings Navigation & Search Index
*   **Proposed Changes:** Register `SettingsJapaneseLearningScreen` in `SettingsMainScreen.getItems()` and add it to `SettingsSearchScreen`'s searchable screen list.

#### 19. `app/src/test/java/eu/kanade/domain/companion/interactor/ResolveCompanionChapterTest.kt` (Create)
*   **Type / Scope:** Unit Tests
*   **Proposed Changes:** Verify explicit link precedence over auto-pairing, `primarySource.lang == "ja"` auto-pair guard, same-URL `en` auto-pairing via `GetFavorites`, `chapter_number` matching with epsilon and `-1.0` exclusion, downloaded-first tie-breaking, and composite-key `page_offset` loading.

### Verification Plan

*   **Compilation/Build:** Run `./gradlew :app:assembleDebug` and verify zero Kotlin, Compose, or SQLDelight compilation errors.
*   **Unit Tests:** Run `./gradlew :app:testDebugUnitTest --tests "eu.kanade.domain.companion.*"` and verify all `ResolveCompanionChapterTest` cases pass.
*   **SQLDelight Schema Verification:** Verify `18.sqm` compiles cleanly with SQLDelight's schema generator during `:data:compileDebugKotlin`.
*   **Manual E2E Verification (Debug APK):**
    1.  Link a JP manga to an EN library manga via Manga Details → Overflow → **Link English Companion**; verify persistence across app restart and unlinking.
    2.  Open a JP chapter in R2L Pager mode; verify JP renders immediately, floating Peek button appears when HUD is closed, and holding it displays the EN page while hiding any open HUD bars.
    3.  Adjust `EN Offset` (`-1 / +1`), release, re-peek, and reopen the chapter to verify offset persistence.
    4.  Transition directly to the next chapter inside the reader and verify the new chapter's companion loads cleanly without stale pages.
    5.  Test `Tap to Toggle` mode and `Volume-Key Hold to Peek` under **Settings → Japanese Learning**.
    6.  Open an unpaired manga and a Webtoon-mode chapter; verify Peek controls stay hidden with no crashes.

--------------------------------------------------------------------------------

<!-- Provenance: Indicates initial structural drafting via EGM. -->

*Drafted with EGM*
