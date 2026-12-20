<p align="center"><img src="art/icon.png" width="120" alt="Sift Gallery icon"></p>

# Sift Gallery

A photo and video gallery for Android that can find adult and sexually suggestive content on your phone, sort it into folders, and let you delete a whole folder in one go. Everything runs on the phone. Nothing is uploaded.

> **Unofficial fork.** Sift Gallery is built on [Photon Gallery](https://github.com/Bn5prS/Photon_Gallery) by **Bn5prS**. It is not made, supported or endorsed by the Photon Gallery project. The gallery itself is their work; this fork adds the Sift tool and changes the name, package and icon, as the original licence asks.

## What Sift does

Open **Collections → Tools → Sift**. The models are under **Settings → Smart Search & OCR**, next to the gallery's other models.

1. **Scan.** Sift looks at every photo and at several frames of every video.
2. **Review.** Results come in groups, shown blurred until you tap the eye:
   - **Sexual**: nudity or bare skin that the models agree is adult
   - **Nudity**: exposed private parts, without the rest
   - **Underwear and swimwear**: bare skin and revealing, nothing private showing
   - **Couples and intimate**: flagged by the models although nobody is undressed (a kiss, a hug). Off unless you switch it on.
   - **Drawings and anime**: adult drawn art
   Tap anything Sift got wrong and press **Not this**.
3. **Move to folder.** Each group goes into its own album (`Pictures/Sift Sexual`, `Sift Nudity`, `Sift Underwear`, `Sift Couples`, `Sift Drawings`). A switch hides these albums from the main timeline.
4. **Delete the folder** when you are ready. This deletes everything in it for good, after one confirmation.

Sift only labels. It never moves or deletes anything by itself.

## How the detection works

All models were trained for this job and all run on the phone.

**Always on, inside the app:** [NudeNet 320n](https://github.com/notAI-tech/NudeNet) (12 MB). It finds exposed body parts: breasts, genitals, buttocks, anus.

**Optional, one download each, with its own switch:**

| Model | Answers with | Size |
|---|---|---|
| [NSFW detector (5 classes)](https://huggingface.co/LukeJacob2023/nsfw-image-detector) | drawings, hentai, neutral, porn, sexy | 87 MB |
| [Falconsai NSFW detection](https://huggingface.co/Falconsai/nsfw_image_detection) | normal, nsfw | 87 MB |
| [AdamCodd NSFW detector](https://huggingface.co/AdamCodd/vit-base-nsfw-detector) | sfw, nsfw (looks at 384 px) | 89 MB |
| [Freepik NSFW detector](https://huggingface.co/Freepik/nsfw_image_detector) | neutral, low, medium, high (looks at 448 px, slowest) | 91 MB |
| [Marqo NSFW detection](https://huggingface.co/Marqo/nsfw-image-detection-384) | nsfw, sfw (small and quick) | 22 MB |

Each classifier that is on gives a vote, and the votes are averaged. So one model that is wrong alone does not flag a photo when the others disagree. The detector can mistake a finger or an elbow for a private part (seen on a real phone), so when classifiers are on, its find only counts if they at least call the picture revealing, or if it is very sure. The detector then decides the group: a private part showing, bare skin only, or nobody undressed. With no optional model on, Sift still finds nudity; the other groups need at least one. "Drawings and anime" needs the 5-class model.

The rules are in [`SiftClassifier.kt`](app/src/main/java/com/inferno/gallery/sift/SiftClassifier.kt), the models and their download addresses in [`SiftModels.kt`](app/src/main/java/com/inferno/gallery/sift/SiftModels.kt). Three settings (Relaxed, Balanced, Strict) change how sure it must be. Every download is checked against a fixed SHA-256 before it is used. Where a model's author published no ONNX file, Sift uses a conversion published by someone else on Hugging Face; [`LICENSES.md`](LICENSES.md) names each one.

To keep scans quick, the detector and the quickest model that is on look at every picture; the slower models are only asked when those two see anything at all. The scan uses two processor cores at low priority and pauses while you touch the screen.

After switching models on or off, use "Scan everything again" so old results are redone with the new set.

### How good is it

- Our own check, on a computer with the same model files: 60 ordinary photos (landscapes, cities, objects, portraits, weddings, families). With the default settings all 60 were left alone, whether one, two or all five optional models were on.
- One of them, a clothed wedding close-up, is called "porn" by the 5-class model. With only that model on it shows up under "Couples and intimate" if you switch that group on. With all five on it is left alone, because the other four say it is fine.
- Classical nude statues: with only the built-in detector, the Venus de Milo is flagged as Nudity on Balanced. With classifiers on that call a statue harmless, it is left alone.
- We have **not** run it on real adult photos ourselves, and the app has only had a first try on one phone. The models' authors report their own accuracy on their model pages.
- Videos are judged by up to six frames, so a short scene can be missed.
- Every photo goes through every model that is on. All five together are several times slower than one, and need a phone with plenty of memory.

It can be wrong in both directions. Always review before deleting.

## Everything else

All of Photon Gallery 4.4.4 is here: timeline, albums, Smart Search, people, text in photos, private space, editor, collage, duplicate cleaner and the rest. See the [original project](https://github.com/Bn5prS/Photon_Gallery) for its full description.

No ads, no trackers, no accounts.

## Install

Android 12 or newer. A 64-bit phone is needed for Smart Search. APKs are on the [Releases](https://github.com/joeythecoffeeguy/SiftGallery/releases) page once a release is published.

## Build

```bash
git clone https://github.com/joeythecoffeeguy/SiftGallery.git
cd SiftGallery
./gradlew testDebugUnitTest assembleDebug
```

Needs JDK 17 or newer and the Android SDK (platform 37). A release is built by pushing a tag like `v1.0.0`; the workflow signs with the keystore held in the repository secrets `RELEASE_KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`.

## Licence and credit

GPLv3 with the additional terms of the original project; see [LICENSE](LICENSE) and [LICENSES.md](LICENSES.md).

- Photon Gallery © Bn5prS, https://github.com/Bn5prS/Photon_Gallery
- Sift additions © the Sift Gallery contributors, same licence

The name "Photon Gallery", its package name and its icons belong to the original project and are not used to brand this fork.
