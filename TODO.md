# TODO — Bugs, Polish & Deferred Items

Track discovered bugs, UI/UX polish items, and intentionally deferred features here so future sessions can pick them up or append new ones.

## UI / Visual Polish
- [x] **Phase 3 `OcrResultPopup` `Explain` button overlap:** Moved the **Explain** `AssistChip` into a non-overlapping bottom action `Row` with a `HorizontalDivider` below `DictionaryResults` in `OcrResultPopup.kt`.
- [x] **Phase 4 `SettingsJapaneseLearningScreen` deprecation warning:** Replaced `MenuAnchorType.PrimaryNotEditable` with `ExposedDropdownMenuAnchorType.PrimaryNotEditable` in `app/src/main/java/eu/kanade/presentation/more/settings/screen/SettingsJapaneseLearningScreen.kt`.

## Deferred Features / Follow-Ups
- [ ] **Phase 4 — `BLUR_EXISTING` Furigana Mode (`FuriganaStripDetector`):** Deferred from Phase 4 to avoid bitmap-decoding and viewer touch-dispatch blast radius. Reintroduce as a standalone follow-up using `BitmapRegionDecoder` (or `decodeImageDecoderBitmapRegion`) on `loadedPageInput` and explicit tap-priority hooks in `PagerViewer` / `WebtoonViewer`.
- [ ] **Phase 4 — JPDB Known-Word Sync:** Deferred until after live AnkiDroid sync is verified with an installed AnkiDroid APK. Reuse `AndroidKeystoreSecretStore` (`SecretStore`) for the JPDB API key.
- [ ] **Phase 4 — `LEARNING` vs. `KNOWN` word status from AnkiDroid:** Note-only `FlashCardsContract.Note.CONTENT_URI` (`FLDS`) sync currently writes all synced words as `KNOWN`. Querying card queue/interval state is needed to populate `LEARNING` status and re-enable separate styling.
- [ ] **Phase 4 — Passive raw-image overlays:** Unknown-word underlines and generated furigana currently render only inside the active OCR overlay (`ReaderOcrOverlayRenderer`). Passive overlays over un-tapped manga bubbles require line/character-level bounding boxes; Phase 5's YOLO detector outputs coarse bubble/text-block boxes, so passive overlays remain deferred.

## Unverified Live on Emulator
- [ ] **AnkiDroid `Sync Now` end-to-end:** Requires AnkiDroid APK installed on `workout_phone` with read/write database permission and a populated Japanese deck.
- [ ] **Vertical Japanese OCR overlay ruby placement:** Live screenshot test verified `Horizontal` regions (`今日はいい天気だ`); also verify `Vertical` regions with `OVERLAY_GENERATED` and coral unknown-word underlines.
- [x] **Phase 5 — Full Airplane Mode offline OCR end-to-end:** Verified on `workout_phone` (`airplane_mode_on = 1`, `pref_ocr_model = FAST`, `pref_use_fallback_models = false`) with `LocalDetOcrEngine` (`leoxs22/manga-panel-detector-yolo26n`, 2.71 MB) + `FastOcrEngine` (`bluolightning/manga-ocr-mobile:v1_fp16`, 20.27 MB). `OfflineOcrEndToEndTest` recognized both bubbles verbatim in RTL order with correct `Horizontal` / `Vertical` orientation (`今日はいい天気だ` / `大丈夫ですか`) and cached `ocr_model=FAST` in `ocr_cache.db` (`elapsedMs=3324` cold).
