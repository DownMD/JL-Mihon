# Stage 6 — Comprehension Test Report

Target: `docs/designs/phase5_local_text_detection.md` (read alone, zero external `GoldfishContext`)
- `FeatureRange`: lines 1–268
- `DetailedRange`: lines 269–383

## (1) What the feature does and why

This document proposes adding an on-device LiteRT text/bubble detection engine (`LocalDetOcrEngine`) to replace the current `UnavailableDetOcrEngine` stub in `JL-Mihon`'s OCR pipeline. Today, local recognition engines (`LegacyOcrEngine`, `FastOcrEngine`) can read pre-cropped bubbles, but full-page OCR and Phase 2 background pre-OCR always fail locally (`OcrException.DetectionUnavailable`) and either silently reroute to Google Lens (`GlensOcrEngine`) or fail when offline. By bundling a quantized YOLOv8/YOLOv11 `.tflite` detector and inferring vertical vs. horizontal box orientation from aspect ratio, the feature enables offline full-page manga region detection in right-to-left reading order while restricting fallback to `GlensOcrEngine` strictly to cases where `pref_use_fallback_models` is enabled.

## (2) How the implementation plan executes it

The plan executes across three checkpoints: (A) implement and JVM unit-test a pure-Kotlin `YoloDetPostprocessor` (handling letterbox unpadding, `NMS_BAKED_XYXY` and `RAW_TRANSPOSED_XYWH` layouts, filtering, greedy NMS + containment suppression, 2% box padding, and aspect-ratio orientation inference); (B) add an `ocr_det/.gitkeep` placeholder, create `LocalDetOcrEngine` (CPU-only LiteRT `CompiledModel` with `2..4` threads, pre-allocated `640x640` scratch buffers, strict tensor shape/dtype validation, and a `failed` latch), wire it into `OcrRepositoryImpl` (`detectionEngine()`, `scanLocalOrFallback()` catching both `DetectionUnavailable` and `InitializationError`, and `scanLocally()` orientation + contiguous re-indexing), and add `OcrLocalFallbackTest`; and (C) place a license-verified `data/src/main/assets/ocr_det/model.tflite` externally, update `TODO.md` with attribution/metrics, and verify both absent-model degradation and present-model offline execution on the `workout_phone` emulator.

---

## Findings

### 🔴 Blocker
1. **Unresolvable prerequisite in Checkpoint C end-to-end verification (L20, L25, L42, L378):** Recognizer assets (`ocr/*`, `ocr_fast/*`) are missing and out of scope, yet Checkpoint C Step 4 expects full Airplane Mode offline OCR populating `ocr_cache.db` `ocr_regions` rows solely by placing `ocr_det/model.tflite`.

### 🟡 Major
1. **No concrete model, class schema, or output layout selected (L53–54, L170, L180, L364–367).**
2. **Undefined `localOcrAvailable()` condition (L106, L340).**
3. **Contradictory failure-handling path between diagram and detailed plan (L106–107 vs. L149, L209, L325, L340).**
4. **Unspecified coordinate-space detection rule and incomplete unpadding formula (L169, L175–176, L285):** L176 omits `* inputSize` when coordinates are normalized `[0, 1]`.
5. **Incomplete multi-class decoding specification for `RAW_TRANSPOSED_XYWH` (L170, L180, L283–288):** Argmax vs. multi-label per anchor, logits vs. probabilities unspecified.
6. **Unclear `ReadingOrderSorter.sort(...)` return contract and mapping back to floats (L118, L191–194, L332).**
7. **Undefined project types, properties, and lock semantics (L13, L38, L83, L104, L194, L200, L221, L342).**
8. **Hedged testability approach for `OcrLocalFallbackTest.kt` (L344–350).**

### 🟢 Nit
1. Undefined project-specific terms and unlinked references (`JL-Mihon`, upstream `Yomihon`, `Phase 2 background pre-OCR`, `OwOCR`, `LiteRT`, `ReaderOcrOverlayRenderer`, `TODO.md`, `workout_phone`, `fallbackFor()`, `EGM`).
2. Minor naming inconsistencies (`pref_use_fallback_models` vs. `useFallbackModelsPref`; `environmentResult` vs. `requireEnvironment()`).
3. Close-time lifecycle detail (`LocalDetOcrEngine.close()` mutex/latch behavior).
