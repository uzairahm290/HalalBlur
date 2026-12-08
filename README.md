# HalalBlur

Android prototype that blurs people of a chosen gender anywhere on the phone screen. It captures the screen with the standard screen-recording permission, runs person detection, face detection and gender classification on the device, and draws a mosaic over the selected people in an overlay above every app. No frame leaves the phone.

FYP F26-108, FAST-NUCES Lahore. Advisor: Ms. Sarah Abid Khan. Team: Hassan Ali, Humbal Hassan, Uzair Ahmed.

## Build and install

Requirements: Android Studio (its bundled JDK 21 is enough) and Android SDK platform 36.1.

```bash
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest      # runs the real ONNX models on the desktop JVM
```

Or open the folder in Android Studio and press Run. The phone must run Android 11 (API 30) or newer.

## Using the app

1. Choose who to blur: **Women**, **Men** or **Everyone**.
2. Under **Setup**, allow **Display over other apps**.
3. Recommended: turn on **Full-strength blur** in Accessibility settings. On Android 13 and newer, a sideloaded app's accessibility switch is greyed out at first. Open App info, tap the three-dot menu, choose **Allow restricted settings**, then try again.
4. Tap **Start blurring** and choose **Entire screen** in the screen-sharing dialog.
5. Stop from the app or from the notification.

**Strictness** sets how sure the app must be before acting. Relaxed blurs less, and Strict blurs more, including some things that aren't people. **Blur strength** is a slider from light to heavy. Even the light end averages each person down to 16 pixels across their short side, which hides faces. **Explicit content** is **Standard** by default. Anyone showing exposed intimate parts is always blurred, whatever the gender setting. **Strict** also covers covered intimate areas, exposed bellies and bare chests, and **Off** disables the check. **Blur style** is a smooth **Blur** by default, with **Mosaic** and **Solid** as alternatives. **Blur shape** chooses between **Body outline**, which blurs the person's silhouette so nearby text and background stay visible, and **Box**. **Blur when unsure** is on by default. It keeps a person blurred until their face has been seen and classified with confidence, so a person facing away is hidden rather than shown. Turn on **Show detection boxes** to see each tracked person, their predicted gender and male probability. Red boxes are blurred and green boxes are not.

## How it works

```
MediaProjection (full resolution)
  -> ScreenSampler: read 1 pixel per 4x4 block (3x3 on "Accuracy")
  -> PersonDetector: EfficientDet-Lite0 on the GPU, whole screen plus square tiles   } in parallel
  -> FaceGenderAnalyzer: SCRFD-500M faces, then GenderAge on each face (CPU)         }
  -> SubjectFusion: attach each face to the body that contains it
  -> Tracker: ByteTrack-style IoU tracking with velocity and per-track gender evidence
  -> PersonSegmenter + BodyMask: body outline per blurred person, cached per track
  -> BlurPipeline: blur decision and mosaic colours per person
  -> BlurOverlayView: mosaic drawn above all apps, clipped to the outline
```

**Seeing through our own blur.** Screen capture records our overlay too, so a naive design only sees its own mosaic on the next frame and loses the person. That makes the blur flicker or go stale. HalalBlur leaves one pixel per 4x4 block transparent inside the mosaic, on exactly the grid the sampler reads. The analyser therefore always sees the real content at quarter resolution, which is the resolution it uses anyway. For the viewer, 1 pixel in 16 is not enough to make anything out. The unit test `groupPhotoPointSampledLikeTheScreenGrid` checks that faces and genders survive this sampling.

**Stable blur.** Each person is a track. Gender readings from the frames where their face is visible are kept as a running average that favours the newest, so repeating the same guess does not make it more certain. Someone is left unblurred only after at least two readings, and is blurred again only when the average falls clearly below that bar. A person who turns away keeps their average. Between analysed frames, the overlay moves each box along its measured velocity, so blur follows scrolling instead of lagging behind it.

**Tall screens, square model.** The body detector takes a square input, so a whole portrait screen gets squeezed and people shrink. The detector also runs on overlapping square tiles down the screen. Balanced cycles through one tile per frame, and the tracker keeps people alive for a full tile cycle.

**Semantic blur.** For each blurred person, the selfie segmenter traces the body inside their box, padded to a square so it is not squashed. The mask gets a 7% safety margin, the head is always covered when a face was found, and the whole box is blurred if the outline covers less than 40% of it. Outlines cost about 88 ms per person on a Galaxy A51, so each one is reused for up to half a second and at most two are recomputed per frame.

**Explicit content.** NudeNet's small detector runs on its own thread on the latest frame, as often as it can finish. A hit inside a tracked person marks that person explicit, and they stay blurred while tracked. A hit with no person around it, such as a close-up, blurs the region itself with a margin. Hits expire after 1.5 seconds or at a scene change. HalalBlur feeds the model RGB images shaped like the frame, which finds more than the official package's BGR square input (see below).

**Scene changes.** When the screen's colour mix changes sharply, for example on swiping to the next video, all tracked people are forgotten so old blur disappears at once. In a test on COCO photos, this caught 94% of video switches and never fired on a simulated scroll.

**No network access.** The app removes the internet permission that MediaPipe's library would add, so it cannot send screen content anywhere.

**Overlay modes.** Since Android 12, a normal app overlay must be at most 80% opaque, or the system blocks touches to the app underneath. An accessibility overlay has no such limit. The accessibility service in this app only hosts the overlay. It does not read screen content or events.

