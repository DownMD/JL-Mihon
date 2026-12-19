# Phase 5: On-Device Local Text Detection (`DetOcrEngine`)

*   **Author:** DownMD
*   **Status:** Draft
*   **Date:** 2026-12-19

--------------------------------------------------------------------------------

## Overview

In `JL-Mihon`, local OCR recognition engines (`LegacyOcrEngine` and `FastOcrEngine`) can read text from an already-cropped image bubble, but full-page scanning fails because `OcrRepositoryImpl.detectionEngine()` always returns `UnavailableDetOcrEngine`. Whenever a user runs full-page OCR or Phase 2 background pre-OCR with a local model selected, `scanLocally()` throws `OcrException.DetectionUnavailable` and `scanLocalOrFallback()` silently reroutes the page to Google Lens (`GlensOcrEngine`) when `pref_use_fallback_models` is enabled, or fails outright when offline or when fallbacks are disabled.

Phase 5 replaces `UnavailableDetOcrEngine` with an on-device LiteRT text/bubble detection engine (`LocalDetOcrEngine` or equivalent) implementing `DetOcrEngine.detectTextRegions(image: Bitmap): List<OcrBoundingBox>`, enabling full-page OCR and Phase 2 background pre-OCR to run offline without sending manga pages to Google Lens or an external OwOCR server.

## The Problem

Three concrete gaps block offline full-page OCR today:

1.  **Missing detector implementation:** `data/src/main/java/mihon/data/ocr/OcrRepositoryImpl.kt` instantiates `UnavailableDetOcrEngine()` regardless of whether `Environment.create()` succeeds. Even when `OcrModel.LEGACY` or `OcrModel.FAST` is selected, full-page scans cannot run locally.
2.  **No model asset in the repository:** While `data/build.gradle.kts` already depends on `com.google.ai.edge.litert:litert:2.2.0` and `app/build.gradle.kts` configures `androidResources.noCompress` for `tflite` and `bin`, there are currently zero `.tflite` files checked into `data/src/main/assets/` (only `data/src/main/assets/panel_detector/.gitkeep` exists). Upstream Yomihon's `ocr/encoder.tflite`, `ocr/decoder.tflite`, `ocr_fast/encoder.tflite`, `ocr_fast/decoder.tflite`, and `panel_detector/model.tflite` are not present in this checkout.
3.  **Loss of orientation and reading-order fidelity on local scans:** `scanLocally()` currently constructs every `OcrRegion` with hardcoded `OcrTextOrientation.Horizontal` (line 484 of `OcrRepositoryImpl.kt`), and `DetOcrEngine.detectTextRegions(bitmap)` returns `List<OcrBoundingBox>` without per-box orientation or confidence metadata. For Japanese manga (predominantly vertical dialogue columns read right-to-left, mixed with horizontal captions), hardcoding `Horizontal` breaks vertical ruby placement in `ReaderOcrOverlayRenderer` and can scramble tap order.

### Early Critique & Risks

*   **Detector vs. recognizer bottleneck:** Even if Phase 5 adds a local detector, full offline page scanning also depends on the local recognizer assets (`ocr/` or `ocr_fast/`) being present in the build. Without them, `LocalDetOcrEngine` would detect boxes only for `recognizeWithEngine(type, cropBitmap)` to fail with `OcrException.InitializationError`. Per **Open Question #3** and **Technical Plan §6**, `OcrRepositoryImpl` checks recognizer readiness before running full detection, latches failures per session, and falls back to `GlensOcrEngine` (recording `OcrModel.GLENS` in `ocr_cache.db`) only when `pref_use_fallback_models` is `true`.
*   **Bubble-level vs. line-level granularity:** A single-class speech-bubble detector (like YOLO-based comic bubble detection) outputs coarse bubble boxes that work well for cropping input into `LegacyOcrEngine`/`FastOcrEngine` (which expect single-bubble crops), whereas DBNet/comic-text-detector segmentation outputs text-line or text-block boxes. Choosing the wrong granularity either breaks `LegacyOcrEngine`/`FastOcrEngine` accuracy (by feeding multi-line blobs or tiny fragments) or prevents the deferred `TODO.md` follow-up (passive raw-image overlays over un-tapped manga bubbles).
*   **APK size vs. offline readiness:** Bundling an FP16 or INT8 detector inside `data/src/main/assets/` increases APK size (across `armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64`, and universal APKs configured in `app/build.gradle.kts`). On-demand downloading reduces APK size but breaks out-of-the-box offline use and adds storage, checksum, and retry complexity.
*   **Existing helper coupling:** `data/src/main/java/mihon/data/panel/PanelDetectionRepositoryImpl.kt` contains a private `YoloPanelDetectionEngine` that already implements LiteRT `CompiledModel` loading, letterbox preprocessing, inverse box mapping, IoU overlap pruning, and `ReadingOrderSorter.sort(rects, direction)` calls. Copying it verbatim duplicates LiteRT boilerplate; modifying `PanelDetectionRepositoryImpl` carelessly risks breaking panel detection.

## Goals

*   **Offline full-page text/bubble detection:** Implement `DetOcrEngine.detectTextRegions(bitmap)` using the existing `com.google.ai.edge.litert:litert:2.2.0` dependency and shared `Environment` in `OcrRepositoryImpl`.
*   **Zero unintended network fallback:** When the local detector model is available and initializes cleanly, `scanPage()` for `OcrModel.LEGACY` and `OcrModel.FAST` performs region detection locally without calling `GlensOcrEngine` or `OwOcrEngine`.
*   **Controlled graceful fallback:** Fall back to `GlensOcrEngine` (and record `OcrModel.GLENS` in `ocr_cache.db`) only when `pref_use_fallback_models` is `true` and local detection or recognition throws `OcrException.DetectionUnavailable` or `OcrException.InitializationError`—never silently overriding user privacy/offline settings when fallback is disabled.
*   **Manga reading-order sorting:** Return finite, non-degenerate normalized `[0f, 1f]` `OcrBoundingBox` regions ordered for right-to-left manga reading flow (reusing `tachiyomi.core.common.util.system.ReadingOrderSorter.sort(rects, ReadingDirection.RTL)` and mapping the returned `List<Int>` indices back to the original float boxes).
*   **Orientation handling:** Keep `DetOcrEngine.detectTextRegions(image: Bitmap): List<OcrBoundingBox>` unchanged and infer `OcrTextOrientation` (`Vertical` vs. `Horizontal`) heuristically from pixel-space box aspect ratio inside `OcrRepositoryImpl.scanLocally()` (see **§5** for known multi-column vertical bubble limitation).
*   **Bounded resource usage on `workout_phone` (Pixel 7, API 35, `x86_64`):** Define measurable targets for cold init time, per-page detection latency (preprocess + inference + NMS/postprocess), and peak native/heap RAM delta, and verify them on the emulator against real Japanese manga pages.
*   **Reuse over duplication:** Reuse existing LiteRT setup conventions (`Environment`, `CompiledModel`, `TensorBuffer`, `CPU` thread count cap `coerceIn(2, 4)`), `OcrEngineLocks.withDetectionLock`, and `ReadingOrderSorter`.

