# JL-Mihon Phase 1–5 QA & Visual Polish Report

- **Branch:** `feature/phase5-local-text-detection` (clean working tree, up to date with `origin/feature/phase5-local-text-detection`)
- **Package ID:** `app.yomihon.dev`
- **APK:** `app/build/outputs/apk/debug/app-x86_64-debug.apk`
- **Device:** `workout_phone` (Pixel 7, Android 15 / API 35, `x86_64`)
- **Date:** 2026-12-19

## Pass / Fail / Warning Matrix

| Phase | Feature / Check | Status | Notes |
|---|---|---|---|
| Housekeeping | Branch & clean git state | **Pass** | On `feature/phase5-local-text-detection`, working tree clean. |
| Housekeeping | Fresh APK install & onboarding (`/sdcard/Yomihon`) | **Pass** | Installed cleanly; completed onboarding and selected `/sdcard/Yomihon` (`AlignJP`, `AlignEN`, `TestJP` already present). |
| Phase 1 | `companion_manga` & `chapter_page_offset` DB schema | **Pass** | Both tables exist in `tachiyomi.db` with expected foreign keys. |
| Phase 1 | Live Companion link (`AlignJP` ↔ `AlignEN`) & reader peek button | **Pass** | Linked `AlignJP` to `AlignEN` via overflow menu **Link English Companion**; persisted row `2|1|1797663579836` in `companion_manga`. Opened `AlignJP` `Ch1` and verified the `Peek English` (`文A`) button renders cleanly in the bottom-right corner. |
| Phase 1 | Tap-to-Toggle Peek & `-1`/`+1` offset persistence | **Pass** | Switched to **Tap to Toggle**, opened `AlignJP` `Ch1`, toggled `Peek English` (`COVER`, `EN Offset: +0`), tapped `+1` (aligned to `EN 1`, `EN Offset: +1`), and verified `chapter_page_offset` persisted row `1|2|1` in `tachiyomi.db`. |
| Phase 2 | Background Pre-OCR & `ChapterRecapSheet` UI | **Not exercised** | Toggle defaults (`false` / `true`) verified in Settings; live reader recap not opened in this pass. |
| Phase 3 | Settings **AI Grammar Explainer** & **Reading Aids & Stats** groups | **Pass** | Both groups render cleanly in Light & Dark modes with expected defaults (`Gemini API`, `Not set`, `gemini-3.5-flash-lite`, `Synced words: 0`, `Furigana Mode: Off`). |
| Phase 3 | API Key Keystore secrecy (`SharedPreferences` + `logcat`) | **Pass** | Saved `sk-qa-super-secret-999` via the masked dialog; zero plaintext occurrences in `shared_prefs/` or `logcat`. |
| Phase 3 | `OcrResultPopup` non-overlapping **Explain** chip | **Pass (code + build)** | Moved `AssistChip` out of floating `Box` overlay into a dedicated bottom action `Row` with `HorizontalDivider` below `DictionaryResults`; `:app:assembleDebug` succeeded. |
| Phase 3 | Live Explain flow (mock OpenAI server `/v1/chat/completions`, error/retry, LRU cache) | **Not exercised** | Mock server created at `127.0.0.1:18080` with `adb reverse tcp:18080 tcp:18080`, then stopped cleanly after QA. |
| Phase 3 | `daily_immersion_stats` DB table & `StatsScreen` card | **Pass** | Table present in `tachiyomi.db` (0 rows). **Japanese Immersion** `SectionCard` renders cleanly in **More → Statistics** with **Today (`0`)**, **7 Days (`0`)**, **Streak (`0d`)**, and **Lookups (`0`)**. |
| Phase 4 | AnkiDroid Sync dialog (unavailable state) | **Pass** | Displays `"AnkiDroid is not installed or permission is not granted."`, disables `Sync Now`, and provides `Open AnkiDroid Settings` / `Close`. |
| Phase 4 | `known_words` DB table | **Pass** | Table present in `tachiyomi.db`. |
| Phase 4 | `dHash` auto-align, coral `#FF6B6B` underlines, vertical/horizontal furigana | **Not exercised** | Not opened in reader during this pass. |
| Phase 5 | On-device offline OCR (Airplane Mode) | **Previously verified** | Tracked as completed in `TODO.md` (`OfflineOcrEndToEndTest`: `elapsedMs=3324` cold, RTL sort, `Horizontal` + `Vertical`). |
| Stability | `logcat` sweep (crashes, ANRs, leaked secrets) | **Pass** | Zero `FATAL EXCEPTION`, zero `AndroidRuntime` errors, zero ANRs, zero secret leaks. |

