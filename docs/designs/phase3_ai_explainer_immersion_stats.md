# Phase 3: Contextual AI Grammar Explainer & Character-Count Immersion Analytics

*   **Status:** Ready for Implementation (post-`egm-review` revision)
*   **Date:** 2026-12-18
*   **Scope:** Phase 3 ONLY (no Phase 4 scaffolding)

--------------------------------------------------------------------------------

## Overview

Phase 1 enabled mid-chapter JP ↔ EN companion peeking, and Phase 2 added background pre-OCR (`ReaderPreOcrController`) and end-of-chapter AnkiDroid recap export (`SessionLookupController` + `ChapterRecapSheet`).

Phase 3 adds two features on top of Yomihon's existing OCR cache, SQLDelight database, DI (`Injekt`), settings framework, and Statistics screen:

1.  **Contextual AI Grammar Explainer ("Explain This Bubble"):** Adds a **Dictionary | Explain** toggle inside the reader's OCR overlay (`OcrResultBottomSheet`, with `OcrResultPopup` handing off to the bottom sheet when **Explain** is tapped). It gathers the active speech bubble plus up to 2 spatially nearest neighbor bubbles from cached page OCR (`OcrRepository.getCachedPage`) and sends them to either **Gemini API** (default model: `gemini-3.5-flash-lite`) or a **custom OpenAI-compatible endpoint** (e.g., Ollama / LM Studio).
2.  **Character-Count Immersion Analytics:** Persists daily Japanese character counts (Hiragana, Katakana, CJK Unified Ideographs), pages read, lookups, and reading time in a new `daily_immersion_stats` SQLDelight table (`immersion_stats.sq` + `19.sqm`), tracks dwell time (`>= 3s`) in the reader via `ImmersionTrackerController`, and displays a **Japanese Immersion** card on the existing `StatsScreen`.

## Goals

*   **Contextual grammar explanations:** Explain grammar, contractions, slang, and implied subjects using the target bubble plus up to 2 spatially nearest neighbor bubbles on the same page, formatted as 2–4 concise bullet points.
*   **Dual provider support with isolated credentials and model names:** Support Google **Gemini API** (default: `gemini-3.5-flash-lite`) and **Custom OpenAI-Compatible** endpoints (allowing an empty API key), with separate encrypted API key slots and separate model-name preferences per provider so switching providers never leaks a Gemini key or sends a Gemini model name to a custom endpoint.
*   **Encrypted API key storage without new dependencies:** Encrypt per-provider API keys using Android Keystore (`AES/GCM/NoPadding`, 256-bit) backed by a private `SharedPreferences` file (`jl_secure_prefs`).
*   **Always-discoverable unconfigured state:** Keep the **Explain** toggle visible even when no provider is configured (Gemini without API key, or OpenAI-compatible without endpoint URL). Selecting **Explain** while unconfigured displays an inline empty state with a **Configure** button that navigates directly to **Settings → Japanese Learning** via `SettingsScreen.Destination.JapaneseLearning`.
*   **Deduplicated character tracking:** Count Japanese characters (`\u3040-\u309F`, `\u30A0-\u30FF`, `\u4E00-\u9FFF`) from cached OCR after a `>= 3s` foreground dwell on a JP page (and wait for `ocrRepository.cachedPageUpdates` if OCR finishes while the user is still on the page), deduplicating `(chapterId, pageIndex)` per session.
*   **Minimal, idiomatic reuse:** Reuse `OcrRepository`, `Database`, `Injekt`, `JapaneseLearningPreferences`, `SettingsJapaneseLearningScreen`, `TextPreference`, `StatsScreen` / `SectionCard` / `StatsItem`, and `kotlinx.serialization.json`.

## Non-Goals

*   **Phase 4 features (explicitly excluded):** Perceptual hash (pHash) auto-alignment, `known_words` sync/underlines, and furigana blur/generation overlays are out of scope.
*   **Streaming SSE responses:** Initial implementation uses single-shot HTTP responses with a loading indicator to avoid SSE parsing differences across OpenAI-compatible servers.
*   **Persistent explanation history:** Explanations are cached only in memory for the current reader session.
*   **Cloud backup of API keys or immersion stats:** `jl_secure_prefs` holds device-local secrets and is excluded from backups via the app's existing `android:allowBackup="false"` setting (`app/src/main/AndroidManifest.xml:42`). Keys are never mirrored into `PreferenceStore` or displayed in settings summaries.
*   **Shared `EditTextPreference` framework changes:** `Preference.kt` and `EditTextPreferenceWidget.kt` remain untouched; API key entry uses a standalone `TextPreference` + password `AlertDialog` inside `SettingsJapaneseLearningScreen.kt`.

## Codebase Findings (Reuse Inventory)

