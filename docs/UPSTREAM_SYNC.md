# Upstream Sync Workflow

## Remote Setup

Both upstream remotes are configured as **read-only** (`no_push` prevents accidental pushes):

```powershell
origin            git@github.com:DownMD/JL-Mihon.git (fetch / push)
upstream-yomihon  https://github.com/yomihon/yomihon.git (fetch) | no_push (push)
upstream-mihon    https://github.com/mihonapp/mihon.git (fetch) | no_push (push)
```

To verify remotes at any time:

```powershell
git remote -v
```

## Merging a New `upstream-yomihon` Release Tag

Always merge upstream changes on a dedicated `sync/*` branch — never directly into `main`:

```powershell
git checkout main
git pull origin main
git fetch upstream-yomihon --tags
git checkout -b sync/yomihon-vX.Y.Z
git merge <tag-or-upstream-yomihon/main>
```

After resolving conflicts:
1. Run `.\gradlew.bat :app:assembleDebug` and verify the build succeeds.
2. Smoke-test on `workout_phone` (launcher icon, splash, Japanese Learning settings, and OCR).
3. Merge `sync/yomihon-vX.Y.Z` into `main` and push to `origin`.

## Cherry-Picking Fixes from `upstream-mihon`

For targeted bug fixes from Mihon upstream:

```powershell
git fetch upstream-mihon --tags
git checkout -b sync/mihon-cherry-pick-<short-desc> main
git cherry-pick <commit-sha>
```

Test and build before merging into `main`.

## Files to Watch During Conflict Resolution

Keep JL-Mihon's versions of the following files when resolving upstream conflicts:

- **Rebrand & Identity:**
  - `app/build.gradle.kts` (`applicationId = "app.jlmihon"`)
  - `i18n/src/commonMain/moko-resources/base/strings.xml` (`app_name`, `anki_additional_tag_summary`)
  - `app/src/main/res/mipmap-*/ic_launcher*.webp`, `mipmap-anydpi-v26/ic_launcher*.xml`
  - `app/src/main/res/drawable-nodpi/ic_jl_mihon_*.png`, `app/src/main/res/drawable/ic_mihon_splash.xml`
  - `app/src/main/res/values/ic_launcher_background.xml`, `app/src/debug/res/drawable/ic_launcher_background.xml`
  - `app/src/main/res/values/colors.xml` (`@color/splash` = `#243E59`)
  - `app/src/main/java/eu/kanade/presentation/more/LogoHeader.kt`
  - `app/src/main/java/eu/kanade/presentation/theme/colorscheme/JlMihonColorScheme.kt`
  - `app/src/main/java/eu/kanade/presentation/theme/TachiyomiTheme.kt` (`AppTheme.DEFAULT to JlMihonColorScheme`)
- **Phase 1–5 Features:**
  - Companion Peek / offset controls, Pre-OCR & recap, AI explainer & immersion stats
  - dHash auto-alignment, known-word Anki sync/highlights, generated furigana
  - LiteRT local text detector & fallback wiring (`ocr_det` / `ocr_fast` remain git-ignored; never commit `.tflite` files)
