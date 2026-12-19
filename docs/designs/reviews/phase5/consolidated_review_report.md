# Consolidated EGM Review Report — Phase 5: On-Device Local Text Detection

*   **Design Doc:** [phase5_local_text_detection.md](../../phase5_local_text_detection.md)
*   **Semantic Split:** `FeatureRange` (`1..268`), `DetailedRange` (`269..383`)
*   **Mode:** Uninterrupted Full Flow (Stages 5, 6, 7, 8, 9)
*   **Overall Verdict:** **Request Changes** — Architecture direction is sound, but **5 Blocker-tier themes** (primarily model selection, missing recognizer assets prerequisite, LiteRT 2.2.0 `TensorType` API specifics, fallback/cache correctness, and an unextracted unit-test seam) must be resolved before coding begins.

## Individual Stage Reports

*   Stage 5 (Zoom Out + TRIZ): [zoom_out_report.md](zoom_out_report.md)
*   Stage 6 (Comprehension): [comprehension_report.md](comprehension_report.md)
*   Stage 7 (Design + Structural + Style): [critic_report.md](critic_report.md)
*   Stage 8 (Intermediate Zoom Out): [intermediate_zoom_out_report.md](intermediate_zoom_out_report.md)
*   Stage 9 (Implementation Readiness + Codebase Details + Style): [implementation_readiness_report.md](implementation_readiness_report.md)

---

## Prioritized Action Items

### 🔴 Blocker (Resolve Before Coding)

1. **Resolve the missing recognizer assets prerequisite (`ocr/*`, `ocr_fast/*`) and scope CUJ 1 / Checkpoint C**
   * `FastOcrEngine` and `LegacyOcrEngine` require `.tflite` recognizer assets that are absent from this checkout. Placing `ocr_det/model.tflite` alone cannot complete an Airplane Mode offline scan in Checkpoint C Step 4 (`ocr_cache.db` `ocr_regions` rows). Explicitly state whether Checkpoint C is gated on supplying recognizer assets or split verification into detector-only vs. full-OCR runs.
2. **Select one concrete, license-verified detector model before locking postprocessor code**
   * Name the exact `.tflite` model artifact, source URL, SHA-256, redistribution license (clearing the AGPL-3.0 risk), class map, single output tensor shape, and coordinate space (`normalized` vs. `pixel`). Once selected, collapse `YoloDetPostprocessor` from dual-layout (`OutputLayout` enum + 9-knob `YoloDetConfig`) to that model's single contract.
3. **Fix `scanLocalOrFallback()` ordering, failure latching, and `ocr_cache.db` provenance**
   * Check recognizer readiness *before* running `LocalDetOcrEngine.detectTextRegions()` (otherwise missing recognizer assets waste full detection latency and crop allocations on every page).
   * Add a session-level failure latch (today `FastOcrEngine.ensureInitialized()` has no `failed` latch).
   * Pass `modelKey = OcrModel.GLENS` when falling back to `GlensOcrEngine` so cloud results are not silently cached as `OcrModel.LEGACY`/`FAST`, and update the misleading warning log (`"local detection is unavailable"`).
4. **Specify exact LiteRT `2.2.0` tensor inspection API (and fix `Float32` / `IntArray` mismatch)**
   * In `com.google.ai.edge.litert:litert:2.2.0`, `TensorType.ElementType` uses **`FLOAT`** (not `Float32`), `layout?.dimensions` is **`List<Int>`** (needs `.toIntArray()`), and `CompiledModel.getInputTensorType(name, signature)` / `getOutputTensorType(name, signature)` require tensor/signature names (no existing engine in the repo calls these yet).
5. **Define the exact testable seam for `OcrLocalFallbackTest.kt`**
   * Remove the conditional hedge (`"if testable via helper extraction or MockK"`). Commit to extracting a small pure helper in `OcrRepositoryImpl.kt` (e.g., `internal suspend fun runLocalWithFallback(...)`) and test it directly on JVM.

### 🟡 Major (Fix in Doc Revision / During Implementation)

6. **Fix internal contradictions & ASCII diagram drift**
   * Remove `"(or OwOcrEngine if configured)"` from `Goals` L34 to match `§6` L207 and `OcrRepositoryImpl.fallbackFor()`.
   * Update ASCII diagram L113 from rank-2 `[N, 6]`/`[4+C, M]` to rank-3 `[1, N, 6]`/`[1, 4+C, M]`, and show `ensureInitialized()` throwing `InitializationError` instead of attributing all `init failed` paths to `UnavailableDetOcrEngine()`.
   * Remove stale unresolved phrasing on L25 and L36 (orientation either/or).
   * Explicitly define `localOcrAvailable()` (checks `environmentResult.isSuccess`) and note `ReadingOrderSorter.sort(rects, direction)` returns **`List<Int>`** indices that map back to original float `OcrBoundingBox`es.