| Existing Asset | Path | How Phase 3 Reuses It |
| :--- | :--- | :--- |
| OCR overlay & sheet/popup | `app/.../presentation/reader/OcrResultOverlay.kt`<br>`OcrResultBottomSheet.kt`<br>`OcrResultPopup.kt` | Add 4 optional parameters (`grammarState`, `isGrammarExplainerConfigured`, `onExplainClick`, `onConfigureGrammarClick`); `OcrResultPopup` hands off to `OcrResultBottomSheet` when **Explain** is tapped and forwards all 4 params at the `placement == null` fallback (`L86`) |
| Reader dialog & controllers | `app/.../ui/reader/ReaderActivity.kt`<br>`ReaderViewModel.kt`<br>`ReaderPreOcrController.kt`<br>`SessionLookupController.kt` | Own `GrammarExplainerController` & `ImmersionTrackerController` in `ReaderViewModel`; pass `selection.regionOrder` directly into `showOcrResult(...)`; reset grammar state inside `closeDialog()`; cancel pending dwell timer on `ON_STOP` |
| Cross-Activity Settings route | `app/.../ui/main/MainActivity.kt`<br>`app/.../ui/setting/SettingsScreen.kt` | Add `SettingsScreen.Destination.JapaneseLearning(4)` and a `Constants.SHORTCUT_JAPANESE_LEARNING` (or intent action) branch in `MainActivity.handleIntentAction` |
| OCR cache & updates | `domain/.../ocr/repository/OcrRepository.kt`<br>`data/.../ocr/OcrRepositoryImpl.kt` | Reuse `GetCachedPageOcr` (`getCachedPage`) and `OcrRepository.cachedPageUpdates` (`SharedFlow<Pair<Long, Int>>`) |
| JSON serialization | `data/build.gradle.kts` | `kotlinx-serialization-json` is already a dependency of `data`; add `testImplementation(libs.okhttp.mockwebserver)` for `GrammarExplainerRepositoryImplTest` |
| Network client | *(dedicated client)* | Do **not** derive from `NetworkHelper.client.newBuilder()` (it inherits `cookieJar`, `CloudflareInterceptor`, `UserAgentInterceptor`, and DoH). Build a minimal `OkHttpClient` with `Dns.SYSTEM` and no interceptors |
| Encrypted prefs | *(none found)* | Implement `AndroidKeystoreSecretStore` (`SecretStore`) in `data` |
| SQLDelight schema & migrations | `data/.../sqldelight/tachiyomi/data/companion_manga.sq`<br>`data/.../sqldelight/tachiyomi/migrations/18.sqm` | Add `immersion_stats.sq` + `19.sqm` in the main `Database` (same pattern as `CompanionMangaRepositoryImpl`) |
| Preferences & settings | `domain/.../companion/service/JapaneseLearningPreferences.kt`<br>`app/.../settings/screen/SettingsJapaneseLearningScreen.kt` | Add Phase 3 keys and two new `PreferenceGroup`s (`AI Grammar Explainer`, `Reading Aids & Stats`) using `TextPreference` + password `AlertDialog` for API keys |
| Statistics screen | `app/.../ui/stats/StatsScreen.kt`<br>`StatsScreenModel.kt`<br>`app/.../more/stats/StatsScreenContent.kt`<br>`StatsScreenState.kt`<br>`data/StatsData.kt` | Add `StatsData.Immersion`, nullable `immersion` on `StatsScreenState.Success`, load in `StatsScreenModel.init`, render one `SectionCard` |
| DI | `app/.../domain/DomainModule.kt` | Register `SecretStore`, `GrammarExplainerRepository`, `ImmersionStatsRepository`, and `GetImmersionStatsSummary` |

--------------------------------------------------------------------------------

## Technical Design

### High-Level Architecture

```mermaid
flowchart TD
    subgraph App["app: Reader, Settings & Stats"]
        RA["ReaderActivity + OcrResultOverlay"]
        OS["OcrResultBottomSheet / OcrResultPopup"]
        RVM["ReaderViewModel"]
        GEC["GrammarExplainerController"]
        ITC["ImmersionTrackerController"]
        SET["SettingsJapaneseLearningScreen"]
        MAIN["MainActivity / SettingsScreen"]
        ST["StatsScreenModel + StatsScreenContent"]
    end

    subgraph Domain["domain: Contracts & Pure Logic"]
        GCB["JapaneseGrammarContextBuilder"]
        JCC["JapaneseCharacterCounter"]
        GIS["GetImmersionStatsSummary"]
        JLP["JapaneseLearningPreferences"]
        SEC_IF["SecretStore"]
        GER_IF["GrammarExplainerRepository"]
        ISR_IF["ImmersionStatsRepository"]
        OCR_IF["OcrRepository (existing)"]
    end

    subgraph Data["data: Storage & Network"]
        GER["GrammarExplainerRepositoryImpl"]
        SEC["AndroidKeystoreSecretStore"]
        ISR["ImmersionStatsRepositoryImpl"]
        DB["Database (immersion_stats.sq / 19.sqm)"]
        HTTP["Dedicated OkHttpClient (Dns.SYSTEM)"]
    end

    RA --> OS
    OS --> RVM
    OS -. "Configure" .-> MAIN
    MAIN --> SET
    RVM --> GEC
    RVM --> ITC
    GEC --> OCR_IF
    GEC --> GCB
    GEC --> GER_IF
    GER_IF -.-> GER
    GER --> SEC_IF
    GER --> JLP
    GER --> HTTP
    ITC --> OCR_IF
    ITC --> JCC
    ITC --> ISR_IF
    ISR_IF -.-> ISR
    ISR --> DB
    ST --> GIS
    ST --> JLP
    GIS --> ISR_IF
    SET --> JLP
    SET --> SEC_IF
    SEC_IF -.-> SEC
```

