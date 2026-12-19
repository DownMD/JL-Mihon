# Consolidated EGM Goldfish Review Report — Phase 3

*   **Target Document:** [`docs/designs/phase3_ai_explainer_immersion_stats.md`](../../phase3_ai_explainer_immersion_stats.md)
*   **Date:** 2026-12-18
*   **Mode:** Uninterrupted Full Flow (Stages 5, 6, 7, 9 — 8 parallel isolated Goldfish reviewers)
*   **Verdict:** **Needs revision before implementation.** Core architecture aligns with Yomihon conventions (`19.sqm`, `ReaderViewModel` controllers, `StatsScreen`, `SettingsJapaneseLearningScreen`), but 6 blockers and 10 major findings must be resolved first.

---

## Prioritized Action Items (Deduplicated)

### 🔴 Blockers

1.  **B1 — Split encrypted API key storage per provider to prevent cross-provider credential leaks**
    *   **Sources:** `egm-design` #1
    *   **Issue:** A single `getAiApiKey()` / `setAiApiKey()` slot shared between `GEMINI` and `OPENAI_COMPATIBLE` will send a user's Gemini API key as `Authorization: Bearer <gemini-key>` to a custom endpoint if the user switches providers without clearing the key.
    *   **Fix:** Store separate Keystore-encrypted slots per provider (e.g., `gemini_api_key` and `openai_api_key`), and read/write only the active provider's key.

2.  **B2 — Replace `networkHelper.client.newBuilder()` with a dedicated minimal `OkHttpClient`**
    *   **Sources:** `egm-design` #2, `egm-inventive-catalyst` #1, `egm-zoom-out` #8
    *   **Issue:** Clearing `networkInterceptors()` removes `HttpLoggingInterceptor` (`NetworkHelper.kt:39`), but `.newBuilder()` still inherits `cookieJar` (`L22`), `CloudflareInterceptor` (`L61`), `UserAgentInterceptor` (`L33`), and DoH (`L42–56`). This leaks Mihon cookies, triggers unexpected WebView handling on 403/503, and breaks LAN/mDNS hostnames (e.g., `http://ollama.local:11434`) when DoH is enabled.
    *   **Fix:** Construct a dedicated `OkHttpClient.Builder()` with `Dns.SYSTEM`, `cache(null)`, no `CookieJar`, and no interceptors (optionally sharing `connectionPool` / `dispatcher`).

3.  **B3 — Specify cross-Activity navigation from `ReaderActivity` to `SettingsJapaneseLearningScreen` (add missing files)**
    *   **Sources:** `egm-codebase-details` #1, `egm-implementation-readiness` #1, `egm-zoom-out` #2
    *   **Issue:** `ReaderActivity` is a standalone `BaseActivity` and cannot push a Voyager screen directly. `MainActivity.handleIntentAction` (`L540–544`) only supports `ACTION_APPLICATION_PREFERENCES -> SettingsScreen()`, and `SettingsScreen.Destination` (`L85–90`) has no `JapaneseLearning` entry. Neither file is in `Files to Modify`.
    *   **Fix:** Add a `JapaneseLearning` destination to `SettingsScreen.Destination` and wire the intent/action in `MainActivity.kt`, listing both files in `Files to Modify`.

4.  **B4 — Pass `selection.regionOrder` directly into `ReaderViewModel.showOcrResult(...)`**
    *   **Sources:** `egm-codebase-details` #2, #5; `egm-design` #11; `egm-implementation-readiness` #4
    *   **Issue:** `ReaderActivity.showOcrResult(selection)` (`L1274–1294`) only sets `activeOcrOverlaySession` in popup mode; in `SHEET` mode (or popup fallback) it clears it to `null`. Reading `activeOcrOverlaySession?.selection?.regionOrder` yields `null` in sheet mode.
    *   **Fix:** Add `regionOrder: Int? = null` to `ReaderViewModel.showOcrResult(...)` and pass `selection.regionOrder` directly from `ReaderActivity`.

5.  **B5 — Commit to `TextPreference` + password `AlertDialog` for API key entry**
    *   **Sources:** `egm-style` #1, `egm-implementation-readiness` #2, `egm-codebase-details` #4, `egm-comprehension` #2, `egm-structural` #4, `egm-zoom-out` #1, `egm-inventive-catalyst` #5
    *   **Issue:** The doc simultaneously commits to adding `isPassword` to `EditTextPreference` (`L46`) and hedges with `TextPreference` + `AlertDialog` (`L277`). `EditTextPreference` requires a non-null `PreferenceData<String>` (`Preference.kt:138`), contradicting the rule against storing API keys in `PreferenceStore`. Neither `Preference.kt` nor `EditTextPreferenceWidget.kt` is in `Files to Modify`.
    *   **Fix:** Remove the `isPassword` / `EditTextPreference` option and mandate `TextPreference` + a local password `AlertDialog` in `SettingsJapaneseLearningScreen.kt` (Save/Clear/Cancel; `"Configured"` / `"Not set"` subtitle).