7. **Eliminate eager crop buffering in `scanLocally()` & adjust RAM budget**
   * Stream crops one-by-one inside `scanLocally()` instead of holding up to 100 `IntArray`-backed `OcrImage` copies in heap simultaneously.
   * Allocate `LocalDetOcrEngine`'s scratch buffers inside `ensureInitialized()` after `CompiledModel.create()` succeeds, and note detector-only vs. full-page peak RAM separately.
8. **Tighten `YoloDetPostprocessor` and `LocalDetOcrEngine` edge-case contracts**
   * Make coordinate normalization explicit (`coordinatesNormalized: Boolean`, never guessed at runtime); L176 must multiply by `inputSize` when normalized.
   * Validate `rawOutput.size == outputShape[0] * outputShape[1] * outputShape[2]` and `outputShape[0] == 1 && outputShape[1] > 0`.
   * Clarify `boxPaddingRatio` (`+2%` total vs. `+2%` per side), `argmax` vs. multi-label (if multi-class), degenerate-box dropping vs. swapping, `coldInitMs` log emission, `DEFAULT_MODEL_PATH`, `config` parameter, `failed` latch rethrowing `lastFailureCause`, `openFd` exception type (`FileNotFoundException`), and `close()` not acquiring `inferenceMutex` (relying on `OcrEngineLocks.withAllLocks`).
9. **Document known v1 limitations accurately**
   * Multi-column vertical Japanese bubbles (wider than tall) misclassify as `Horizontal` under the `1.15f` aspect-ratio heuristic.
   * Coarse bubble-level boxes are **not** sufficient for the deferred line/character-level passive raw-image overlays noted in `TODO.md` L13.
   * `ReadingOrderSorter` without panel grouping can misorder bubbles across adjacent top panels.

### 🟢 Nit (Polish During Edit)

10. **Codebase accuracy nits:** SQLite column is `region_order` (snake_case, `ocr_cache.sq`), not `regionOrder`; JUnit is `junit-jupiter:6.1.1` (JUnit 6); specify **NHWC RGB** ordering when reusing `BYTE_TO_UNIT_FLOAT`; note `app/build.gradle.kts:159` excludes `META-INF/NOTICE` when picking the attribution file path; catch `DetectionUnavailable` and `InitializationError` explicitly (not base `OcrException`); mark `YoloDetPostprocessor` and helper types `internal`.
11. **Style & calibration nits:** Strip filler adverbs (`cleanly`, `gracefully`, `safely`, `directly`, `clean`), replace uncalibrated claims (`"guarantees offline-first readiness"`, ARM64 `<= 400 ms` without reference device, `"every edge case"`), and split Checkpoint C Step 4's 83-word verification sentence into sub-bullets defining `[0, 1]` bounds (`left < right`, `top < bottom`).

---

## Traceability Matrix

| Action Item | Stage 5 (Zoom Out / TRIZ) | Stage 6 (Comp.) | Stage 7 (Critic) | Stage 8 (Int. Zoom Out) | Stage 9 (Impl. / Codebase) |
| :--- | :--- | :--- | :--- | :--- | :--- |
| 1. Recognizer assets prerequisite | 5A #1 | B1 | B1 | Must Fix #2 | — |
| 2. Concrete model & single-layout postprocessor | 5A #2, #3 | M1 | B1 | Must Fix #1, Fix #1 | — |
| 3. Fallback ordering, latch & cache provenance | 5A #4, 5B #2, #4 | — | B2, B3 | Must Fix #3 | Codebase M3 |
| 4. LiteRT 2.2.0 `TensorType` API | 5A #5 | — | — | Must Fix #4 | Impl B1, Codebase M1 |
| 5. `OcrLocalFallbackTest` seam | 5A #7 | M8 | — | Fix #3 | Impl B2, Style M2 |
| 6. Contradictions, diagram & `ReadingOrderSorter` | 5A #9, #10 | M2, M3, M6 | Struct M1–M4, Style M1–M2, Design M1 | Must Fix #5 | Impl N7, Codebase M2 |
| 7. Lazy crop streaming & RAM budget | 5B #2 | — | Design M3 | Fix #2 | — |
| 8. Postprocessor & engine edge contracts | 5B #7 | M4, M5 | Design M2, M5 | Fix #4, #7 | Impl M3–M6, Style M1 |
| 9. Document v1 limitations & `TODO.md` mismatch | 5A #6 | — | Design M1, M4 | Fix #6 | — |
| 10. Codebase accuracy nits (`region_order`, JUnit 6, NHWC) | — | N2, N3 | Struct N1–N5 | — | Codebase N4–N7, Impl N8–N11 |
| 11. Style & calibration nits | 5A #8 | N1 | Style M3–M5, N1–N8 | Fix #5 | Style N3–N10 |