### Alternatives Considered

| Decision | Chosen Approach | Rejected Alternative | Why |
| :--- | :--- | :--- | :--- |
| API key encryption | `AndroidKeystoreSecretStore` (`AES/GCM/NoPadding`) | `androidx.security:security-crypto` | `security-crypto` is deprecated and adds a new dependency; Keystore + private `SharedPreferences` requires zero extra dependencies. |
| API key storage | Separate per-provider slots (`gemini_api_key`, `openai_api_key`) | Single shared API key slot | Prevents accidentally sending a Gemini key as `Authorization: Bearer` when switching to a custom endpoint. |
| HTTP client | Dedicated minimal `OkHttpClient` (`Dns.SYSTEM`, no cookies/interceptors) | `networkHelper.client.newBuilder()` | `.newBuilder()` still inherits `cookieJar`, `CloudflareInterceptor`, `UserAgentInterceptor`, and DoH, which leak cookies, hijack 403/503s, and break local LAN/mDNS Ollama hosts. |
| API key settings UI | `TextPreference` + password `AlertDialog` | `isPassword` flag on `EditTextPreference` | `EditTextPreference` requires non-null `PreferenceData<String>` (which would encourage storing keys in unencrypted `PreferenceStore`) and modifies shared widgets for one field. |
| Response delivery | Single-shot HTTP request + spinner | Streaming SSE | Avoids SSE dialect/proxy edge cases across Ollama and LM Studio servers for short 2–4 bullet responses. |
| Popup UX | Hand off from `OcrResultPopup` to `OcrResultBottomSheet` when **Explain** is tapped | Inline `Dictionary | Explain` pane inside scaled popup | `OcrResultPopup` applies `scaledDensity` and clips tightly to anchor bounds, leaving too little height for multi-bullet explanations. |
| Domain layer | Call `GrammarExplainerRepository` and `ImmersionStatsRepository` directly | Zero-logic wrapper interactors (`ExplainGrammar`, `RecordImmersionPage`, `RecordImmersionLookup`) | Eliminates boilerplate files; `GetImmersionStatsSummary` is retained because it contains streak and 7-day aggregation logic. |
| Dwell OCR readiness | Post-dwell `getCachedPageOcr` + await matching `cachedPageUpdates` emission | Single post-dwell check only | `backgroundPreOcrEnabled` defaults to `false`, so on-demand OCR finishing while the user is on the page would otherwise be missed. |

### Risks & Limits

*   **Keystore invalidation / lock-screen reset:** If Android invalidates the Keystore key (e.g., device restore or rare OEM bug), decryption throws `GeneralSecurityException`. `AndroidKeystoreSecretStore` deletes the unreadable entry, records a `keyInvalidated` flag, and returns `""`; Settings surfaces a one-line notice prompting re-entry.
*   **Cleartext HTTP & user CA trust:** The app's `network_security_config.xml` sets `cleartextTrafficPermitted="true"` and trusts `<certificates src="user" />` globally for Mihon sources. For `OPENAI_COMPATIBLE`, the client validates `http`/`https` schemes only and refuses/warns before sending a non-blank API key to a non-loopback/non-LAN `http://` host.
*   **Remote LLM privacy & cost:** Selected bubble text and up to 2 neighbor bubbles are transmitted to the user's configured provider. Input lengths are capped (`targetText` ≤ 500 chars, each neighbor ≤ 300 chars) to prevent accidental full-page OCR merges from inflating token cost or hitting context limits.
*   **`reading_time_ms` accuracy (v1):** Recorded as the `3_000L` ms dwell floor upon page count confirmation (no page-leave elapsed-time flush in v1).
*   **Timezone boundary:** `LocalDate.now().toEpochDay()` uses the device's default timezone; crossing timezones or midnight mid-session shifts the bucket to the current local day.
*   **Session-scoped deduplication:** `countedPages` is in-memory per reader session; closing and reopening a chapter (or process death) can recount previously read pages.

--------------------------------------------------------------------------------

### Part A: Contextual AI Grammar Explainer

#### 1. Context Assembly (`JapaneseGrammarContextBuilder`)

*   Input: `targetText: String`, `pageResult: OcrPageResult?`, `targetRegionOrder: Int?`, `targetBoundingBox: OcrBoundingBox?`.
*   If `pageResult == null` or `pageResult.regions.size <= 1`, return `GrammarExplanationContext(targetText, neighborTexts = emptyList())`.
*   Identify the target region by `targetRegionOrder` first, then best bounding-box overlap/distance (`targetBoundingBox`), then normalized text match.
*   Compute squared Euclidean distance between the target region's box center and every other non-blank region's box center; pick the **2 nearest** distinct neighbors and sort those 2 by `region.order` to preserve reading order.
*   If bounding boxes are invalid (`!isValid()`), fall back to the 2 closest regions by `abs(region.order - target.order)`.
*   **Prompt truncation caps:** `MAX_TARGET_CHARS = 500`, `MAX_NEIGHBOR_CHARS = 300`.
*   **Exact `regionOrder` plumbing (B4):** Add `val regionOrder: Int? = null` to both `ReaderViewModel.Dialog.OcrResult` and `ReaderViewModel.showOcrResult(...)`. In `ReaderActivity.showOcrResult(selection)`, pass `selection.regionOrder` directly (do **not** read `activeOcrOverlaySession?.selection?.regionOrder`, which is `null` in `SHEET` mode and popup fallback at `ReaderActivity.kt:1279–1284`).