## Non-Goals

*   **Replacing `LegacyOcrEngine` or `FastOcrEngine` text recognition models:** Phase 5 replaces `UnavailableDetOcrEngine` only; recognizer architecture, vocabularies, and decoding loops remain unchanged.
*   **Implementing passive raw-image overlays (`TODO.md`):** Rendering unknown-word underlines or generated furigana directly over un-tapped manga bubbles is a separate follow-up that consumes Phase 5 output.
*   **Training or fine-tuning a new detection model from scratch:** Phase 5 uses an existing open-license pre-trained manga text/bubble detection model converted/quantized to `.tflite` (LiteRT).
*   **Rewriting `PanelDetectionRepositoryImpl`:** We may extract small pure helpers if warranted, but changing panel-zoom UX, caching, or panel model behavior is out of scope.
*   **Changing `OcrCacheDatabase` schema:** Existing `ocr_regions` rows already store `regionOrder`, normalized bounds (`leftNorm`, `topNorm`, `rightNorm`, `bottomNorm`), `text`, and `orientation`.
*   **GPU/NNAPI delegate tuning as a launch blocker:** CPU execution via `Accelerator.CPU` is the baseline (matching `FastOcrEngine` and `YoloPanelDetectionEngine`); GPU fallback can be evaluated separately only if CPU misses latency targets on `workout_phone`.

## Open Questions

*All Phase 5 architecture questions resolved for this draft:*

1.  **Model architecture & granularity:** Quantized YOLOv8/YOLOv11 manga text/bubble detector outputting bubble/block boxes. Exact model artifact selection, SHA-256 checksum, class IDs, and license verification are gated in **Checkpoint C** prior to bundling `model.tflite` (do not guess or commit unverified weights).
2.  **Model delivery & licensing:** Bundled at `data/src/main/assets/ocr_det/model.tflite` with license attribution; gracefully degrades to `UnavailableDetOcrEngine` if missing in a dev checkout.
3.  **Fallback policy:** Check recognizer readiness before running full detection. `scanLocalOrFallback()` falls back to `GlensOcrEngine` (persisting `modelKey = OcrModel.GLENS`) on both `OcrException.DetectionUnavailable` and `OcrException.InitializationError` only when `pref_use_fallback_models` is `true`; propagates errors with zero network calls when `false`.
4.  **Orientation determination:** Keep `DetOcrEngine.detectTextRegions(image: Bitmap): List<OcrBoundingBox>` unchanged; infer `OcrTextOrientation` from pixel-space box aspect ratio inside `OcrRepositoryImpl.scanLocally()`.
5.  **Hardware budget:** `<= 1,500 ms` per page on `workout_phone` (`x86_64` CPU), `<= 400 ms` target estimate on mid-range ARM64 (pending device benchmark), `<= 1,000 ms` cold init, `<= 60 MB` detector-only peak RAM delta, and `<= 15 MB` quantized `.tflite` model size.

## Critical User Journeys (CUJs)

### CUJ 1: Offline Full-Page Scan (Local Model Present)

*   **Given:** The device has no network connection (or Airplane Mode is on), `pref_ocr_model` is set to `OcrModel.FAST` or `OcrModel.LEGACY`, `pref_use_fallback_models` is `false`, and the local detector `.tflite` model is present.
*   **When:** The user triggers a full-page OCR scan or Phase 2 background pre-OCR scans the next 2 pages.
*   **Then:** `LocalDetOcrEngine.detectTextRegions(bitmap)` runs on-device via LiteRT, returns non-empty normalized `[0f, 1f]` bounding boxes ordered in manga reading order (RTL top-to-bottom), `OcrRepositoryImpl.scanLocally()` crops each region, recognizes text locally, caches the `OcrPageResult` in `ocr_cache.db`, and makes zero network requests to `GlensOcrEngine` or `OwOcrEngine`.

### CUJ 2: Missing Model or LiteRT Initialization Failure with Fallback Enabled

*   **Given:** `pref_ocr_model` is `OcrModel.LEGACY` or `OcrModel.FAST`, `pref_use_fallback_models` is `true`, and either the `.tflite` asset is missing/corrupt or LiteRT fails to initialize.
*   **When:** The user scans a page.
*   **Then:** `OcrRepositoryImpl` catches the detection failure (`OcrException.DetectionUnavailable` or initialization failure), logs a structured warning explaining why local detection could not run, and falls back to `GlensOcrEngine` without crashing or blocking the reader.

### CUJ 3: Missing Model or Initialization Failure with Fallback Disabled

*   **Given:** `pref_ocr_model` is `OcrModel.LEGACY` or `OcrModel.FAST`, `pref_use_fallback_models` is `false`, and local detection cannot initialize.
*   **When:** The user scans a page.
*   **Then:** No network request is issued; `OcrRepositoryImpl` propagates `OcrException.DetectionUnavailable` (or `OcrException.InitializationError`) cleanly to the caller.

### CUJ 4: Memory & Lifecycle Cleanup After Leaving Reader

*   **Given:** The user opened a chapter, ran local detection across multiple pages (initializing `CompiledModel` and scratch `TensorBuffer`/bitmap buffers), and then exits the reader.
*   **When:** `OcrRepositoryImpl.cleanup()` is called and active scan sessions/operations drop to zero.
*   **Then:** `closeEngines()` acquires `engineLocks.withAllLocks`, calls `detEngine?.close()`, releases native LiteRT model handles, `TensorBuffer`s, and scratch `Bitmap`, and resets `detEngine = null` without leaking memory or crashing concurrent tasks.