## Models

| Task | Model | File | Source |
|---|---|---|---|
| Body detection (GPU) | EfficientDet-Lite0 float16 | `efficientdet_lite0_float16.tflite` | Google MediaPipe model zoo |
| Body detection (CPU fallback) | EfficientDet-Lite0 int8 | `efficientdet_lite0_int8.tflite` | Google MediaPipe model zoo |
| Body outline | Selfie segmenter 256x256 | `selfie_segmenter.tflite` | Google MediaPipe model zoo |
| Face detection | SCRFD-500M | `det_500m.onnx` | InsightFace `buffalo_s` |
| Gender | GenderAge (MobileNet, 96x96) | `genderage.onnx` | InsightFace `buffalo_s` |
| Explicit content | NudeNet v3 320n (YOLOv8n, 18 classes) | `nudenet_320n.onnx` | `nudenet` 3.4.2 Python package |

The InsightFace models are licensed for non-commercial research use only. NudeNet's GitHub repository is AGPL-3.0, while its Python package says MIT. Both fit an FYP, but they must be cleared before any commercial release.

## Measured results

Coverage was measured on 586 people in 150 COCO val2017 photos, placed on a simulated 1080x2400 screen as feed posts and full-screen videos, then sampled exactly like the app. "Missed" means less than 10% of the person ended up blurred.

The test also uses 150 COCO photos with no people, to count false blurs. "Face seen, body unknown" counts people whose face was detected but whose body was still blurred as unknown gender. In Women mode, those are men who get blurred by mistake.

| Body detection setup | People missed | False blurs per screen, no people | Face seen, body unknown |
|---|---|---|---|
| First version: whole screen, new tracks at 0.45 | 19.8% | 0.02 | 1.1% |
| Tiles, new tracks at 0.25 (briefly shipped, reverted) | 3.2% | 0.25 | 45% |
| Shipped: tiles with stricter tile threshold, faceless boxes joined to faces | 8.5% | 0.04 | 1.4% |

The **Strictness** setting moves these thresholds. It also sets how sure the gender model must be before someone is left unblurred: 88% on Relaxed, 95% on Balanced and 98% on Strict.

| Strictness | New person / tile threshold | People missed | False blurs per screen, no people |
|---|---|---|---|
| Relaxed | 0.55 / 0.70 | 10.8% | 0.03 |
| Balanced (default) | 0.45 / 0.60 | 8.5% | 0.04 |
| Strict | 0.35 / 0.50 | 5.8% | 0.10 |

The shipped setup starts new tracks at 0.45 and accepts tile-only detections at 0.6. Boxes that overlap by half are merged. A faceless box that overlaps a person with a known face by 30% joins that person.

Explicit-content detection was checked without explicit test images:

| Check | Result |
|---|---|
| Kotlin port vs official package (fed the same BGR input) | identical on 62 of 62 photos |
| Faces found as a proxy for channel order: RGB vs official BGR | 234 vs 191 of 309 |
| Faces found in phone-shaped frames: 224x480 vs official 320x320 square | 78% vs 52%, same cost |
| Ordinary COCO phone frames falsely triggering Standard (0.45) / Strict (0.35) | 1.0% / 5.2% |

How much explicit content each setting misses has not been measured, because that needs a labelled explicit test set.

Outline masks were scored against COCO's hand-drawn person outlines on 320 people:

| Shape | Person pixels hidden | Background also blurred |
|---|---|---|
| Box | 100% | 66% |
| Body outline (shipped settings) | about 99% | about 46% |

Speed on a Samsung Galaxy A51 (Android 13), Balanced preset:

| Version | Analysed frames per second |
|---|---|
| Everything on CPU, all tiles each frame | 0.6 |
| Body detector on GPU, one tile per frame, cached outlines | 2.3 to 3.9 |

Model timings on that phone came from the debug benchmark below: EfficientDet-Lite0 214 ms on CPU and 105 ms on GPU per square input, faces and gender 170 ms, outline 88 ms per person.

Debug builds include that benchmark. Run it and read the results with:

```bash
adb shell am broadcast -n com.wrenchtopia.halalblur/com.halalblur.app.debug.BenchmarkReceiver
adb logcat -s HalalBlurBench
```

While blurring, timings are logged every second under `HalalBlurStats`.

## Performance presets

| Preset | Sample grid | Body detector input per frame | Face input cap |
|---|---|---|---|
| Battery | 1 in 4x4 | whole screen, at most 4 checks a second | 480 px |
| Balanced | 1 in 4x4 | whole screen plus one tile, cycling | 640 px |
| Accuracy | 1 in 3x3 | whole screen plus every tile | 800 px |

## Known limitations

- **Gender comes from faces only.** A person whose face is never visible stays "unknown". With **Blur when unsure** on, they are blurred in every mode. Training a full-body gender classifier, for example on PA-100K, is the planned next step and would plug into `SubjectFusion`.
- **Outlines are approximate.** The safety margin and the box fallback mean some background around a person is still blurred.
- **The GPU path has MediaPipe limits.** Its object detector aborts if given a class filter, so the filter is applied in our code. The segmenter's GPU path aborted on the test phone, so outlines run on the CPU.
- **Protected apps cannot be analysed.** Apps that block screenshots, such as banking apps and some video apps, appear black to screen capture.
- **Tested on one phone.** Only the Galaxy A51 has been measured so far. Low-end and high-end devices still need testing.