#### 2. Encrypted API Key Storage (`SecretStore` / `AndroidKeystoreSecretStore`)

*   Interface in `domain/src/main/java/mihon/domain/grammar/service/SecretStore.kt`:
    ```kotlin
    interface SecretStore {
        fun getApiKey(provider: AiProvider): String
        fun setApiKey(provider: AiProvider, apiKey: String)
        fun hasApiKey(provider: AiProvider): Boolean
        fun consumeInvalidationNotice(provider: AiProvider): Boolean
    }
    ```
*   Implementation in `data/src/main/java/mihon/data/grammar/AndroidKeystoreSecretStore.kt`:
    *   **Separate storage keys per provider (B1):** `gemini_api_key` and `openai_api_key` inside private `SharedPreferences` (`"jl_secure_prefs"`, `MODE_PRIVATE`).
    *   **Keystore parameters (M6):** Alias `"jl_ai_api_key_master"`, `KeyGenParameterSpec` with `KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT`, `BLOCK_MODE_GCM`, `ENCRYPTION_PADDING_NONE`, `keySize = 256`, `setRandomizedEncryptionRequired(true)`, and **no** `setUserAuthenticationRequired(true)`.
    *   Format: `Base64(iv):Base64(ciphertext)` (`Base64.NO_WRAP`).
    *   Thread safety: `@Synchronized` around all reads/writes/key generation.
    *   Error/invalidation handling: On `GeneralSecurityException`, remove the corrupted pref entry, mark `invalidated_<provider> = true`, log at `WARN` without key contents, and return `""`.
    *   Backup exclusion: `app/src/main/AndroidManifest.xml:42` already sets `android:allowBackup="false"`, and `jl_secure_prefs` is separate from Mihon's backup and `PreferenceStore`.

#### 3. LLM Client (`GrammarExplainerRepositoryImpl`)

*   **Dedicated minimal `OkHttpClient` (B2):**
    ```kotlin
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .dns(Dns.SYSTEM)
        .cache(null)
        .build()
    ```
    No `cookieJar`, no `CloudflareInterceptor`, no `UserAgentInterceptor`, no `HttpLoggingInterceptor`, and no DoH.
*   **System prompt (shared across providers):**
    > *"Explain the grammar, contractions, slang, and implied subject of the target Japanese manga bubble in 2–4 concise bullet points. Keep it brief and practical for a Japanese learner."*
*   **User prompt format:**
    ```text
    Context bubbles (same page):
    - <neighbor 1>
    - <neighbor 2>

    Target bubble:
    <targetText>
    ```
    (Omits `Context bubbles` when `neighborTexts` is empty.)
*   **Provider 1 — `AiProvider.GEMINI`:**
    *   Endpoint: `https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent`
    *   Default model: **`gemini-3.5-flash-lite`** (`pref_jl_ai_gemini_model_name`).
    *   Auth: `x-goog-api-key: <geminiApiKey>` header.
    *   Extracts `candidates.firstOrNull()?.content?.parts?.joinToString("") { it.text }.trim()`.
*   **Provider 2 — `AiProvider.OPENAI_COMPATIBLE`:**
    *   URL normalization: trims whitespace and trailing `/`; validates scheme is `http` or `https` (otherwise returns `INVALID_ENDPOINT`). If path ends with `/chat/completions`, use as-is; else if ends with `/v1`, append `/chat/completions`; else append `/v1/chat/completions`.
    *   Cleartext check (M5): if scheme is `http` and host is not loopback (`localhost`, `127.0.0.1`, `::1`) or RFC1918/link-local LAN (`10.x`, `172.16–31.x`, `192.168.x`, `*.local`) and API key is non-blank, return `INSECURE_ENDPOINT` error instead of sending the key in cleartext.
    *   Auth: adds `Authorization: Bearer <openaiApiKey>` **only** if `openaiApiKey` is non-blank.
    *   Model: reads `pref_jl_ai_openai_model_name` (separate from Gemini!). If blank, returns `MISSING_MODEL`.
    *   Body: `{ "model": "<model>", "messages": [{"role":"system",...},{"role":"user",...}], "temperature": 0.2 }`.
    *   Extracts `choices.firstOrNull()?.message?.content?.trim()`.
*   **Typed errors (`GrammarExplanationResult.Error`):** `MISSING_API_KEY`, `MISSING_ENDPOINT`, `INVALID_ENDPOINT`, `INSECURE_ENDPOINT`, `MISSING_MODEL`, `HTTP_ERROR`, `NETWORK_ERROR`, `EMPTY_RESPONSE`, `PARSE_ERROR`. Rethrows `CancellationException`.

#### 4. Preferences & `GrammarExplainUiState`

*   In `JapaneseLearningPreferences.kt`:
    *   `aiProvider()` → `getEnum("pref_jl_ai_provider", AiProvider.GEMINI)`
    *   `aiGeminiModelName()` → `getString("pref_jl_ai_gemini_model_name", "gemini-3.5-flash-lite")`
    *   `aiOpenAiModelName()` → `getString("pref_jl_ai_openai_model_name", "")`
    *   `aiEndpointUrl()` → `getString("pref_jl_ai_endpoint_url", "")`
    *   `trackImmersionStatsEnabled()` → `getBoolean("pref_jl_track_immersion_stats", true)`
