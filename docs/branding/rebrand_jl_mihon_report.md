# JL-Mihon Rebrand Report

Branch: `feature/rebrand-jl-mihon` (branched from `main` after Phase 5 merge `e0fa0307e`)

## Summary of Changes

| Category | File(s) | Change |
| --- | --- | --- |
| **Icons & Splash** | `scripts/generate_jl_mihon_icons.py` | Pure-Pillow extractor that removes the outer white margin, drop shadow, and badge border from `docs/branding/jl_mihon_logo_source.png` and generates all icon sizes. |
| **Icons & Splash** | `app/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher*.webp` | Replaced adaptive foreground (56% of 108dp canvas inside 66dp safe zone), legacy rounded-square, and round mipmaps. |
| **Icons & Splash** | `app/src/main/res/drawable-nodpi/ic_jl_mihon_foreground.png`, `ic_jl_mihon_monochrome.png` | High-res transparent foreground logo (512×512) and single-color monochrome silhouette (432×432) for Android 13+ themed icons. |
| **Icons & Splash** | `app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml`, `ic_launcher_round.xml` | Added `<monochrome android:drawable="@drawable/ic_jl_mihon_monochrome"/>`. |
| **Icons & Splash** | `app/src/main/res/values/ic_launcher_background.xml`, `app/src/debug/res/drawable/ic_launcher_background.xml` | Set adaptive icon background to sampled deep navy `#243E59`. |
| **Icons & Splash** | `app/src/main/res/values/colors.xml`, `app/src/main/res/drawable/ic_mihon_splash.xml` | Set `windowSplashScreenBackground` (`@color/splash`) to `#243E59` and `windowSplashScreenAnimatedIcon` to `@drawable/ic_jl_mihon_foreground`. |
| **Icons & Splash** | `app/src/main/java/eu/kanade/presentation/more/LogoHeader.kt` | Replaced `ic_mihon` header with `ic_jl_mihon_foreground` inside a rounded `#243E59` badge. |
| **Icons & Splash** | `app/src/main/ic_launcher-playstore.png` | Updated 512×512 Play Store icon. |
| **Strings & Identity** | `i18n/src/commonMain/moko-resources/base/strings.xml` | Updated `app_name` and `anki_additional_tag_summary` from `Yomihon` to `JL-Mihon`. |
| **`applicationId`** | `app/build.gradle.kts` | Changed `applicationId` from `app.yomihon` to `app.jlmihon` (debug builds remain `app.jlmihon.dev`). |
| **Theme Palette** | `app/src/main/java/eu/kanade/presentation/theme/colorscheme/JlMihonColorScheme.kt` | Added Material 3 Light & Dark color schemes derived from the JL-Mihon logo palette. |
| **Theme Palette** | `app/src/main/java/eu/kanade/presentation/theme/TachiyomiTheme.kt` | Set `AppTheme.DEFAULT` to `JlMihonColorScheme` while keeping all upstream themes selectable. |

## Color Palette & Asset Specs

Sampled directly from `docs/branding/jl_mihon_logo_source.png` (2048×2048):

| Role | Hex | RGB | Usage |
| --- | --- | --- | --- |
| **Deep Navy** | `#243E59` | `(36, 62, 89)` | Launcher background, splash background, light primary |
| **Coral Sakura** | `#E84E57` | `(232, 78, 87)` | Light tertiary / accent (pairs with Phase 4 `#FF6B6B` unknown-word underlines) |
| **Warm Cream** | `#F6F2E6` | `(246, 242, 230)` | Light `surfaceContainerLow` & foreground artwork tone |
| **Dark Slate-Blue** | `#9AC2EC` | `(154, 194, 236)` | Dark primary |
| **Light Warm Surface** | `#FAF7F2` | `(250, 247, 242)` | Light background & surface |
| **Dark Navy Surface** | `#101720` | `(16, 23, 32)` | Dark background & surface |

- Extracted foreground artwork bounding box: `909 × 880 px`
- Adaptive foreground occupancy: `56%` of 108dp canvas (centered cleanly within the 66dp safe zone)

## Upstream Merge Safety Notes

Intentionally kept **untouched** to ensure clean future `upstream-yomihon` syncs:
- Internal Kotlin/Java package paths (`eu.kanade.*`, `mihon.*`, `tachiyomi.*`)
- Database filenames (`tachiyomi.db`, `ocr_cache.db`)
- Upstream documentation/privacy/updater URLs (`yomihon.github.io`, `github.com/yomihon/yomihon`)
- Default Anki note type name (`Yomihon Card`) for compatibility with existing decks
- `MODEL_ATTRIBUTION.md` upstream credits

## Visual Verification Gallery

| Launcher Icon (App Drawer) | Splash Screen |
| :---: | :---: |
| ![Launcher Icon](../qa/screenshots/rebrand/01_launcher_icon.png) | ![Splash Screen](../qa/screenshots/rebrand/02_splash_screen.png) |

| Onboarding Theme Preview (Light Mode) | Onboarding Theme Preview (Dark Mode) |
| :---: | :---: |
| ![Light Mode](../qa/screenshots/rebrand/03_light_mode.png) | ![Dark Mode](../qa/screenshots/rebrand/04_dark_mode.png) |

## Build Output

- **`applicationId`:** `app.jlmihon` (debug: `app.jlmihon.dev`)
- **Gradle task:** `.\gradlew.bat :app:assembleDebug` — **BUILD SUCCESSFUL**
- **Built APKs (`app/build/outputs/apk/debug/`):**
  - `app-arm64-v8a-debug.apk` — 90.49 MB
  - `app-armeabi-v7a-debug.apk` — 84.13 MB
  - `app-universal-debug.apk` — 151.20 MB
  - `app-x86-debug.apk` — 83.24 MB
  - `app-x86_64-debug.apk` — 95.52 MB
- **Emulator verification:** Installed cleanly on `workout_phone` (API 35, `x86_64`), zero `FATAL`/`AndroidRuntime` errors in `logcat`, visually verified launcher icon, splash logo, and Light/Dark onboarding theme cards.
