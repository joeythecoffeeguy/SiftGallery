<p align="center"><img src="art/icon.png" width="120" alt="Sift Gallery icon"></p>

# Sift Gallery

A photo and video gallery for Android that can find adult and sexually suggestive content on your phone, sort it into folders, and let you delete a whole folder in one go. Everything runs on the phone. Nothing is uploaded.

> **Unofficial fork.** Sift Gallery is built on [Photon Gallery](https://github.com/Bn5prS/Photon_Gallery) by **Bn5prS**. It is not made, supported or endorsed by the Photon Gallery project. The gallery itself is their work; this fork adds the Sift tool and changes the name, package and icon, as the original licence asks.

## What Sift does

Open **Collections → Tools → Sift**.

1. **Scan.** Sift looks at every photo and at several frames of every video.
2. **Review.** Results come in two groups, shown blurred until you tap the eye:
   - **Explicit**: nudity and sexual acts
   - **Suggestive**: lingerie, swimwear, revealing poses
   Tap anything Sift got wrong and press **Not this**.
3. **Move to folder.** Each group goes into its own album, `Pictures/Sift Explicit` and `Pictures/Sift Suggestive`. A switch hides both albums from the main timeline.
4. **Delete the folder** when you are ready. This deletes everything in it for good, after one confirmation.

Sift only labels. It never moves or deletes anything by itself.

## How the detection works

Sift runs every photo through two models that were trained for this job. Both run on the phone.

| Model | What it does | Size | Where it comes from |
|---|---|---|---|
| **NudeNet 320n** | Finds exposed body parts in the picture (breasts, genitals, buttocks, anus) | 12 MB, inside the app | [notAI-tech/NudeNet](https://github.com/notAI-tech/NudeNet) |
| **NSFW image detector** (ViT, 5 classes: drawings, hentai, neutral, porn, sexy) | Judges the picture as a whole | 87 MB, downloaded once, then offline | [onnx-community/nsfw-image-detector-ONNX](https://huggingface.co/onnx-community/nsfw-image-detector-ONNX), the ONNX build of [LukeJacob2023/nsfw-image-detector](https://huggingface.co/LukeJacob2023/nsfw-image-detector) |

How the two answers are put together:

- **Explicit**: the detector sees an exposed private part, or the classifier says "hentai", or the classifier says "porn" and the detector also sees bare skin.
- **Suggestive**: the classifier says "sexy", or it says "porn" while the detector sees no bare skin at all.
- Everything else is left alone.

The rules are in [`SiftClassifier.kt`](app/src/main/java/com/inferno/gallery/sift/SiftClassifier.kt), the model code in [`SiftModels.kt`](app/src/main/java/com/inferno/gallery/sift/SiftModels.kt). Three settings (Relaxed, Balanced, Strict) change how sure it must be. The download is checked against a fixed SHA-256 before it is used.

Smart Search's model is not used for Sift any more, and Sift does not need Smart Search to be set up.

### How good is it

- The classifier's author reports 93% accuracy on their own test set. We did not repeat that measurement.
- Our own check, on a computer with the same model files: 60 ordinary photos (landscapes, cities, objects, portraits, weddings, families). 59 were left alone. One wedding close-up of a clothed couple was called "porn" by the classifier; because the detector saw no bare skin it lands in Suggestive, not Explicit.
- Classical nude statues: the Venus de Milo is flagged as explicit on Balanced, Michelangelo's David only on Strict.
- We have **not** run it on real adult photos ourselves, and the app has not been run on a phone yet.
- Videos are judged by up to six frames, so a short scene can be missed.
- Every photo goes through both models, so the first scan of a big library takes a while.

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
