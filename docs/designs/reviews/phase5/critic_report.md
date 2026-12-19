# Stage 7 — Critic Review Report (`FeatureRange`: lines 1–268)

Target: `docs/designs/phase5_local_text_detection.md` (lines 1–268)

---

## Design Critic (`egm-design`) — Request Changes

### 🔴 Blockers
1. **B1 — Unsourced model artifact, unresolved AGPL-3.0 licensing, and missing recognizers break CUJ 1** (L20, L25, L51, L53–54, L61–65, L130–139, L263).
2. **B2 — `scanLocally()` runs full detection and crops the entire page before discovering the recognizer is broken, and `FastOcrEngine` has no failure latch** (L103–127, L206–209; `OcrRepositoryImpl.kt:449–487`; `FastOcrEngine.kt:136–144`).
3. **B3 — Expanding `scanLocalOrFallback()` to catch `InitializationError` inherits silent mislabeling in `ocr_cache.db`** (L34, L125–127, L206–208; `OcrRepositoryImpl.kt:42, 255, 321–335, 363–370`): `scanWithGlens()` persists `modelKey` (`LEGACY`/`FAST`) instead of `OcrModel.GLENS`, and log message at L326 says `"local detection is unavailable"` for recognizer failures too.

### 🟡 Majors
- **M1:** `ReadingOrderSorter` on ungrouped speech bubbles misorders cross-panel manga dialogue and requires `android.graphics.Rect` (not pure-JVM testable) (`ReadingOrderSorter.kt:21–66`).
- **M2:** Ambiguous coordinate scaling (`[0, 1]` vs. `[0, 640]`) can silently produce 0 detections; add explicit `coordinatesNormalized: Boolean`.
- **M3:** `<= 60 MB` RAM budget omits `boxCrops` (`IntArray` heap copies), concurrent recognizer memory, and eager scratch allocation.
- **M4:** Aspect-ratio heuristic (`1.15f`) systematically misclassifies multi-column vertical Japanese bubbles (wider than tall).
- **M5:** Concurrency & lifecycle invariant for `LocalDetOcrEngine.close()` is unspecified (`inferenceMutex` vs. `engineLocks.withAllLocks`).

### 🟢 Nits
- Contradictory `OwOcrEngine` fallback statement (L34 vs. L207).
- Inaccurate asset-path wording (L132 vs. L20).
- Containment drop (`>= 0.90f`) can erase dialogue nested inside narration/SFX boxes.
- Asset probe edge case (`openFd` vs. `list()` for compressed/0-byte assets).
- Missing benchmark protocol (resolution, warm-up, P50/P95).

---

## Structural Reviewer (`egm-structural`)

Heading hierarchy, section order, dividers, and GFM table syntax are valid. 0 Blockers, 4 Majors, 5 Nits:
- **Majors:** (1) `OwOcrEngine` fallback contradiction (L34 vs. L207); (2) stale either/or phrasing in `Goals` L36 for orientation; (3) ASCII diagram misrepresents `LocalDetOcrEngine` init failure path (L106–111 vs. L146–149); (4) ASCII diagram uses rank-2 tensor shapes `[N, 6]` / `[4+C, M]` instead of rank-3 `[1, N, 6]` / `[1, 4+C, M]` (L113).
- **Nits:** `Non-Goals` L45 hedge on `PanelDetectionRepositoryImpl`; diagram omits blank-drop & re-indexing; `Goals` L34 omits recognizer `InitializationError`; `Goals` L37 / `Open Questions #5` L57 drift vs. §7 table; inconsistent YOLOv8/v11 naming & hardcoded line 484.

---

## Style Copy Editor (`egm-style`)

0 Blockers, 5 Majors, 8 Nits:
- **Majors:** (1) `OwOcrEngine` fallback contradiction (L34 vs. L207); (2) stale phrasing on L25 & L36; (3) uncalibrated claim `"guarantees offline-first readiness"` (L238); (4) uncalibrated ARM64 `<= 400 ms` basis (L219, L263); (5) overstated `"every edge case"` / `"fast"` JVM tests (L165).
- **Nits:** Recurring vague adverb `cleanly` (6x) / `gracefully`, filler `safely`/`only`/`concrete`/`tiny noise speckles`/`valid`/`unnecessary interface churn`, redundancy `contiguous without gaps`, broad negative assertion in CUJ 4.
