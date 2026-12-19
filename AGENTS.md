# AGENTS.md

Repository guidelines and emulator testing workflow for **JL-Mihon** (`app.yomihon.dev`).

## Android Build Environment

- **Android SDK (`ANDROID_HOME`):** `%LOCALAPPDATA%\Android\Sdk`
- **JDK 17 (`JAVA_HOME`):** `C:\Program Files\Eclipse Adoptium\jdk-17*` (resolve the installed folder before running Gradle if not already set)
- **Debug APK (emulator ABI):** `app\build\outputs\apk\debug\app-x86_64-debug.apk`
- **Shell:** Windows PowerShell 5.1 (use `;` instead of `&&`)

Example build + test command:

```powershell
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat :app:assembleDebug
```

## Emulator Testing Norm (`workout_phone`)

When asked to test the app on the emulator after an update, use the existing AVD **`workout_phone`** (Pixel 7, Android 15 / API 35, `x86_64`).

Prefer **Android CLI** (`%LOCALAPPDATA%\AndroidCLI\android.exe`, or `android` once PATH refreshes in a new terminal) for emulator lifecycle, delta APK installs, layout trees, and screenshots; keep **`adb`** for `sqlite3` DB inspection, file pushes, `logcat`, and `input tap`/`monkey`.

### 1. Check & Launch Emulator
- Always check if the emulator is currently running (`android emulator list` / `adb devices`) before running anything on it; reuse it if it is already on, or start it if needed.
- Launch via Android CLI (blocks until fully booted):

```powershell
android emulator start workout_phone
```

- Fallback via `emulator.exe` with **Quick Boot** (do **not** pass `-no-snapshot-load`):

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\emulator\emulator.exe" -avd workout_phone -no-boot-anim
```

### 2. PowerShell, Android CLI & `adb` Gotchas
- Run `& $adb start-server | Out-Null; & $adb wait-for-device` at the start of `adb` shell commands because the `adb` daemon may reset between tool invocations.
- **UI inspection & screenshots:** Prefer `android layout` (structured JSON tree) and `android screen capture -o "<scratch>\screen.png"` (avoids PowerShell PNG corruption).
- If falling back to `adb`, **do not** pipe `adb exec-out screencap -p > file.png` in PowerShell 5.1 (PowerShell re-encodes stdout and corrupts the PNG). Always capture to device and pull:

```powershell
& $adb shell screencap -p /sdcard/s.png
& $adb pull /sdcard/s.png "<scratch>\screen.png"
```

### 3. Install & Launch
```powershell
android install --apks "app\build\outputs\apk\debug\app-x86_64-debug.apk"
& $adb logcat -c
& $adb shell monkey -p app.yomihon.dev -c android.intent.category.LAUNCHER 1
```
*(Or fallback to `& $adb install -r ...` if needed.)*

### 4. End-to-End Verification Checklist
When asked to test an update on the emulator:
1. Complete onboarding if it is a fresh install (use `/sdcard/Yomihon` as the storage folder).
2. Navigate through the UI using `android layout` (or `adb shell uiautomator dump /sdcard/ui.xml` + `adb pull` fallback) and capture screenshots via `android screen capture` for visual verification.
3. Verify all **Settings → Japanese Learning** toggles (defaults, persistence across leaving/re-entering the screen, and navigation to sub-screens such as **AnkiDroid**).
4. Exercise the new/updated feature workflows directly in the app (for reader/OCR/chapter features, push a local test manga with Japanese text into `/sdcard/Yomihon/local/` and refresh Local source).
5. Check `logcat` for `FATAL EXCEPTION`, `AndroidRuntime.*app\.yomihon\.dev`, and feature-specific tags (e.g., `ReaderPreOcrController`, `OcrRepositoryImpl`, `SessionLookupController`, `R2LPagerViewer`).
6. Inspect app databases/files under `run-as app.yomihon.dev` (e.g., `databases/tachiyomi.db`, `databases/ocr_cache.db`) when verifying persistence.
7. Clearly report what was **verified live on the emulator** vs. anything that **could not be exercised live** (e.g., features requiring an imported dictionary, installed AnkiDroid APK, API key, or live network access).
8. **Kill the emulator when done:** Always shut down `workout_phone` after finishing emulator usage each time so it does not stay running in the background (`& $adb emu kill`, and stop any background emulator daemon task).

## Backlog & Polish Tracking (`TODO.md`)

- Track discovered bugs, UI/UX polish items, unverified live emulator flows, and intentionally deferred features in [`TODO.md`](TODO.md).
- When a session discovers a new bug, polish item, or out-of-scope follow-up (or resolves an existing one), update `TODO.md` directly instead of silently dropping it.