6.  **B6 — Add mandatory `Alternatives Considered` and `Risks & Limits` sections**
    *   **Sources:** `egm-structural` #1, #2; `egm-design` #3
    *   **Issue:** Missing required sections per `feature-spec-standard.md` (and `phase2_pre_ocr_lookup_recap.md`).
    *   **Fix:** Add concise `Alternatives Considered` (Keystore vs `security-crypto`, single-shot HTTP vs SSE, in-memory vs persistent cache, `TextPreference` vs `EditTextPreference`, dedicated `OkHttpClient` vs `NetworkHelper.client.newBuilder()`, `cachedPageUpdates` vs single post-dwell check) and `Risks & Limits` sections.

---

### 🟡 Majors

7.  **M1 — Standardize symbol names across prose, diagram, and file plan**
    *   **Sources:** `egm-comprehension` #1, `egm-style` #2, `egm-structural` #3, `egm-implementation-readiness` #4
    *   **Fix:** Pick `SecretStore` (or `SecureSecretStore`) everywhere, and align `countJapaneseCharacters(text)` vs `JapaneseCharacterCounter.count(text)`.

8.  **M2 — Assign exact unit test paths and resolve `mockwebserver` dependency**
    *   **Sources:** `egm-codebase-details` #3, `egm-implementation-readiness` #7, `egm-structural` #6
    *   **Issue:** `libs.okhttp.mockwebserver` is declared in `app/build.gradle.kts:326` only, not `data/build.gradle.kts`.
    *   **Fix:** Place `GrammarExplainerRepositoryImplTest.kt` in `app/src/test/...` (or add `testImplementation(libs.okhttp.mockwebserver)` to `data/build.gradle.kts`), specify exact module/package paths for all 4 test files, and add the exact Gradle test command.

9.  **M3 — Handle `OcrRepository.cachedPageUpdates` during dwell tracking**
    *   **Sources:** `egm-inventive-catalyst` #2, `egm-zoom-out` #3
    *   **Issue:** `backgroundPreOcrEnabled()` defaults to `false` (`JapaneseLearningPreferences.kt:19`). With only one post-dwell `getCachedPageOcr` check, pages OCR'd on demand while the user is reading them are missed.
    *   **Fix:** After `delay(3_000L)`, if `getCachedPageOcr` returns `null`, await the first matching emission from `ocrRepository.cachedPageUpdates` inside the same cancellable dwell coroutine (or explicitly document v1 as pre-cached-only).

10. **M4 — Fix `ImmersionTrackerController` lifecycle, thread-safety, `reading_time_ms`, and lookup dedup contract**
    *   **Sources:** `egm-design` #6, #7; `egm-implementation-readiness` #5; `egm-comprehension` #5; `egm-zoom-out` #6
    *   **Fixes:**
        *   Cancel pending dwell timer on `ON_STOP` / `onPause` from `ReaderActivity` (not only `onCleared()`).
        *   Synchronize `countedPages` (`ConcurrentHashMap.newKeySet()` or single dispatcher).
        *   Define the exact lookup dedup key and pass it into `onLookupRecorded(eventKey: String)`.
        *   Inject `clockMs`, `todayEpochDay`, and `CoroutineScope`/dispatcher for deterministic tests.
        *   Clarify that `reading_time_ms` is a 3s dwell floor (or flush actual elapsed time on page leave).

11. **M5 — Validate `OPENAI_COMPATIBLE` URL scheme and warn on cleartext API keys**
    *   **Sources:** `egm-design` #4
    *   **Issue:** `network_security_config.xml` allows cleartext HTTP and trusts user CAs globally. Sending a Bearer token over remote `http://` exposes the key.
    *   **Fix:** Validate `http`/`https` schemes only, warn/block sending non-blank API keys to non-loopback/non-LAN `http://` hosts, and note the user-CA posture in `Risks & Limits`.

12. **M6 — Specify `AndroidKeystoreSecretStore` key params, concurrency, invalidation UX, and cite `android:allowBackup="false"`**
    *   **Sources:** `egm-design` #5, `egm-codebase-details` #6, `egm-implementation-readiness` #3, `egm-inventive-catalyst` #4, `egm-comprehension` #6, `egm-style` #3
    *   **Fixes:** Specify alias, `AES/GCM/NoPadding` 256-bit `KeyGenParameterSpec` (no `setUserAuthenticationRequired`), `@Synchronized` / `Mutex` access, delete corrupted entry on `GeneralSecurityException` and surface a re-entry hint, and cite `AndroidManifest.xml:42` (`android:allowBackup="false"`).