*   `GrammarExplainUiState` (defined in `eu.kanade.tachiyomi.ui.reader.GrammarExplainerController.kt`):
    *   `data object Idle`
    *   `data object Loading`
    *   `data class Success(val text: String)`
    *   `data class Error(val message: String)`

#### 5. Reader State, Overlay UI & Cross-Activity Navigation

*   `GrammarExplainerController` (owned by `ReaderViewModel`, calls `GrammarExplainerRepository` directly — M9):
    *   Exposes `val state: StateFlow<GrammarExplainUiState>`.
    *   In-memory `LinkedHashMap` LRU cache (max 20 entries) keyed by `(provider, normalizedEndpointUrl, model, targetText, neighborTexts)`.
    *   Cancels active `Job` on new `explain(...)` call or `reset()`.
    *   `fun isConfigured(): Boolean`:
        *   `GEMINI` → `secretStore.hasApiKey(AiProvider.GEMINI)`
        *   `OPENAI_COMPATIBLE` → `endpointUrl.isNotBlank() && openAiModelName.isNotBlank()`
    *   **Exact reset hook:** Call `grammarExplainerController.reset()` inside `ReaderViewModel.closeDialog()` (covers overlay dismiss, `onPageSelected`, and entering selection mode).
*   `OcrResultOverlay.kt`, `OcrResultBottomSheet.kt`, `OcrResultPopup.kt`:
    *   All 3 accept the same 4 optional parameters with backward-compatible defaults:
        *   `grammarState: GrammarExplainUiState = GrammarExplainUiState.Idle`
        *   `isGrammarExplainerConfigured: Boolean = false`
        *   `onExplainClick: (() -> Unit)? = null`
        *   `onConfigureGrammarClick: (() -> Unit)? = null`
    *   **`OcrResultBottomSheet`:** Renders a compact `Dictionary | Explain` pill toggle bar above `DictionaryResults` (visible even when partially expanded) when `onExplainClick != null`.
        *   If `Explain` is selected while `!isGrammarExplainerConfigured`, displays an inline prompt with a **Configure** button invoking `onConfigureGrammarClick`.
        *   If configured, invokes `onExplainClick()` (when `grammarState is Idle`) and displays `GrammarExplanationPane` (`Loading`, scrollable `SelectionContainer` for `Success`, or error message + **Retry** button).
    *   **`OcrResultPopup` (M8):**
        *   Forwards all 4 optional parameters to its `placement == null` fallback call to `OcrResultBottomSheet` (`OcrResultPopup.kt:86`).
        *   Shows a single slim **Explain** icon/chip action in the popup; tapping it hands off to `OcrResultBottomSheet` (e.g., via an `expandToSheetWithExplain` state in `OcrResultOverlay`) so multi-bullet explanations have full sheet width/height.
*   **Cross-Activity navigation (B3):**
    *   `SettingsScreen.kt`: Add `data object JapaneseLearning : Destination(4)` and map `Destination.JapaneseLearning.id -> SettingsJapaneseLearningScreen`.
    *   `MainActivity.kt`: Add `Constants.SHORTCUT_JAPANESE_LEARNING` (or `"eu.kanade.tachiyomi.action.JAPANESE_LEARNING_SETTINGS"`) in `handleIntentAction` → `navigator.popUntilRoot(); navigator.push(SettingsScreen(SettingsScreen.Destination.JapaneseLearning))`.
    *   `ReaderActivity.kt`: `onConfigureGrammarClick` launches `MainActivity` with that intent action.

--------------------------------------------------------------------------------

### Part B: Character-Count Immersion Analytics

#### 1. Database Schema (`immersion_stats.sq` + `19.sqm`)

Next migration in `data/src/main/sqldelight/tachiyomi/migrations/` is **`19.sqm`** (after `18.sqm`):

```sql
CREATE TABLE daily_immersion_stats(
    date_epoch_day INTEGER NOT NULL PRIMARY KEY,
    characters_read INTEGER NOT NULL DEFAULT 0,
    pages_read INTEGER NOT NULL DEFAULT 0,
    lookups_count INTEGER NOT NULL DEFAULT 0,
    reading_time_ms INTEGER NOT NULL DEFAULT 0
);
```

Queries in `immersion_stats.sq`:
*   `upsertIncrementPage(dateEpochDay, charactersRead, readingTimeMs)`
*   `upsertIncrementLookups(dateEpochDay, delta)`
*   `getStatsInRange(startEpochDay, endEpochDay)`
*   `getActiveDaysDescending(maxEpochDay)`
*   `getTotalLookups()`

#### 2. Character Counter (`JapaneseCharacterCounter`)

In `domain/src/main/java/mihon/domain/immersion/service/JapaneseCharacterCounter.kt`:
```kotlin
object JapaneseCharacterCounter {
    fun count(text: String): Int = text.count { ch ->
        ch in '\u3040'..'\u309F' || // Hiragana
            ch in '\u30A0'..'\u30FF' || // Katakana
            ch in '\u4E00'..'\u9FFF'    // CJK Unified Ideographs
    }
}
```
All callers use `JapaneseCharacterCounter.count(text)` (M1).

