<p align="center"><img src="docs/icon.png" width="120" alt="Sift Gallery icon"></p>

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

Sift uses the model the gallery already has for Smart Search (MobileCLIP2, about 400 MB, downloaded once, then offline). It compares each picture with short written descriptions of three kinds (explicit, suggestive, ordinary) and picks the closest. Photos that Smart Search already indexed are not read again, so a second scan is quick.

The descriptions and the maths are in [`SiftClassifier.kt`](app/src/main/java/com/inferno/gallery/sift/SiftClassifier.kt). Three settings (Relaxed, Balanced, Strict) change how sure it must be.

### How good is it

Be careful with it. This is a general picture model, not one trained for this job.

- Checked against the real model with 60 ordinary photos (landscapes, cities, objects, portraits, weddings, families): none were flagged on Balanced.
- Classical nude statues were flagged as explicit, which is what the descriptions ask for.
- It has **not** been measured on a large set of real adult photos, so the share it misses is unknown.
- Videos are judged by a few frames, so a short scene can be missed.

Always review before deleting.

## Everything else

All of Photon Gallery 4.4.4 is here: timeline, albums, Smart Search, people, text in photos, private space, editor, collage, duplicate cleaner and the rest. See the [original project](https://github.com/Bn5prS/Photon_Gallery) for its full description.

No ads, no trackers, no accounts.

## Install

Android 12 or newer. A 64-bit phone is needed for Sift and Smart Search. APKs are on the [Releases](https://github.com/joeythecoffeeguy/SiftGallery/releases) page once a release is published.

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