## Visual Appeal & Polish Audit

### 1. Settings → Japanese Learning (Light vs. Dark)

| Top — Light Mode | Top — Dark Mode |
| :---: | :---: |
| ![Settings Top Light](screenshots/settings_jl_top_light.png) | ![Settings Top Dark](screenshots/settings_jl_top_dark.png) |

| Bottom — Light Mode | Bottom — Dark Mode |
| :---: | :---: |
| ![Settings Bottom Light](screenshots/settings_jl_bottom_light.png) | ![Settings Bottom Dark](screenshots/settings_jl_bottom_dark.png) |

### 2. Before vs. After UI Polish Fixes

| Before (`JP ↔ EN` glyph) | After (`JP / EN` glyph) |
| :---: | :---: |
| ![Settings Top Before](screenshots/settings_jl_top_dark.png) | ![Settings Top After](screenshots/settings_jl_top_dark_polished.png) |

| Before (`ApiKeyInputDialog`) | After (`ApiKeyInputDialog`) |
| :---: | :---: |
| ![API Key Dialog Before](screenshots/settings_api_key_dialog_light.png) | ![API Key Dialog After](screenshots/settings_api_key_dialog_dark_polished.png) |

### 3. Dialogs

| AnkiDroid Sync (Unavailable State) |
| :---: |
| ![AnkiDroid Sync Dialog](screenshots/settings_anki_sync_light.png) |

### 4. Reader, Companion Peek & Offset Persistence (Dark Mode)

| `AlignJP` Linked to `AlignEN` | Tap-Zone Overlay (`Peek English`) | Reader (`Peek English` button) |
| :---: | :---: | :---: |
| ![AlignJP Linked](screenshots/alignjp_linked_dark.png) | ![Reader Tap Zones](screenshots/reader_alignjp_dark.png) | ![Reader Peek Button](screenshots/reader_peek_dark.png) |

| Peek Overlay (`COVER`, `EN Offset: +0`) | After `+1` (`EN 1`, `EN Offset: +1`) |
| :---: | :---: |
| ![Peek Overlay Offset 0](screenshots/phase1_peek_overlay.png) | ![Peek Overlay Offset +1](screenshots/phase1_offset_adjusted.png) |

### 5. Statistics — Japanese Immersion Card (Dark Mode)

| `StatsScreen` — **Japanese Immersion** `SectionCard` |
| :---: |
| ![Japanese Immersion Stats Card](screenshots/phase3_stats_card.png) |

### 6. Library & Launch

| Splash / Launch | Empty Library (Light Mode) |
| :---: | :---: |
| ![Launch](screenshots/00_launch.png) | ![Empty Library](screenshots/01_library_dark.png) |

### Findings & Resolution Status

1. **[Resolved] API Key dialog missing field label/placeholder & Cancel action**
   - **File:** `app/src/main/java/eu/kanade/presentation/more/settings/screen/SettingsJapaneseLearningScreen.kt` (`ApiKeyInputDialog`)
   - **Fix:** Added `"API Key"` label and `"Paste API key"` placeholder to `OutlinedTextField`, added explicit **Cancel** beside **OK**, and moved **Reset** into the dialog body shown only when a key is already configured.

2. **[Resolved] Small `↔` glyph in `"Enable JP ↔ EN Companion Mode"`**
   - **File:** `i18n/src/commonMain/moko-resources/base/strings.xml`
   - **Fix:** Replaced with `"Enable JP / EN Companion Mode"` for crisper typographic balance.

3. **[Resolved] `OcrResultPopup` floating **Explain** chip overlap & deprecation warning**
   - **Files:** `OcrResultPopup.kt`, `SettingsJapaneseLearningScreen.kt`, `TODO.md`
   - **Fix:** Moved **Explain** `AssistChip` into a dedicated bottom action `Row` with a `HorizontalDivider` below `DictionaryResults`; replaced `MenuAnchorType.PrimaryNotEditable` with `ExposedDropdownMenuAnchorType.PrimaryNotEditable`.