13. **M7 — Include `endpointUrl` in cache key, cap prompt length, and separate/clarify `OPENAI_COMPATIBLE` model handling**
    *   **Sources:** `egm-design` #8, #9; `egm-comprehension` #4
    *   **Fixes:** Key LRU cache by `(provider, normalizedEndpointUrl, model, targetText, neighborTexts)`; cap target/neighbor text lengths before sending; clarify how `aiModelName` behaves when switching from `GEMINI` (`gemini-2.5-flash`) to `OPENAI_COMPATIBLE`.

14. **M8 — Address `OcrResultPopup` density scaling & fallback forwarding**
    *   **Sources:** `egm-inventive-catalyst` #3, `egm-zoom-out` #4, `egm-design` #10, `egm-implementation-readiness` #6, `egm-codebase-details` #7
    *   **Fix:** Decide whether `OcrResultPopup` renders a compact fixed-scale toggle or hands off to `OcrResultBottomSheet` when `Explain` is tapped; in either case, forward all 4 new optional parameters to the `placement == null` fallback call at `OcrResultPopup.kt:86`.

15. **M9 — Complete parameter lists, signatures, `pref_jl_*` defaults, and trim unnecessary pass-through interactors**
    *   **Sources:** `egm-comprehension` #3, #7; `egm-style` #6; `egm-structural` #5, #11; `egm-implementation-readiness` #4; `egm-zoom-out` #5
    *   **Fixes:** Thread all 4 optional parameters through `OcrResultOverlay`, `BottomSheet`, and `Popup` in the File Plan; list `GrammarExplainUiState` location; list exact `pref_jl_*` keys/defaults and `AiProvider` entries; drop or justify zero-logic wrappers (`ExplainGrammar`, `RecordImmersionPage`, `RecordImmersionLookup`).

16. **M10 — Fix dangling external references, calibrate phrasing, and update Mermaid diagram**
    *   **Sources:** `egm-style` #4, #5; `egm-structural` #7, #10; `egm-comprehension` #8
    *   **Fixes:** Link or remove `spec §4`; replace hyperbolic claims (*"eliminated"*, *"return quickly"*); add `ST --> JLP` and `OS/RA --> SET` edges to the Mermaid diagram.

---

### 🟢 Nits (Summary)

*   Specify exact number formatting for Stats card (e.g., `1,234` vs `1.2k`, `5d`).
*   Document `LocalDate.now()` timezone trade-off and `state.immersion == null` behavior in `StatsScreenContent.kt` (including old history > 7 days with 0 lookups).
*   State exact hook for `resetGrammarExplanation()` (`ReaderViewModel.closeDialog()`).
*   List exact `strings.xml` keys and split File Plan into 3 buildable checkpoints.
*   Nest `Part A`, `Part B`, and `Settings Screen Additions` under `## Technical Design` for heading symmetry with `phase2_pre_ocr_lookup_recap.md`.
*   Trim repeated filler (*"concise"*, *"focused"*, *"exact"*, *"seamlessly"*, *"tiny"*).

---

## Traceability Matrix

| Reviewer (Stage) | Findings | Mapped Action Items |
| :--- | :--- | :--- |
| `egm-zoom-out` (Stage 5) | 5 Major, 3 Nit | B2, B3, M3, M4, M8, M9 |
| `egm-inventive-catalyst` (Stage 5) | 3 Major, 3 Nit | B2, B5, M3, M6, M8 |
| `egm-comprehension` (Stage 6) | 7 Major, 3 Nit | B5, M1, M4, M6, M7, M9, M10 |
| `egm-design` (Stage 7) | 3 Blocker, 6 Major, 3 Nit | B1, B2, B4, B6, M4, M5, M6, M7, M8 |
| `egm-structural` (Stage 7) | 2 Blocker, 5 Major, 4 Nit | B5, B6, M1, M2, M9, M10 |
| `egm-style` (Stage 7) | 2 Blocker, 4 Major, 3 Nit | B5, M1, M6, M9, M10 |
| `egm-implementation-readiness` (Stage 9) | 1 Blocker, 5 Major, 3 Nit | B3, B4, B5, M1, M2, M4, M6, M8, M9 |
| `egm-codebase-details` (Stage 9) | 3 Blocker, 3 Major, 3 Nit | B3, B4, B5, M2, M6, M8 |