#### 3. Reader Dwell Tracking (`ImmersionTrackerController`)

Constructor (injectable for deterministic unit tests — M4):
```kotlin
class ImmersionTrackerController(
    private val japaneseLearningPreferences: JapaneseLearningPreferences,
    private val ocrRepository: OcrRepository,
    private val immersionStatsRepository: ImmersionStatsRepository,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val todayEpochDay: () -> Long = { LocalDate.now().toEpochDay() },
)
```

*   `countedPages = ConcurrentHashMap.newKeySet<Pair<Long, Int>>()` (thread-safe).
*   `recordedLookupKeys = ConcurrentHashMap.newKeySet<String>()` (cleared when chapter changes or `cleanup()`).
*   `onPageSelected(page: ReaderPage, source: Source?)`:
    1.  Cancel previous pending dwell job.
    2.  Return if `page is InsertPage`, `!japaneseLearningPreferences.trackImmersionStatsEnabled().get()`, or source is not JP-eligible (`source is LocalSource || source.lang == "ja"`).
    3.  Let `chapterId = page.chapter.chapter.id ?: return`, `key = chapterId to page.index`.
    4.  Return if `key in countedPages`.
    5.  Launch cancellable dwell coroutine:
        *   `delay(DWELL_THRESHOLD_MS)` (`3_000L`).
        *   `val ocrResult = ocrRepository.getCachedPage(chapterId, page.index)`
        *   **M3 reactive fallback:** if `ocrResult == null`, await `ocrRepository.cachedPageUpdates.first { it.first == chapterId && it.second == page.index }`, then re-read `ocrRepository.getCachedPage(chapterId, page.index)`.
        *   Count `chars = JapaneseCharacterCounter.count(ocrResult.text)`. Return if `chars <= 0`.
        *   If `countedPages.add(key)`: call `immersionStatsRepository.incrementPage(todayEpochDay(), chars, DWELL_THRESHOLD_MS)` (v1 keeps the 3s dwell floor — M4).
*   `onLookupRecorded(eventKey: String)`:
    *   `eventKey` format: `"${dialog.hashCode()}:${expression}|${reading}"` (or `System.identityHashCode(dialog)`), passed from `ReaderViewModel.recordLookup(...)`.
    *   Return if `!japaneseLearningPreferences.trackImmersionStatsEnabled().get()`.
    *   If `recordedLookupKeys.add(eventKey)`, launch `immersionStatsRepository.incrementLookups(todayEpochDay(), 1)`.
