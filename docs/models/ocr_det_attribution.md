# Local Text Detector Model Attribution (`ocr_det/model.tflite`)

> Note: The binary `.tflite` file is git-ignored (`data/src/main/assets/ocr_det/*.tflite`) and placed locally for dev/release packaging.

* **Model:** `leoxs22/manga-panel-detector-yolo26n` (`manga_panel_detector_int8.tflite`)
* **Source URL:** `https://huggingface.co/leoxs22/manga-panel-detector-yolo26n/resolve/main/manga_panel_detector_int8.tflite`
* **Asset Path:** `data/src/main/assets/ocr_det/model.tflite`
* **Size:** `2,837,823` bytes (`2.71 MB`)
* **SHA-256:** `B1A7D8D4492E04A777AE0D3EFD9DC1FBD6E8F361971EADB813279CE3DFD1B464`
* **License:** AGPL-3.0 (Ultralytics YOLO26 base model). Training dataset `hal-utokyo/Manga109-s` requires clear dataset attribution (no dataset images redistributed).
* **Tensor Metadata (verified from TFLite flatbuffer header):**
  * Input `0`: name `'images'`, type `FLOAT32`, shape `[1, 640, 640, 3]` (NHWC RGB normalized `[0, 1]`)
  * Output `0`: name `'Identity'`, type `FLOAT32`, shape `[1, 300, 6]` (`[x0, y0, x1, y1, confidence, classId]`)
  * Class map: `0 = panel`, `1 = text` (`LocalDetOcrEngine.DEFAULT_CONFIG` filters `targetClassIds = setOf(1)`)
