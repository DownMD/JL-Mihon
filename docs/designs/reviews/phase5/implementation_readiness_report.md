# Stage 9 — Implementation Readiness Review Report (`DetailedRange`: lines 269–383)

Target: `docs/designs/phase5_local_text_detection.md` (lines 269–383)

---

## Implementation Readiness (`egm-implementation-readiness`)

### 🔴 Blockers
1. **LiteRT 2.2.0 shape/dtype introspection API unspecified** (L327, L331). None of the existing engines call shape/dtype getters.
2. **`OcrLocalFallbackTest.kt` leaves required `OcrRepositoryImpl` refactor undecided** (L341, L344–350). Specify an exact testable helper signature.

### 🟡 Majors
3. **Coordinate normalization detection rule (`[0, 1]` vs. `[0, inputSize]`) is ambiguous** (L285).
4. **Multi-class decoding, flat array size check, `resolveLayout` `outputShape[0]==1 && [1]>0`, `boxPaddingRatio` formula (`+2%` vs `+4%` total), and degenerate-corner handling are underspecified** (L280–288).
5. **`LocalDetOcrEngine` contracts need explicit detail** (`DEFAULT_MODEL_PATH`, `config: YoloDetConfig` parameter, `failed` latch throwing `lastFailureCause`, `inferenceMutex` scope, `openFd` exception type) (L322–328).
6. **Missing `coldInitMs` log emission** required by Checkpoint C step 4 (L325–327 vs. L378).

### 🟢 Nits
7. `ReadingOrderSorter.sort(...)` returns `List<Int>` indices (L332).
8. Explicitly catch `DetectionUnavailable` and `InitializationError` (not base `OcrException` or `CancellationException`) (L341).
9. Concrete Kotlin pattern for re-indexing `OcrRegion.order` (L342).
10. Concrete attribution file path (`app/build.gradle.kts:159` excludes `META-INF/NOTICE`) (L367).
11. Mark `YoloDetPostprocessor` and helper types as `internal` (L277, L322).

---

## Codebase Details Auditor (`egm-codebase-details`)

0 Blockers, 3 Majors, 5 Nits:
- **Majors:**
  1. **LiteRT 2.2.0 `TensorType` API mismatch** (L327): `TensorType.ElementType.FLOAT` (not `Float32`), `layout?.dimensions` is `List<Int>` (needs `.toIntArray()`), and `CompiledModel.getInputTensorType(name, signature)` / `getOutputTensorType(name, signature)` requires tensor/signature names rather than index.
  2. **`ReadingOrderSorter.sort` returns `List<Int>` indices** (L332, `ReadingOrderSorter.kt:21`).
  3. **Unintended widening of `InitializationError` catch in `scanLocalOrFallback()`** (L341) catches recognizer init failures as well as detector init failures.
- **Nits:**
  4. SQLite column name typo: **`region_order`** (snake_case) in `ocr_cache.sq:12–24`, not `regionOrder` (L378).
  5. JUnit version: `org.junit.jupiter:junit-jupiter:6.1.1` (JUnit 6), not JUnit 5 (L293).
  6. Clarify **NHWC RGB** channel ordering when reusing `BYTE_TO_UNIT_FLOAT` (L324, L327, L330).
  7. Note name collision with `PanelDetectionRepositoryImpl.LetterboxMapping` (private, different package) (L279).

---

## Stage 9 Style Copy Editor (`egm-style`)

0 Blockers, 2 Majors, 8 Nits:
- **Majors:** (1) Undefined safety modifier `safely` on `close()` (L334); (2) hedged test feasibility `"if testable via..."` (L346).
- **Nits:** `clean` (L271), `vs.` (L282), `tiny` (L286), `accuracy` (L296), `out-of-class` vs. `excluded-class` + `noise` (L297), `directly` (L341), `clean degradation` (L377), overloaded 83-word sentence + implicit bounds invariant (L378).