*   `onStop()` (called from `ReaderActivity`'s `Lifecycle.Event.ON_STOP` / `onStop()`): cancels pending dwell job so backgrounded/screen-off pages do not count (M4).
*   `cleanup()` (called from `ReaderViewModel.onCleared()`): cancels scope and clears sets.

#### 4. Streak & Summary Calculation (`GetImmersionStatsSummary`)

*   Retained as an interactor (M9) because it computes derived stats:
    *   `todayCharacters` / `todayPages` / `todayLookups` from today's row (defaults `0`).
    *   `last7DaysCharacters`: sum of `characters_read` for `[todayEpochDay - 6, todayEpochDay]`.
    *   `streakDays`: consecutive active days starting from `todayEpochDay` (or `todayEpochDay - 1` if today has no reading yet).
    *   `totalLookups`: sum across all rows.

#### 5. Stats Screen Integration

*   `StatsData.kt`: add `StatsData.Immersion(todayCharacters, last7DaysCharacters, streakDays, totalLookups)`.
*   `StatsScreenState.kt`: add `val immersion: StatsData.Immersion? = null`.
*   `StatsScreenModel.kt`: inject `GetImmersionStatsSummary` and `JapaneseLearningPreferences`. Load `immersion` inside `init { screenModelScope.launchIO { ... } }` when `trackImmersionStatsEnabled().get()` or `last7DaysCharacters > 0 || totalLookups > 0`.
*   `StatsScreenContent.kt`: if `state.immersion != null`, render `SectionCard(MR.strings.label_japanese_immersion)` with 4 `StatsItem`s:
    *   **Today** (number-formatted with locale grouping, e.g., `1,240`)
    *   **7 Days** (locale grouping, e.g., `8,450`)
    *   **Streak** (e.g., `5d`)
    *   **Lookups** (locale grouping)

--------------------------------------------------------------------------------

### Settings Screen Additions (`SettingsJapaneseLearningScreen.kt`)

Two new `PreferenceGroup`s:

1.  **AI Grammar Explainer**
    *   `Provider` (`ListPreference`: `Gemini API` / `Custom OpenAI-Compatible`)
    *   `API Key` (**B5:** `TextPreference` opening a local password `AlertDialog` backed directly by `SecretStore.getApiKey(provider)` / `setApiKey(provider, value)`; Save/Clear/Cancel buttons; subtitle shows `"Configured"` / `"Not set"`, plus a notice if `consumeInvalidationNotice(provider)` returned `true`)
    *   `Model Name` (`EditTextPreference`, dynamically bound to `aiGeminiModelName()` when provider is `GEMINI` or `aiOpenAiModelName()` when `OPENAI_COMPATIBLE`)
    *   `Endpoint URL` (`EditTextPreference`, `canBeBlank = true`, enabled when provider is `OPENAI_COMPATIBLE`)
2.  **Reading Aids & Stats**
    *   `Track Japanese Character Count` (`SwitchPreference`, default `true`)

--------------------------------------------------------------------------------

## Exact File Plan (3 Incremental Buildable Checkpoints)

### Checkpoint A — Domain, Data, Keystore & Network (builds & unit-tests independently)

**Create:**
1. `domain/src/main/java/mihon/domain/grammar/model/GrammarModels.kt` — `AiProvider` (`GEMINI`, `OPENAI_COMPATIBLE`), `GrammarExplanationContext`, `GrammarExplanationResult` (with typed error enum).
2. `domain/src/main/java/mihon/domain/grammar/repository/GrammarExplainerRepository.kt` — `suspend fun explain(context: GrammarExplanationContext): GrammarExplanationResult`.
3. `domain/src/main/java/mihon/domain/grammar/service/JapaneseGrammarContextBuilder.kt` — nearest-2-neighbor selector + truncation caps.
4. `domain/src/main/java/mihon/domain/grammar/service/SecretStore.kt` — per-provider encrypted secret store interface.
5. `domain/src/main/java/mihon/domain/immersion/model/ImmersionStatsModels.kt` — `DailyImmersionStats`, `ImmersionStatsSummary`.
6. `domain/src/main/java/mihon/domain/immersion/repository/ImmersionStatsRepository.kt` — repository contract (`incrementPage`, `incrementLookups`, `getStatsInRange`, `getActiveDaysDescending`, `getTotalLookups`).
7. `domain/src/main/java/mihon/domain/immersion/service/JapaneseCharacterCounter.kt` — `JapaneseCharacterCounter.count(text)`.
8. `domain/src/main/java/mihon/domain/immersion/interactor/GetImmersionStatsSummary.kt` — streak & 7-day aggregation interactor.
9. `data/src/main/sqldelight/tachiyomi/data/immersion_stats.sq` — table + queries.
10. `data/src/main/sqldelight/tachiyomi/migrations/19.sqm` — `CREATE TABLE IF NOT EXISTS daily_immersion_stats`.
11. `data/src/main/java/mihon/data/grammar/AndroidKeystoreSecretStore.kt` — AES-256/GCM Keystore implementation with per-provider keys.
12. `data/src/main/java/mihon/data/grammar/GrammarExplainerRepositoryImpl.kt` — dedicated minimal `OkHttpClient`, Gemini (`gemini-3.5-flash-lite`) + OpenAI-compatible + URL/cleartext validation.
13. `data/src/main/java/mihon/data/immersion/ImmersionStatsRepositoryImpl.kt` — SQLDelight repository.
14. `domain/src/test/java/mihon/domain/grammar/service/JapaneseGrammarContextBuilderTest.kt`
15. `domain/src/test/java/mihon/domain/immersion/service/JapaneseCharacterCounterTest.kt`
16. `data/src/test/java/mihon/data/grammar/GrammarExplainerRepositoryImplTest.kt` — `MockWebServer` tests for Gemini, OpenAI-compatible URL normalization, cleartext guard, optional auth, and error mapping.

**Modify:**
17. `data/build.gradle.kts` — add `testImplementation(libs.okhttp.mockwebserver)`.
18. `domain/src/main/java/mihon/domain/companion/service/JapaneseLearningPreferences.kt` — add `aiProvider`, `aiGeminiModelName`, `aiOpenAiModelName`, `aiEndpointUrl`, `trackImmersionStatsEnabled`.
19. `app/src/main/java/eu/kanade/domain/DomainModule.kt` — register `SecretStore`, `GrammarExplainerRepository`, `ImmersionStatsRepository`, `GetImmersionStatsSummary`.

### Checkpoint B — AI Grammar Explainer UI, Reader Wiring & Settings Deep-Link

**Create:**
20. `app/src/main/java/eu/kanade/tachiyomi/ui/reader/GrammarExplainerController.kt` — includes `GrammarExplainUiState`, LRU cache (keyed by provider + normalized endpoint + model + target + neighbors), request lifecycle.
21. `app/src/main/java/eu/kanade/presentation/reader/GrammarExplanationPane.kt` — loading / scrollable `SelectionContainer` / error + retry / unconfigured **Configure** prompt.

**Modify:**
22. `app/src/main/java/eu/kanade/presentation/reader/OcrResultOverlay.kt` — add 4 optional params; handle `OcrResultPopup` → `OcrResultBottomSheet` handoff state when **Explain** is tapped.
23. `app/src/main/java/eu/kanade/presentation/reader/OcrResultBottomSheet.kt` — add 4 optional params and compact `Dictionary | Explain` pill toggle bar + `GrammarExplanationPane`.
24. `app/src/main/java/eu/kanade/presentation/reader/OcrResultPopup.kt` — add 4 optional params, forward to `OcrResultBottomSheet` fallback (`L86`), render slim **Explain** chip that triggers handoff.
25. `app/src/main/java/eu/kanade/tachiyomi/ui/reader/ReaderViewModel.kt` — own `grammarExplainerController`, add `regionOrder: Int? = null` to `Dialog.OcrResult` and `showOcrResult(...)`, expose `explainBubble` / `isGrammarExplainerConfigured` / `resetGrammarExplanation`, call `resetGrammarExplanation()` in `closeDialog()`.
26. `app/src/main/java/eu/kanade/tachiyomi/ui/reader/ReaderActivity.kt` — pass `selection.regionOrder` directly into `showOcrResult(...)`, wire the 4 overlay params, launch `MainActivity` with Japanese Learning settings action on `onConfigureGrammarClick`.
27. `app/src/main/java/eu/kanade/tachiyomi/ui/setting/SettingsScreen.kt` — add `Destination.JapaneseLearning(4)`.
28. `app/src/main/java/eu/kanade/tachiyomi/ui/main/MainActivity.kt` — handle `SHORTCUT_JAPANESE_LEARNING` action in `handleIntentAction`.

### Checkpoint C — Immersion Tracker, Stats Screen & Settings UI

**Create:**
29. `app/src/main/java/eu/kanade/tachiyomi/ui/reader/ImmersionTrackerController.kt` — 3s dwell timer, `cachedPageUpdates` fallback, `ON_STOP` cancel, thread-safe dedup sets, injectable clock/epochDay/scope.
30. `app/src/test/java/eu/kanade/tachiyomi/ui/reader/ImmersionTrackerControllerTest.kt` — dwell threshold, `ON_STOP` cancel, `cachedPageUpdates` completion, session dedup, lookup dedup, toggle off.

**Modify:**
31. `app/src/main/java/eu/kanade/tachiyomi/ui/reader/ReaderViewModel.kt` — own `immersionTrackerController`, hook `onPageSelected`, `onStop`, `recordLookup` (passing `eventKey`), and `onCleared`.
32. `app/src/main/java/eu/kanade/tachiyomi/ui/reader/ReaderActivity.kt` — forward `onStop()` to `viewModel.immersionTrackerController.onStop()`.
33. `app/src/main/java/eu/kanade/presentation/more/stats/data/StatsData.kt` — add `StatsData.Immersion`.
34. `app/src/main/java/eu/kanade/presentation/more/stats/StatsScreenState.kt` — add `val immersion: StatsData.Immersion? = null`.
35. `app/src/main/java/eu/kanade/tachiyomi/ui/stats/StatsScreenModel.kt` — inject `GetImmersionStatsSummary` & `JapaneseLearningPreferences`, populate `immersion`.
36. `app/src/main/java/eu/kanade/presentation/more/stats/StatsScreenContent.kt` — render `JapaneseImmersionStats` `SectionCard` when `state.immersion != null`.
37. `app/src/main/java/eu/kanade/presentation/more/settings/screen/SettingsJapaneseLearningScreen.kt` — add **AI Grammar Explainer** (with `TextPreference` + password `AlertDialog`) and **Reading Aids & Stats** groups.
38. `i18n/src/commonMain/moko-resources/base/strings.xml` — add the keys listed below.

### Exact `strings.xml` Keys

```text
pref_jl_ai_group
pref_jl_ai_provider
pref_jl_ai_provider_gemini
pref_jl_ai_provider_openai_compatible
pref_jl_ai_api_key
pref_jl_ai_api_key_configured
pref_jl_ai_api_key_not_set
pref_jl_ai_api_key_invalidated
pref_jl_ai_model_name
pref_jl_ai_endpoint_url
pref_jl_reading_aids_stats_group
pref_jl_track_immersion_stats
pref_jl_track_immersion_stats_summary
ocr_tab_dictionary
ocr_tab_explain
ocr_explain_loading
ocr_explain_unconfigured
ocr_explain_configure
ocr_explain_retry
label_japanese_immersion
label_immersion_today
label_immersion_7_days
label_immersion_streak
label_immersion_lookups
```

--------------------------------------------------------------------------------

## Verification Plan

1.  **Build:** `.\gradlew.bat :app:assembleDebug` (confirms SQLDelight `19.sqm` compiles cleanly across modules).
2.  **Unit tests:**
    ```powershell
    .\gradlew.bat :domain:testDebugUnitTest :data:testDebugUnitTest :app:testDebugUnitTest `
      --tests "*JapaneseGrammarContextBuilderTest" `
      --tests "*JapaneseCharacterCounterTest" `
      --tests "*GrammarExplainerRepositoryImplTest" `
      --tests "*ImmersionTrackerControllerTest"
    ```
3.  **Emulator verification (`workout_phone`):**
    *   Verify **Settings → Japanese Learning** shows **AI Grammar Explainer** and **Reading Aids & Stats** groups, persists across navigation, and switches model-name preference cleanly per provider.
    *   Verify API key input is masked in the dialog and never stored in plaintext `SharedPreferences` or logged in `logcat`.
    *   Verify `OcrResultBottomSheet` keeps **Explain** visible when unconfigured, **Configure** opens **Settings → Japanese Learning**, and tapping **Explain** in `OcrResultPopup` hands off to `OcrResultBottomSheet`.
    *   Test OpenAI-compatible explanation flow against a local mock endpoint if no live Gemini API key is configured.
    *   Open a local JP chapter with cached OCR, dwell `>= 3s`, flip away and back (no double-count), inspect `daily_immersion_stats` via `run-as app.yomihon.dev`, and verify the **Japanese Immersion** card on **Stats**.
    *   Check `logcat` for `FATAL EXCEPTION` and confirm no API key values appear.
