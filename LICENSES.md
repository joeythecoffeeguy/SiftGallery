# Licenses

## Sift models

### NudeNet 320n detector
- **File:** `app/src/main/assets/models/nudenet_320n.onnx` (bundled, SHA-256 `c15d8273adad2d0a92f014cc69ab2d6c311a06777a55545f2c4eb46f51911f0f`), taken unchanged from the `nudenet` 3.4.2 package on PyPI
- **Source:** https://github.com/notAI-tech/NudeNet
- **License:** AGPL-3.0 according to the repository (the PyPI package says MIT). GPLv3 section 13 allows combining with AGPL-3.0 work; the model file itself stays under its own licence.

### Optional classifiers
None of these is bundled. Each is downloaded on request from Hugging Face at a fixed commit and checked by SHA-256; the exact addresses and checksums are in `app/src/main/java/com/inferno/gallery/sift/SiftModels.kt`.

| Model | Original, licence | ONNX file used |
|---|---|---|
| NSFW detector (5 classes) | LukeJacob2023/nsfw-image-detector, Apache-2.0 | onnx-community/nsfw-image-detector-ONNX, `onnx/model_quantized.onnx`. That repository has no licence text; that it is a conversion of this model is our reading of the identical labels and size. |
| Falconsai NSFW detection | Falconsai/nsfw_image_detection, Apache-2.0 | onnx-community/nsfw_image_detection-ONNX, `onnx/model_quantized.onnx` |
| AdamCodd NSFW detector | AdamCodd/vit-base-nsfw-detector, Apache-2.0 | the author's own `onnx/model_quantized.onnx` |
| Freepik NSFW detector | Freepik/nsfw_image_detector, MIT | doppeltilde/nsfw_image_detector-ONNX, `onnx/model_quantized.onnx` (a third-party conversion that names Freepik's model as its base) |
| Marqo NSFW detection | Marqo/nsfw-image-detection-384, Apache-2.0 | ICIJ/nsfw-image-detection-384-onnx, `marqo-nsfw-384.onnx` (Apache-2.0) |

---

## Font Licenses
The following typeface from the [Google Fonts collection](https://fonts.google.com) is bundled in this application (`app/src/main/res/font/`). It is licensed under the SIL Open Font License 1.1 — full license text: https://openfontlicense.org

### Google Sans Flex (variable)
- **Source:** https://fonts.google.com
- **License:** SIL Open Font License 1.1
- **Use:** M3 Expressive typography hierarchy across all typography roles (`ui/theme/Type.kt`)

---

## Icon Licenses
All icons are official **Material Symbols** (Rounded style, Apache 2.0) sourced from Google's `material-design-icons` repository (https://github.com/google/material-design-icons), provided via the Android vector drawables at `symbols/android/<name>/materialsymbolsrounded/`.
