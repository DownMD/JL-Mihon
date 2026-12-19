# Stage 8 — Intermediate Zoom Out Review Report

Target: `docs/designs/phase5_local_text_detection.md` (full file)

**Overall Verdict:** Request Changes — The doc is structurally solid, but Stages 5–7 surfaced two root blockers (no concrete detector model selected; no recognizer `.tflite` assets present) and the current draft over-engineers the postprocessor to compensate for the missing model decision.

## 1. Complexity & Scope-Creep Check on Stages 5–7 Proposed Fixes

| Proposed Fix (Source) | Verdict | Rationale |
| :--- | :--- | :--- |
| Merge with `YoloPanelDetectionEngine` / reuse `BUBBLE_CLASS_ID = 1` (Stage 5B #1) | Reject (Scope Creep) | Couples panel-zoom navigation to OCR and risks regressions; keep Phase 5 isolated in `mihon.data.ocr`. |
| Priority-tied detection budget & confidence×area ranking (Stage 5B #5) | Reject (YAGNI) | Premature optimization before measuring a single page on `workout_phone`. |
| Symmetric containment suppression rule engine (Stage 5B #3) | Defer / Wait for model | Only relevant if the chosen model emits both bubble and inner-text classes. |
| Panel-aware bubble grouping in `ReadingOrderSorter` (Stage 7 M1) | Defer (Scope Creep) | Pulls `PanelDetectionRepositoryImpl` into Phase 5; flat `ReadingOrderSorter.sort(rects, RTL)` is an acceptable v1 baseline. |
| Classifier / `DetOcrEngine` change for multi-column vertical bubbles (Stage 7 M4) | Reject for v1 | Keep `inferOrientation()` aspect-ratio heuristic; document wide multi-column vertical misclassification. |
| Defining every repo term (`JL-Mihon`, `Yomihon`, `OwOCR`, etc.) (Stage 6 Nit #1) | Reject (Overkill) | Internal design doc; clarify only ambiguous code contracts. |
| Lazy one-by-one crop streaming in `scanLocally()` (Stage 5B #2) | Accept | Simple loop change avoiding up to 100 `IntArray` heap copies. |
| Fix silent `ocr_cache.db` mislabeling on fallback (Stage 7 B3) | Accept | Real correctness bug when caching a `GlensOcrEngine` fallback under `LEGACY`/`FAST`. |
| Remove speculative dual-layout `YoloDetPostprocessor` & 9-knob `YoloDetConfig` (Stage 5A #3) | Accept | Picking one concrete model deletes speculative complexity. |

## 2. Grouped Recommendations

### 🔴 Must Fix Before Coding
1. Select one concrete `.tflite` model (source URL, license check vs. AGPL-3.0, class IDs, output shape, normalized vs. pixel coordinate space).
2. Resolve the missing recognizer assets prerequisite (`ocr/*`, `ocr_fast/*`) and scope Checkpoint C / CUJ 1 accordingly.
3. Define the `InitializationError` fallback contract: check recognizer readiness before detection, latch failures per session, persist `OcrModel.GLENS` on fallback, and fix the warning log.
4. Verify LiteRT 2.2.0 tensor shape/dtype introspection API (`TensorType.ElementType.FLOAT`, `layout?.dimensions`).
5. Fix factual/contract contradictions (`OwOcrEngine` fallback on L34 vs. L207; ASCII diagram rank-3 shapes and init-failure path; `localOcrAvailable()` definition; `ReadingOrderSorter.sort()` returning `List<Int>`).

### 🟡 Fix During Implementation
1. Collapse `YoloDetPostprocessor` to single layout + minimal constants once the model is chosen.
2. Stream crops one-by-one inside `scanLocally()`.
3. Extract a pure fallback-decision helper so `OcrLocalFallbackTest` runs on JVM without native `Environment`.
4. Consolidate `OcrEngineLocks.withDetectionLock` vs. `LocalDetOcrEngine.inferenceMutex` and clarify `close()` mutex behavior.
5. Trim implementation weeds and uncalibrated prose claims.
6. Document the multi-column vertical bubble orientation limitation and `TODO.md` L13 passive overlay mismatch.
7. Fix `openFd` asset-probe edge case and `region_order` / JUnit 6.1.1 / NHWC RGB wording.

### 🟢 Defer / Out of Scope
1. Panel-aware bubble grouping in `ReadingOrderSorter`.
2. Refactoring `YoloPanelDetectionEngine` / sharing `BUBBLE_CLASS_ID = 1`.
3. Priority-tied detection budget & confidence×area ranking.
4. Symmetric containment suppression (unless chosen model emits nested classes).
5. Extending `internal interface DetOcrEngine`.
6. Line-level DBNet / passive raw-image furigana overlays.
