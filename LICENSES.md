# Licenses

## Sift models

### NudeNet 320n detector
- **File:** `app/src/main/assets/models/nudenet_320n.onnx` (bundled, SHA-256 `c15d8273adad2d0a92f014cc69ab2d6c311a06777a55545f2c4eb46f51911f0f`), taken unchanged from the `nudenet` 3.4.2 package on PyPI
- **Source:** https://github.com/notAI-tech/NudeNet
- **License:** AGPL-3.0 according to the repository (the PyPI package says MIT). GPLv3 section 13 allows combining with AGPL-3.0 work; the model file itself stays under its own licence.

### NSFW image detector (ViT, 5 classes)
- **File:** not bundled; downloaded on first use from https://huggingface.co/onnx-community/nsfw-image-detector-ONNX (`onnx/model_quantized.onnx`, commit `6626debca038a8f7aa1729b1eaee3bd4eb929ad6`, SHA-256 `10354606f3442d24308c0a37d1fd6205ab7ce7bf31669e186a4fc5cf7f51b455`)
- **Original model:** https://huggingface.co/LukeJacob2023/nsfw-image-detector, Apache-2.0. The ONNX repository carries no licence text of its own; that it is a conversion of this model is our reading of the identical labels and size.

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
