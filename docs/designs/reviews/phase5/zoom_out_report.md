# Stage 5 — Initial Zoom Out Review Report

Target: `docs/designs/phase5_local_text_detection.md` (lines 1–383)

---

## Part A: Zoom Out Reviewer (`egm-zoom-out`)

**Verdict:** Request Changes — The draft designs speculative multi-format postprocessing and low-level LiteRT details **before selecting an actual model**, and its live end-to-end verification (Checkpoint C) cannot pass without missing recognizer assets (`ocr/` / `ocr_fast/`).

### 🔴 Blocker
1. **Missing prerequisite: No recognizer `.tflite` assets exist in the repo** (L20, L25, L61–65, L364–379). `FastOcrEngine.kt` requires `ocr_fast/encoder.tflite` + `decoder.tflite` (and `LegacyOcrEngine` requires `ocr/*`). Even after `LocalDetOcrEngine` detects boxes, `OcrRepositoryImpl.scanLocally()` (L471–476) will throw `OcrException.InitializationError` on every crop.
2. **Model selection is still unresolved despite being marked "resolved"** (L51–54, L130–139, L364–367). No concrete model artifact, source URL, export recipe, class map, or verified redistribution license is named.

### 🟡 Major
3. **YAGNI: Speculative dual-layout `YoloDetPostprocessor` and 9-knob `YoloDetConfig`** (L113–117, L148, L163–187, L275–289). Pick one concrete model and decode its single known output shape, coordinate space, and class IDs.
4. **Wasted local inference & asymmetric failure latching on `InitializationError` fallback** (L55, L204–209, `OcrRepositoryImpl.kt:304–336, 441–487`). Detection runs (~1.5 s) and crops every box before recognizer init fails; `FastOcrEngine.ensureInitialized()` has no failure latch.
5. **Unverified LiteRT API assumptions for tensor shape/dtype introspection** (L147–148, L327).
6. **Unresolved mismatch with `TODO.md` L13 passive overlay expectation** (L26, L53, L372). Bubble-level boxes are not sufficient for line-level passive overlays.
7. **Vague unit test plan for `OcrLocalFallbackTest`** (L344–350). `OcrRepositoryImpl` constructs `AndroidPreferenceStore` and `Environment` directly and `scanLocalOrFallback()` is `private`.

### 🟢 Nit
8. Altitude drops (implementation weeds: `Paint` flags, `BYTE_TO_UNIT_FLOAT`, `!image.isRecycled`) belong in code/PRs.
9. Internal contradiction on `OwOcrEngine` fallback (L34 vs. L207).
10. Note `ReadingOrderSorter.sort()` returns `List<Int>` indices and depends on `android.graphics.Rect`.
11. Note `OcrEngineLocks.withDetectionLock` vs. `LocalDetOcrEngine.inferenceMutex` redundancy.

---

## Part B: Inventive Catalyst / TRIZ (`egm-inventive-catalyst`)

No 🔴 Blockers. Identified 5 🟡 Major contradictions and 2 🟢 Nits:

### 🟡 Major
1. **Duplicate 640×640 YOLO detector stack & LiteRT `Environment`** (L132–161, L246–250). `YoloPanelDetectionEngine` already detects `BUBBLE_CLASS_ID = 1`. Share one app-scoped LiteRT `Environment` and consider exposing `BUBBLE_CLASS_ID` detections as a zero-extra-model fallback source.
2. **Late recognizer failure causes wasted detection & eager crop churn** (L25, L120–127, L340–342). Probe recognizer readiness before running detection, and stream crops lazily one-by-one instead of buffering up to 100 `IntArray` `OcrImage`s in heap.
3. **Asymmetric containment suppression leaves duplicate bubble/text-block pairs** (L185, L287). If the inner text block scores higher than its enclosing bubble, both survive. Evaluate containment symmetrically with an explicit retention rule.
4. **Per-page repeated failure overhead despite `failed = true` latch** (L149, L209, L325, L341). Short-circuit at session level in `scanLocalOrFallback()` before `image.useBitmap`.
5. **Unbounded recognizer loop latency & foreground starvation under `MAX_DETECTIONS = 100`** (L186, L218–219). Cap/rank by confidence × area and tie budget to scan priority.

### 🟢 Nit
6. Artificial interface freeze rationale on `internal interface DetOcrEngine` (it is `internal` to `:data`, not public `domain`).
7. Implicit per-call coordinate scale guessing (`[0, 1]` vs. `[0, inputSize]`) can catastrophically misclassify tiny corner boxes.