--------------------------------------------------------------------------------

## Technical Plan (Architecture)

Phase 5 introduces a self-contained LiteRT YOLO text/bubble detector (`LocalDetOcrEngine`) and a pure-Kotlin tensor decoder/NMS/reading-order helper (`YoloDetPostprocessor`) under `data/src/main/java/mihon/data/ocr/`, wired into `OcrRepositoryImpl.detectionEngine()` and `OcrRepositoryImpl.scanLocalOrFallback()`.

### Architecture & Data Flow

```text
OcrRepositoryImpl.scanPage(chapterId, pageIndex, image, priority)
  │
  ├── OcrModel.GLENS  ──► scanWithGlens()
  ├── OcrModel.OWOCR  ──► scanOwOcrOrFallback()
  └── OcrModel.LEGACY / OcrModel.FAST
        │
        ▼
  runLocalWithFallback(useFallback, scanLocal, scanFallback)
    │
    ├── try scanLocally()
    │     ├── 0. Check session failure latch & recognizer asset/init readiness
    │     │        └── if latched or missing ──► throw InitializationError (no wasted detection)
    │     ├── engineLocks.withDetectionLock
    │     │     └── detectionEngine()
    │     │           ├── if !localOcrAvailable() [environmentResult.isSuccess == false]
    │     │           │      or !isModelAssetPresent(context)
    │     │           │     └── UnavailableDetOcrEngine()  ──► throws DetectionUnavailable
    │     │           └── else
    │     │                 └── LocalDetOcrEngine(context, requireEnvironment(), config)
    │     │                       ├── 1. ensureInitialized() [latches failed=true, throws InitializationError]
    │     │                       ├── 2. Letterbox Bitmap -> 640x640 NHWC RGB float [0, 1]
    │     │                       ├── 3. LiteRT CompiledModel.run(CPU, 2..4 threads)
    │     │                       ├── 4. YoloDetPostprocessor.decodeAndFilter()
    │     │                       │        ├── parse [1, N, 6] or [1, 4+C, M] outputs
    │     │                       │        ├── unpad via LetterboxMapping -> norm [0, 1]
    │     │                       │        ├── confidence + class + min-area filtering
    │     │                       │        ├── greedy NMS (IoU 0.45) + containment drop
    │     │                       │        └── clamp + padding expansion
    │     │                       └── 5. ReadingOrderSorter.sort(rects, RTL) -> indices.map { boxes[it] }
    │     │
    │     ├── stream per detected OcrBoundingBox (one crop at a time, no 100-crop buffer):
    │     │     ├── cropBitmap(bitmap, box) -> recycle immediately after recognition
    │     │     ├── recognizeWithEngine(LEGACY/FAST, crop)  (may throw InitializationError)
    │     │     └── inferOrientation(box, image.width, image.height) -> Vertical | Horizontal
    │     └── filter blank text, re-index order 0..n-1 ──► OcrPageResult ──► OcrCacheStore.upsert()
    │
    └── catch (DetectionUnavailable | InitializationError)
          ├── if useFallbackModelsPref.get() == true
          │     └── log WARN (naming failing stage + cause) ──► scanWithGlens(modelKey = OcrModel.GLENS)
          └── if useFallbackModelsPref.get() == false
                └── rethrow (zero network calls)
```

### 1. Model Source, Licensing, Size & Asset Bundling

*   **Model path:** `data/src/main/assets/ocr_det/model.tflite` (mirrors `panel_detector/model.tflite`, `ocr/encoder.tflite`, and `ocr_fast/encoder.tflite`).
*   **Size budget:** `<= 15 MB` quantized `.tflite` (typical YOLOv8n/YOLOv11n INT8 is 3–6 MB; FP16 is 6–12 MB at `640x640` input).
*   **Compression:** `app/build.gradle.kts` already sets `androidResources.noCompress.addAll(listOf("tflite", "bin"))`, so `CompiledModel.create(context.assets, ...)` can memory-map the file directly from the APK without extracting a copy to app storage.
*   **Placement instructions (dev & release builds):** Place the exported LiteRT model at `data/src/main/assets/ocr_det/model.tflite`. Add a `.gitkeep` placeholder in `data/src/main/assets/ocr_det/` so the directory exists in source control even when binary weights are excluded or supplied during release packaging.
*   **License risk & attribution:** Training frameworks such as Ultralytics YOLO use AGPL-3.0, which imposes copyleft obligations if weights are treated as derivative works without a commercial license or compatible release license. Before bundling a specific `.tflite` binary in a public release:
    1. Prefer MIT/Apache-2.0-licensed pre-trained manga text/bubble weights (or verify the upstream model card's exact redistribution license).
    2. Record the model name, source URL, version/SHA-256 checksum, and license text in `NOTICE` / AboutLibraries metadata alongside the asset.
*   **Missing-asset safety:** `LocalDetOcrEngine.isModelAssetPresent(context)` probes `context.assets.openFd(MODEL_PATH)` (closing the descriptor immediately). Only on `FileNotFoundException` does it fall back to checking `context.assets.list("ocr_det")` (compressed `.tflite` assets or other `IOException`s log a `WARN` rather than being masked). If the asset is absent in a local dev checkout, `detectionEngine()` returns `UnavailableDetOcrEngine()` with an `INFO` log instead of throwing an unhandled exception.

### 2. LiteRT Engine & Input Preprocessing (`LocalDetOcrEngine`)

`LocalDetOcrEngine` implements `internal interface DetOcrEngine` and reuses the `Environment` already created lazily inside `OcrRepositoryImpl` (`environmentResult`). It mirrors the initialization pattern of `FastOcrEngine` and `YoloPanelDetectionEngine`:

*   **Threading:** `Accelerator.CPU` with `CompiledModel.CpuOptions(cpuThreads, null, null)` where `cpuThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)`.
*   **Lazy initialization & I/O validation under lock:** `ensureInitialized()` runs before inference (guarded by `inferenceMutex.withLock` when called directly; callers in `OcrRepositoryImpl` also hold `engineLocks.withDetectionLock`). After `CompiledModel.create(...)` creates `inputBuffers` and `outputBuffers`, it checks:
    *   Input buffer count is `1`; output buffer count is `>= 1`.
    *   Verified `com.google.ai.edge.litert:litert:2.2.0` introspection API: `CompiledModel` exposes **name-based** `getInputTensorType(inputName: String, signatureName: String): TensorType` and `getOutputTensorType(outputName: String, signatureName: String): TensorType` (there is no index-based getter or `getSignatures()` on `CompiledModel`). `TensorType` exposes `elementType: TensorType.ElementType` (`INT`, `FLOAT`, `INT8`, `BOOLEAN`, `INT64`) and `layout: TensorType.Layout?` where `layout.dimensions` is **`List<Int>`** (convert with `.toIntArray()`).
    *   When `config.inputTensorName` / `config.outputTensorName` / `config.signatureName` are supplied, validate:
        *   `inputType.elementType == TensorType.ElementType.FLOAT` and `inputType.layout?.dimensions?.toIntArray()` equals `[1, 640, 640, 3]`.
        *   `outputType.elementType == TensorType.ElementType.FLOAT` and `outputType.layout?.dimensions?.toIntArray()` passes `YoloDetPostprocessor.resolveLayout(outputShape)`.
    *   When tensor/signature names are not configured, fall back to buffer-count validation (`inputBuffers.size == 1 && outputBuffers.isNotEmpty()`) and `config.outputShape` (validated via `YoloDetPostprocessor.resolveLayout`).
    *   Allocate `scratchBitmap`, `scratchCanvas`, `scratchPaint`, `pixelBuffer`, and `inputFloatBuffer` **inside `ensureInitialized()` only after `CompiledModel.create(...)` and validation succeed**.
    *   Measure and log `coldInitMs` on completion.
    *   If initialization or validation fails, `closeInternal()` cleans up partial native allocations, latches `failed = true` with `lastFailureCause`, and throws `OcrException.InitializationError(lastFailureCause)`. Subsequent `ensureInitialized()` calls rethrow immediately without retrying `CompiledModel.create(...)`.
*   **Close / concurrency contract:** `OcrRepositoryImpl.closeEngines()` holds `engineLocks.withAllLocks`. `LocalDetOcrEngine.close()` sets `initialized = false` and releases `scratchBitmap`, `TensorBuffer`s, and `CompiledModel` synchronously **without** acquiring `inferenceMutex`, preventing deadlocks during shutdown.
*   **Pre-allocated scratch buffers:**
    *   `scratchBitmap`: `640x640` `ARGB_8888` (~1.6 MB)
    *   `scratchCanvas` & `scratchPaint` (`FILTER_BITMAP_FLAG or DITHER_FLAG`, `isAntiAlias = true`)
    *   `pixelBuffer`: `IntArray(640 * 640)` (~1.6 MB)
    *   `inputFloatBuffer`: `FloatArray(640 * 640 * 3)` (~4.9 MB)
*   **Letterbox preprocessing:**
    1. Fill `scratchCanvas` with `Color.WHITE` (matches `YoloPanelDetectionEngine` and `FastOcrEngine`, blending cleanly with manga page margins).
    2. Compute uniform scale `minOf(640f / image.width, 640f / image.height)` preserving aspect ratio.
    3. Draw centered onto `scratchBitmap`, recording `LetterboxMapping(scale, padX, padY, originalWidth, originalHeight)`.
    4. Convert ARGB pixels to NHWC RGB floats in `[0.0, 1.0]` using a precomputed 256-entry `BYTE_TO_UNIT_FLOAT` lookup table (avoiding per-pixel floating-point division, reusing the optimization from `FastOcrEngine`).
    5. Write `inputFloatBuffer` into `inputBuffers[0]`.
*   **Why `PanelDetectionRepositoryImpl.kt` stays untouched:** `YoloPanelDetectionEngine` is a `private class` tuned for panel detection (including `findContentBounds`, virtual panel clustering, and panel-specific constants). Leaving it untouched avoids risking regressions in panel-zoom navigation while reusing `ReadingOrderSorter` directly from `core:common`.

### 3. Output Tensor Decoding & NMS Postprocessing (`YoloDetPostprocessor`)

`YoloDetPostprocessor` is a pure Kotlin object (no `android.graphics.Bitmap` or LiteRT runtime dependency) so every edge case can be covered by fast JVM unit tests in `data/src/test/`.

`LocalDetOcrEngine` reads the validated output tensor's actual shape dimensions (`IntArray`, e.g., `[1, 300, 6]` or `[1, 5, 8400]`) and passes them explicitly into `YoloDetPostprocessor.decodeAndFilter(rawOutput, outputShape, mapping, config)`. It never guesses the tensor layout from the flat `FloatArray.size`:

1.  **End-to-end NMS-baked tensor (`shape.size == 3 && shape[2] == 6`):** Each row is `[x0, y0, x1, y1, confidence, classId]` (normalized `[0, 1]` or `[0, inputSize]` pixel coordinates, matching `YoloPanelDetectionEngine`).
2.  **Raw YOLO detection head (`shape.size == 3 && shape[1] >= 5 && shape[2] > shape[1]`):** Transposed format `[1, 4 + C, M]` (e.g., `[1, 5, 8400]` for single-class `text` or `[1, 6, 8400]` / `[1, 7, 8400]` for multi-class `bubble` + `text`) in `[cx, cy, w, h, classScore0, ...]` format.
3.  **Unsupported shape:** Fails fast with `OcrException.InitializationError` during `ensureInitialized()` (and throws `IllegalArgumentException` inside `YoloDetPostprocessor` if called directly in unit tests).

**Postprocessing pipeline:**

1.  **Coordinate unpadding (explicit flag, never guessed at runtime):** `YoloDetConfig.coordinatesNormalized: Boolean` controls whether raw coordinates are multiplied by `config.inputSize` before unpadding:
    *   `val pxLeft = if (config.coordinatesNormalized) modelLeft * config.inputSize else modelLeft`
    *   `normLeft = ((pxLeft - padX) / scale) / originalWidth` (clamped to `[0f, 1f]`, same for `top`, `right`, `bottom`).
2.  **Validation & noise pruning:**
    *   Validate `outputShape[0] == 1 && outputShape[1] > 0` and `rawOutput.size == outputShape[0] * outputShape[1] * outputShape[2]`.
    *   For multi-class `RAW_TRANSPOSED_XYWH` (`[1, 4 + C, M]`, `C > 1`), pick global `argmax` over channels `4 until 4 + C` (assuming post-activation probabilities in `[0, 1]`), then filter by `targetClassIds`.
    *   Drop non-finite values (`NaN`, `Infinity`).
    *   Drop boxes with `confidence < CONFIDENCE_THRESHOLD` (`0.25f`).
    *   Drop boxes not in `targetClassIds` (default `null` accepts all classes; Checkpoint C sets explicit class IDs for the chosen model).
    *   Drop degenerate boxes (`left >= right || top >= bottom`; do not swap inverted corners) and boxes below minimum size thresholds (`normWidth * normHeight < MIN_AREA_RATIO` of `0.0005f` or side `< 8 px` in original image coordinates).
3.  **Greedy NMS + containment suppression:**
    *   Sort candidates by descending confidence.
    *   Suppress candidate `c` if `IoU(kept, c) > NMS_IOU_THRESHOLD` (`0.45f`).
    *   Suppress candidate `c` if a kept box already contains `>= 0.90f` of `c`'s area (prevents duplicate crops when both an inner text block and its enclosing speech bubble fire on the same line).
    *   Cap kept detections at `MAX_DETECTIONS = 100` to bound recognizer loop latency on dense pages.
4.  **Padding expansion:** Add `padW = box.width * boxPaddingRatio / 2f` to each horizontal edge and `padH = box.height * boxPaddingRatio / 2f` to each vertical edge (`boxPaddingRatio = 0.02f`, i.e., **+2% total width/height**, clamped to `[0f, 1f]`) so cropped edges do not clip tall kanji strokes or trailing punctuation fed into `FastOcrEngine`/`LegacyOcrEngine`.

### 4. Reading-Order Sorting

*   Convert each normalized `OcrBoundingBox` into an integer `android.graphics.Rect` scaled to `(image.width, image.height)`.
*   Invoke existing `ReadingOrderSorter.sort(rects, ReadingDirection.RTL)` from `tachiyomi.core.common.util.system.ReadingOrderSorter`, which returns `List<Int>` **permutation indices**. Map back via `sortedIndices.map { boxes[it] }` so original floating-point `OcrBoundingBox` coordinates are preserved without integer-rounding loss.
*   If two bubbles slightly overlap such that no strict horizontal/vertical cut exists, `ReadingOrderSorter` falls back to `compareBy { top }.thenByDescending { right }`.
*   **Known v1 limitation:** Because `ReadingOrderSorter` uses horizontal-then-vertical bisection designed for non-overlapping panels, ungrouped speech bubbles sitting at similar heights across adjacent top panels can be ordered across panel boundaries. Panel-aware bubble grouping is deferred out of Phase 5.
*   After `OcrRepositoryImpl.scanLocally()` runs the recognizer on each crop and drops blank results, re-index `order` sequentially (`0, 1, 2, ...`).

### 5. Box Orientation Inference

Because `DetOcrEngine.detectTextRegions(bitmap)` remains `List<OcrBoundingBox>`, `OcrRepositoryImpl.scanLocally()` calls `YoloDetPostprocessor.inferOrientation(box, imageWidth, imageHeight)`:

*   Compute pixel dimensions `pixelW = box.width * imageWidth` and `pixelH = box.height * imageHeight`.
*   Return `OcrTextOrientation.Vertical` when `pixelH > pixelW * VERTICAL_ASPECT_RATIO_THRESHOLD` (`1.15f`), otherwise `OcrTextOrientation.Horizontal`.
*   **Known v1 limitations:**
    *   Nearly square 1–2 character exclamation bubbles (e.g., 「あっ」) may classify as `Horizontal`.
    *   Multi-column vertical Japanese speech bubbles (e.g., 3–4 vertical columns of 5–6 characters) are routinely wider than they are tall (`pixelW > pixelH`) and will misclassify as `Horizontal` under an aspect-ratio heuristic.
    *   Coarse bubble-level boxes are **not** sufficient for the deferred line/character-level passive raw-image overlays noted in [TODO.md](../../TODO.md).

### 6. Fallback Policy, Failure Latching & Cache Provenance

*   **Fail fast on missing/broken recognizer:** Before invoking `LocalDetOcrEngine.detectTextRegions(bitmap)`, `scanLocally()` checks a session-level recognizer failure latch and recognizer asset readiness/init so missing `ocr/` or `ocr_fast/` assets do not waste full detection latency and crop allocations on every page.
*   **Explicit fallback gating:** `OcrRepositoryImpl.scanLocalOrFallback()` delegates to `internal suspend fun runLocalWithFallback(useFallback, onFallbackLog, scanLocal, scanFallback)`, which catches **only** `OcrException.DetectionUnavailable` and `OcrException.InitializationError` (never `OcrException.ConnectionError` or `CancellationException`):
    *   When `useFallbackModelsPref.get()` is `true`: log a `WARN` naming the failing stage (detector vs. recognizer) and exception, then route the page to `scanWithGlens(..., modelKey = OcrModel.GLENS)` so cloud fallback results are never mislabeled in `ocr_cache.db` as `LEGACY` or `FAST`. (`OwOcrEngine` is used only when the user explicitly selects `OcrModel.OWOCR`.)
    *   When `useFallbackModelsPref.get()` is `false`: rethrow immediately with zero network requests.
*   **Session-level failure latching:** Both `LocalDetOcrEngine` and local recognizer failures latch for the active session so subsequent pages skip repeated `CompiledModel.create(...)` attempts. Calling `cleanup()` resets `detEngine = null` and clears the session failure latch.

### 7. Memory, Latency & Lifecycle Budget

| Metric | Target | Basis |
| :--- | :--- | :--- |
| Quantized model size | `<= 15 MB` | YOLOv8n/v11n INT8 (3–6 MB) or FP16 (6–12 MB) |
| Peak RAM delta (detector only) | `<= 60 MB` | Model weights + `640x640` scratch bitmap (1.6 MB) + `pixelBuffer` (1.6 MB) + `inputFloatBuffer` (4.9 MB) + output tensor (`< 1 MB`) |
| Cold init latency | `<= 1,000 ms` | Asset mmap + LiteRT CPU compile on 2–4 threads |
| Per-page detection on `workout_phone` (`x86_64` CPU) | `<= 1,500 ms` | Preprocess + inference + NMS/sorting |
| Per-page detection on ARM64 phone | `<= 400 ms` | Typical mid-range ARM64 NEON throughput |

*   **Cleanup:** `OcrRepositoryImpl.closeEngines()` already acquires `engineLocks.withAllLocks` and calls `detEngine?.close(); detEngine = null`. `LocalDetOcrEngine.close()` recycles `scratchBitmap`, closes all `TensorBuffer`s and `CompiledModel`, and guards each close with initialized checks (matching `FastOcrEngine.closeInternal()`).
*   **Note on `OcrCacheDatabase`:** No schema changes are required; `ocr_regions` already persists `regionOrder`, normalized coordinates, `text`, and `orientation`.

--------------------------------------------------------------------------------

## Alternatives Considered

### Alternative A: DBNet / `comic-text-detector` Segmentation Model

*   **Pros:** Produces fine-grained text-line masks that align more closely with future passive raw-image furigana overlays (`TODO.md`).
*   **Cons:** Requires probability-map thresholding, connected-component or contour tracing, and polygon unclipping in Kotlin (no OpenCV dependency exists in the repo), increases CPU latency, and can fragment multi-line speech bubbles before cropping into `FastOcrEngine`/`LegacyOcrEngine`.
*   **Reason for Rejection:** Quantized YOLOv8/YOLOv11 bubble/block detection matches existing recognizer crop expectations and reuses the LiteRT YOLO pattern from `YoloPanelDetectionEngine`, avoiding custom contour/unclip postprocessing without OpenCV.

### Alternative B: On-Demand Model Download into `context.filesDir`

*   **Pros:** Avoids increasing base APK size for users who only use Google Lens or OwOCR.
*   **Cons:** Breaks offline-first readiness on initial install and adds download UI, resumable transfer, checksum verification, and storage error states outside Phase 5's scope.
*   **Reason for Rejection:** Loading the quantized `.tflite` model from `data/src/main/assets/ocr_det/model.tflite` guarantees offline-first readiness when bundled while degrading cleanly to `UnavailableDetOcrEngine` if the file is absent in a dev checkout.

### Alternative C: Extending `DetOcrEngine` with Per-Box Orientation & Confidence

*   **Pros:** Allows future detectors to pass explicit text-orientation flags and confidence scores directly to `OcrRepositoryImpl`.
*   **Cons:** Changes the `DetOcrEngine` contract even though standard bubble/block YOLO detectors do not emit text-orientation labels, adding unused surface area in Phase 5.
*   **Reason for Rejection:** Keeping `DetOcrEngine.detectTextRegions(image: Bitmap): List<OcrBoundingBox>` unchanged avoids unnecessary interface churn while inferring `OcrTextOrientation` from pixel-space aspect ratio inside `OcrRepositoryImpl.scanLocally()`.

### Alternative D: Refactoring `YoloPanelDetectionEngine` into a Shared Multi-Purpose Engine

*   **Pros:** Eliminates duplicated LiteRT `CompiledModel` setup and letterbox code between panel detection and OCR text detection.
*   **Cons:** Couples two unrelated features (`PanelDetectionRepositoryImpl` includes `findContentBounds`, virtual panel clustering, and panel caching) and raises regression risk for panel-zoom reading.
*   **Reason for Rejection:** Out of scope for Phase 5: reuse `ReadingOrderSorter` directly from `core:common` and keep detector code isolated under `mihon.data.ocr`.

### Alternative E: Always Falling Back to Glens When Local OCR Fails

*   **Pros:** Masks missing or corrupt local assets behind automatic cloud OCR.
*   **Cons:** Violates user offline/privacy expectations when `pref_use_fallback_models` is disabled.
*   **Reason for Rejection:** `scanLocalOrFallback()` falls back to `GlensOcrEngine` on `DetectionUnavailable` or `InitializationError` only when `pref_use_fallback_models` is `true`, keeping offline/privacy guarantees intact when disabled.

--------------------------------------------------------------------------------

## Non-Functional Requirements

*   **Security & Privacy:** When `pref_use_fallback_models` is `false` and a local model (`OcrModel.LEGACY` or `OcrModel.FAST`) is selected, manga page bitmaps never leave the device—even when the detector asset is missing or LiteRT initialization fails.
*   **Performance & Latency:** Targets `<= 1,500 ms` per page on `workout_phone` (`x86_64` CPU emulator), `<= 400 ms` on mid-range ARM64 devices, `<= 1,000 ms` cold init, and `<= 60 MB` peak RAM delta (detector only).
*   **APK Footprint:** Quantized model asset is capped at `<= 15 MB` uncompressed (stored once in universal APK and per-ABI split APKs because `androidResources.noCompress` already includes `tflite`).
*   **Rollout & Rollback:** Shipping without `data/src/main/assets/ocr_det/model.tflite` safely degrades to `UnavailableDetOcrEngine()` with no runtime crash. Rolling back a problematic model requires only removing/replacing `model.tflite` or reverting `OcrRepositoryImpl.detectionEngine()` to `UnavailableDetOcrEngine()`.

--------------------------------------------------------------------------------

## Detailed Implementation Plan

The implementation is split into three clean, independently verifiable checkpoints.

### Checkpoint A: Pure-Kotlin Postprocessor & Unit Tests (No Android/LiteRT Dependency)

#### 1. `data/src/main/java/mihon/data/ocr/YoloDetPostprocessor.kt` (Create)

*   **Type / Scope:** `internal object YoloDetPostprocessor` pure-Kotlin helper in `mihon.data.ocr` (no `Bitmap` or LiteRT imports; nested or package-level `internal` data types). Note: `PanelDetectionRepositoryImpl.kt` also has a `private data class LetterboxMapping` in another package—no compile conflict.
*   **Proposed Changes:**
    *   Define `internal data class LetterboxMapping(val scale: Float, val padX: Float, val padY: Float, val originalWidth: Int, val originalHeight: Int)`.
    *   Define `internal data class YoloDetConfig(val inputSize: Int = 640, val coordinatesNormalized: Boolean = true, val confidenceThreshold: Float = 0.25f, val nmsIouThreshold: Float = 0.45f, val containmentThreshold: Float = 0.90f, val minAreaRatio: Float = 0.0005f, val minSidePixels: Int = 8, val boxPaddingRatio: Float = 0.02f, val maxDetections: Int = 100, val targetClassIds: Set<Int>? = null, val signatureName: String? = null, val inputTensorName: String? = null, val outputTensorName: String? = null, val outputShape: IntArray? = null)`.
    *   Define `internal enum class OutputLayout { NMS_BAKED_XYXY, RAW_TRANSPOSED_XYWH }`.
    *   Implement `resolveLayout(outputShape: IntArray): OutputLayout` accepting `[1, N, 6]` (`outputShape[0] == 1 && outputShape[1] > 0 && outputShape[2] == 6`) or `[1, 4 + C, M]` (`outputShape[0] == 1 && outputShape[1] >= 5 && outputShape[2] > outputShape[1]`) and throwing `IllegalArgumentException` otherwise.
    *   Implement `decodeAndFilter(rawOutput: FloatArray, outputShape: IntArray, mapping: LetterboxMapping, config: YoloDetConfig = YoloDetConfig()): List<OcrBoundingBox>`:
        *   Validate `rawOutput.size == outputShape[0] * outputShape[1] * outputShape[2]` and branch on `resolveLayout(outputShape)`.
        *   Scale coordinates using explicit `config.coordinatesNormalized` (never guessed from box values).
        *   For multi-class `RAW_TRANSPOSED_XYWH`, pick global `argmax` over channels `4 until 4 + C`, then filter by `targetClassIds`.
        *   Unpad via `LetterboxMapping`, normalize to `[0f, 1f]`, clamp, and drop non-finite, low-confidence, excluded-class, degenerate (`left >= right || top >= bottom`), or sub-threshold boxes (`area < minAreaRatio` or `widthPx < minSidePixels` or `heightPx < minSidePixels`).
        *   Apply greedy class-agnostic NMS (`iou > nmsIouThreshold`) and containment suppression (`>= containmentThreshold`), capped at `maxDetections`.
        *   Expand each kept box by `box.width * boxPaddingRatio / 2f` per side (`+2%` total) and clamp to `[0f, 1f]`.
    *   Implement `inferOrientation(box: OcrBoundingBox, imageWidth: Int, imageHeight: Int, verticalAspectThreshold: Float = 1.15f): OcrTextOrientation`.

#### 2. `data/src/test/java/mihon/data/ocr/YoloDetPostprocessorTest.kt` (Create)

*   **Type / Scope:** JVM unit tests (`org.junit.jupiter:junit-jupiter:6.1.1` + Kotest assertions).
*   **Proposed Changes:** Verify:
    *   `resolveLayout` accepts `[1, 300, 6]` and `[1, 5, 8400]` / `[1, 6, 8400]` and rejects malformed ranks/dimensions.
    *   `NMS_BAKED_XYXY` and `RAW_TRANSPOSED_XYWH` decoding accuracy under asymmetric letterbox padding (portrait manga page `1000x1600` and landscape double-spread `2000x1200`).
    *   Non-finite (`NaN`/`Infinity`), low-confidence, out-of-class, degenerate, and sub-threshold noise box filtering.
    *   Greedy NMS overlap suppression, nested-box containment suppression, and `maxDetections` cap.
    *   Padding expansion clamping at `[0f, 1f]` page edges.
    *   `inferOrientation` returns `Vertical` for tall bubbles (`pixelH > 1.15 * pixelW`) and `Horizontal` for wide/square bubbles.

*   **Checkpoint A Verification Command:**

```powershell
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat :data:testDebugUnitTest --tests "mihon.data.ocr.YoloDetPostprocessorTest"
```

---

### Checkpoint B: `LocalDetOcrEngine`, `OcrRepositoryImpl` Wiring & Fallback Policy

#### 3. `data/src/main/assets/ocr_det/.gitkeep` (Create)

*   **Type / Scope:** Asset directory placeholder.
*   **Proposed Changes:** Ensure `data/src/main/assets/ocr_det/` exists in version control for placing `model.tflite` without committing an unverified binary weight file.

#### 4. `data/src/main/java/mihon/data/ocr/LocalDetOcrEngine.kt` (Create)

*   **Type / Scope:** Internal LiteRT implementation of `DetOcrEngine`.
*   **Proposed Changes:**
    *   Constructor: `internal class LocalDetOcrEngine(private val context: Context, private val environment: Environment, private val modelPath: String = DEFAULT_MODEL_PATH, private val config: YoloDetConfig = YoloDetConfig()) : DetOcrEngine` where `DEFAULT_MODEL_PATH = "ocr_det/model.tflite"`.
    *   Companion helper `isModelAssetPresent(context: Context, modelPath: String = DEFAULT_MODEL_PATH): Boolean` checking `assets.openFd(modelPath)` (closing immediately), falling back to `assets.list(parentDir)` only on `FileNotFoundException`.
    *   Lazy buffer allocation inside `ensureInitialized()` **after** `CompiledModel.create(...)` and validation succeed: `scratchBitmap` (`640x640` `ARGB_8888`), `scratchCanvas`, `scratchPaint`, `pixelBuffer`, `inputFloatBuffer` (**NHWC RGB** ordering with `BYTE_TO_UNIT_FLOAT` lookup table).
    *   `ensureInitialized()` guarded by `inferenceMutex.withLock` and a `failed` latch (rethrows `OcrException.InitializationError(lastFailureCause)` immediately when `failed == true`):
        *   Initialize `CompiledModel` with `Accelerator.CPU` and `cpuThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)`.
        *   Validate `inputBuffers.size == 1 && outputBuffers.isNotEmpty()`. When `config.inputTensorName`, `config.outputTensorName`, and `config.signatureName` are configured, inspect `compiledModel.getInputTensorType(name, sig)` and `compiledModel.getOutputTensorType(name, sig)`: assert `elementType == TensorType.ElementType.FLOAT` and convert `layout?.dimensions?.toIntArray()` for shape checks (`[1, 640, 640, 3]` input; `YoloDetPostprocessor.resolveLayout(outputShape)` output).
        *   Log `coldInitMs` on success.
    *   `detectTextRegions(image: Bitmap): List<OcrBoundingBox>`:
        *   Call `ensureInitialized()` before `inferenceMutex.withLock`. Inside the lock: validate `!image.isRecycled`, letterbox draw onto white `640x640` canvas, populate `inputFloatBuffer` in **NHWC RGB** order, write to `inputBuffers[0]`, run `compiledModel.run(inputBuffers, outputBuffers)`, read output floats, and call `YoloDetPostprocessor.decodeAndFilter(rawOutput, outputShape, mapping, config)`.
        *   Convert normalized boxes to pixel `android.graphics.Rect`, call `val sortedIndices = ReadingOrderSorter.sort(rects, ReadingDirection.RTL)`, and return `sortedIndices.map { boxes[it] }`.
        *   Log timing breakdown (`preprocessMs`, `inferenceMs`, `postprocessMs`, `totalMs`, `regions`).
    *   `close()` sets `initialized = false` and recycles `scratchBitmap` / closes `TensorBuffer`s and `CompiledModel` synchronously **without** acquiring `inferenceMutex` (relies on `engineLocks.withAllLocks`).

#### 5. `data/src/main/java/mihon/data/ocr/OcrRepositoryImpl.kt` (Modify)

*   **Type / Scope:** OCR repository engine factory, lazy crop streaming, orientation assignment, failure latching, and testable fallback helper.
*   **Proposed Changes:**
    *   Add companion/internal helper `internal suspend fun runLocalWithFallback(useFallback: () -> Boolean, onFallback: (Throwable) -> Unit, scanLocal: suspend () -> OcrPageResult, scanFallback: suspend () -> OcrPageResult): OcrPageResult` catching only `OcrException.DetectionUnavailable` and `OcrException.InitializationError` (never `ConnectionError` or `CancellationException`).
    *   In `detectionEngine()`: if `localOcrAvailable() && LocalDetOcrEngine.isModelAssetPresent(context)`, instantiate `LocalDetOcrEngine(context, requireEnvironment())`; otherwise log `INFO` and return `UnavailableDetOcrEngine()`.
    *   In `scanLocalOrFallback()`: call `runLocalWithFallback(...)`; on fallback, log a `WARN` naming the failing stage (detector vs. recognizer) and call `scanWithGlens(..., modelKey = OcrModel.GLENS)` so fallback results are never mislabeled in `ocr_cache.db`.
    *   In `scanLocally()`: check recognizer failure latch/readiness before running `LocalDetOcrEngine.detectTextRegions()`, stream crops one-by-one (recycling each crop after recognition instead of buffering up to 100 `IntArray` `OcrImage`s), replace hardcoded `OcrTextOrientation.Horizontal` with `YoloDetPostprocessor.inferOrientation(box, image.width, image.height)`, and re-index `OcrRegion.order` sequentially (`0, 1, ...` via a `nextOrder++` counter or `.mapIndexed { order, region -> region.copy(order = order) }`).
    *   In `closeEngines()`: reset `detEngine = null` and clear the session recognizer/detector failure latches.

#### 6. `data/src/test/java/mihon/data/ocr/OcrLocalFallbackTest.kt` (Create)

*   **Type / Scope:** Direct JVM unit test against `OcrRepositoryImpl.runLocalWithFallback(...)` (no `Environment.create()` or Android framework dependency).
*   **Proposed Changes:** Verify:
    *   `DetectionUnavailable` + `useFallback = true` invokes `onFallback` and `scanFallback`.
    *   `InitializationError` + `useFallback = true` invokes `onFallback` and `scanFallback`.
    *   `DetectionUnavailable` or `InitializationError` + `useFallback = false` rethrows with zero `scanFallback` calls.
    *   `ConnectionError` and `CancellationException` are never intercepted even when `useFallback = true`.

*   **Checkpoint B Verification Commands:**

```powershell
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat :data:testDebugUnitTest
.\gradlew.bat :app:assembleDebug
```

---

### Checkpoint C: Model Placement, Attribution & Live `workout_phone` Verification

#### 7. `data/src/main/assets/ocr_det/model.tflite` (Gate: model selection, license & SHA-256 verification)

*   **Type / Scope:** Quantized YOLOv8n/YOLOv11n Float32-I/O `.tflite` binary (`<= 15 MB`).
*   **Proposed Changes:** Before bundling, select a license-verified model artifact (clearing AGPL-3.0 obligations), verify its class map / output shape / `coordinatesNormalized` flag, place it at this path, and record source URL, version, SHA-256 checksum, and license text in a repo-tracked file (e.g., `docs/models/ocr_det_attribution.md` or root `THIRD_PARTY_NOTICES.md` — note `app/build.gradle.kts:159` excludes `META-INF/NOTICE` during packaging).

#### 8. `TODO.md` (Modify)

*   **Type / Scope:** Backlog status update after live emulator verification.
*   **Proposed Changes:** Record measured `workout_phone` latency/RAM results and clarify that coarse bubble-level boxes are **not** sufficient for line/character-level passive raw-image overlays (`TODO.md` L13).

*   **Checkpoint C Verification (Live on `workout_phone` AVD):**
    1. Install `app\build\outputs\apk\debug\app-x86_64-debug.apk` via `android install`.
    2. Push a local Japanese manga test chapter to `/sdcard/Yomihon/local/` and refresh Local source.
    3. **Absent-model check:** With `model.tflite` absent, verify `INFO` log confirms fallback to `UnavailableDetOcrEngine`; with fallback `false`, no Glens call occurs; with fallback `true`, Glens fallback succeeds and caches `OcrModel.GLENS` in `ocr_cache.db`.
    4. **(a) Detector-only check (once `ocr_det/model.tflite` is placed):**
       * Inspect `logcat` for `LocalDetOcrEngine` timings (`coldInitMs <= 1000`, `totalMs <= 1500` per page).
       * Measure detector peak RAM delta via `dumpsys meminfo app.yomihon.dev` (`<= 60 MB`).
       * Confirm `LocalDetOcrEngine.detectTextRegions()` emits non-empty normalized `[0, 1]` boxes (`left < right`, `top < bottom`) sorted in RTL order with zero `FATAL EXCEPTION` or native LiteRT crashes.
    5. **(b) Full Airplane Mode end-to-end offline scan (gated on supplying upstream `ocr/` or `ocr_fast/` recognizer assets):**
       * Set Airplane Mode ON and `pref_use_fallback_models = false`.
       * Query `ocr_cache.db` `ocr_regions` rows for valid `[0, 1]` bounds (`left_norm < right_norm`, `top_norm < bottom_norm`), contiguous `region_order` (snake_case SQLite column), and `Vertical` `orientation` on tall single-column speech bubbles.
       * Capture visual overlay screenshots with `android screen capture`.

--------------------------------------------------------------------------------

*Drafted with EGM*
