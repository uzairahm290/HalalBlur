# HalalBlur: implementation record for the FYP report

FYP F26-108, FAST-NUCES Lahore. Advisor: Ms. Sarah Abid Khan. Team: Hassan Ali, Humbal Hassan, Uzair Ahmed.

This document records what was built, why each design choice was made, what was measured and what went wrong along the way. Each section is written so it can be lifted into the matching chapter of the report. All numbers come from measurements made during development. Where something was not measured, the text says so.

---

## 1. Problem and objectives

Social media feeds, short-video apps and browsers show images of people constantly. A user who wants to lower their gaze, as Islamic modesty guidance asks, has no system-wide tool on Android that hides people of a chosen gender while leaving everything else visible. Existing tools either work only inside a web browser or blur every person and image without regard to gender.

HalalBlur is an Android app that watches the phone screen in real time and blurs people of the gender the user selects, in any app, entirely on the device.

Objectives set from the proposal and refined during development:

1. Capture the live screen with Android's standard screen-sharing permission (MediaProjection).
2. Detect every person on screen, including small people in feed posts.
3. Decide each person's gender and blur only the selected group: **Women**, **Men** or **Everyone**.
4. Draw a real blur, not a solid box, over each person, following the body outline rather than a rectangle where possible (semantic blur).
5. Detect explicit content and blur it regardless of the gender setting.
6. Keep latency low enough that blur follows scrolling, and keep false blurs rare.
7. Process everything on the phone. No frame is uploaded, and the app has no internet permission.
8. Give the user control: target gender, strictness, blur strength, blur style, blur shape, explicit-content level and a performance preset.

## 2. Related work and competitor analysis

**HaramBlur** (github.com/alganzory/HaramBlur) is the closest existing project and was treated as the competitor. It offers gender-selective blurring with blur strength and strictness controls. HalalBlur matches those two controls and adds the features below. (Check the HaramBlur column against its current release before putting it in the report, since it may have changed.)

| Feature | HalalBlur |
|---|---|
| Works in every app, not one browser | Yes. It uses screen capture plus an overlay above all apps |
| Gender selection | Women, Men, Everyone |
| Body-outline (semantic) blur | Yes. Selfie segmenter, with a box fallback |
| Explicit content detection | NudeNet, three levels: Off, Standard, Strict |
| Blur strength and strictness | Both, as in HaramBlur |
| Tracking between frames | ByteTrack-style tracker with velocity, plus gender evidence that builds up over several frames |
| Scene-change reset | Old blur clears at once when a video is swiped |
| Fully offline | Internet permission removed from the manifest |

**BlurShield** (github.com/HumbalH/blurapp) is an earlier prototype by a team member. It uses the same capture-and-overlay idea with MediaPipe EfficientDet-Lite0 and a face fallback, but it blurs every detected person with a mosaic. It has no gender or NSFW classification, no body outline and no tracking of gender over time. HalalBlur was written as a new codebase. The BlurShield repository was compared but not modified.

## 3. System overview

```
MediaProjection screen capture (full resolution, RGBA)
  -> ScreenSampler: reads 1 pixel per 4x4 block (3x3 on the Accuracy preset)
  -> SceneCut: colour-histogram check; on a cut, forget all people
  -> PersonDetector: EfficientDet-Lite0 on the GPU (whole screen + square tiles)   } in parallel
  -> FaceGenderAnalyzer: SCRFD-500M face detector, then gender model on CPU        }
  -> NsfwDetector: NudeNet 320n on its own thread (asynchronous)
  -> SubjectFusion: attach each face to the body containing it
  -> Tracker: ByteTrack-style matching, velocity, per-person gender evidence
  -> BlurPolicy: decide who is blurred (target, strictness, explicit flag)
  -> PersonSegmenter + BodyMask: body outline per blurred person (cached 500 ms)
  -> BlurPipeline: build blurred image + mask for each region
  -> BlurOverlayView: draw above all apps, touches pass through
```

### 3.1 Technology stack

| Layer | Choice |
|---|---|
| Language | Kotlin |
| UI | Jetpack Compose, Material 3, custom palette |
| Build | Gradle 9.8, Android Gradle Plugin 9.2.1, Kotlin Compose plugin 2.4.20 |
| SDK | minSdk 30 (Android 11), targetSdk 36 |
| ML runtimes | ONNX Runtime 1.23.2 (Android), MediaPipe Tasks Vision 0.10.35 |
| Tests | JUnit 4 on the desktop JVM, running the same ONNX models |
| Offline tools | Python with PyTorch 2.2.2, ONNX Runtime, OpenCV, MediaPipe, NudeNet 3.4.2 |

Code size: about 3,500 lines of Kotlin in the app, plus about 460 lines of tests and the debug benchmark.

### 3.2 Source layout

| Package / file | Responsibility |
|---|---|
| `MainActivity.kt` | Shows onboarding or home, requests screen-capture consent and the notification permission |
| `settings/Settings.kt` | All user settings and presets, stored in SharedPreferences and exposed as a StateFlow |
| `capture/CaptureService.kt` | Foreground service that owns the MediaProjection, VirtualDisplay and analysis loop; handles rotation; logs stats |
| `capture/ScreenSampler.kt` | Reads only the sampled pixels from the captured frame |
| `capture/BlurPipeline.kt` | Runs the models for each frame and produces the regions to draw |
| `capture/PipelineStatus.kt` | Live timings shown in the app's diagnostics |
| `ml/PersonDetector.kt` | EfficientDet-Lite0 with GPU/CPU fallback and tiling |
| `ml/FaceGenderAnalyzer.kt` | SCRFD face detection and batched gender classification |
| `ml/PersonSegmenter.kt`, `ml/BodyMask.kt` | Body outline: segmentation, thresholding, safety margin, head inclusion |
| `ml/NsfwDetector.kt` | Kotlin port of NudeNet pre- and post-processing |
| `ml/Types.kt` | Box, Face, Detection types, NMS, containment merge |
| `track/SubjectFusion.kt` | Links faces to bodies, joins partial boxes |
| `track/Tracker.kt` | Multi-person tracker with gender evidence |
| `track/BlurPolicy.kt` | The blur decision rule |
| `track/SceneCut.kt` | Detects video switches |
| `overlay/BlurOverlayView.kt` | Draws blur, mosaic or solid fill, masked to outlines |
| `overlay/OverlayController.kt`, `overlay/BlurAccessibilityService.kt` | Hosts the overlay as a normal app overlay or as an accessibility overlay |
| `ui/OnboardingScreen.kt`, `ui/HomeScreen.kt`, `ui/Theme.kt` | User interface |
| `src/debug/.../BenchmarkReceiver.kt` | On-device model benchmark (debug builds only) |

## 4. Detailed design and implementation

### 4.1 Screen capture

The app requests screen-sharing consent through `MediaProjectionManager`. On Android 14 and newer it uses `createConfigForDefaultDisplay()`, so the user is offered only "Entire screen", because a single-app share would miss other apps. A foreground service of type `mediaProjection` owns the projection, as Android 14 requires, and shows a persistent notification with a Stop action.

Frames are rendered into a `VirtualDisplay` backed by an `ImageReader` in RGBA_8888 at full screen resolution. On rotation the service calls `VirtualDisplay.resize` and swaps in a new surface, so capture continues without asking for consent again.

### 4.2 Seeing through our own blur (hole sampling)

Screen capture also records the app's own overlay. A naive design therefore sees its own blur on the next frame, loses the person, removes the blur, then finds the person again. The result is flicker.

HalalBlur solves this by leaving exactly one pixel transparent in every 4×4 block of the overlay. It does this with a `BitmapShader` tile drawn in `DST_OUT` mode, aligned to screen coordinates. `ScreenSampler` reads exactly those pixels. The models always see the real content at quarter resolution, which is about the resolution they use anyway. To a viewer, one clear pixel in sixteen does not reveal anything. The Accuracy preset uses a 3×3 grid for more detail.

The unit test `groupPhotoPointSampledLikeTheScreenGrid` checks that faces and genders are still recognised from point-sampled frames.

### 4.3 Person detection

**Model.** MediaPipe EfficientDet-Lite0. The float16 version runs on the GPU delegate, with the int8 version on the CPU as a fallback if the GPU fails to start.

**Problem: tall screens.** The detector takes a square input. A 1080×2400 portrait screen squashed into a square makes people tiny, so many were missed.

**Solution: tiling.** Besides the whole screen, the detector also runs on square tiles laid down the long axis with 25% overlap. To save time, the Balanced preset runs one tile per frame in round-robin order, and the tracker keeps people alive for a full tile cycle. Accuracy runs every tile on every frame, and Battery runs no tiles.

**Post-processing.** Non-maximum suppression, then `mergeContained`, which merges boxes where one contains at least half of the other. Tiles cut people into partial boxes, and this step joins them. Detections from tiles must score at least 0.6, against 0.25 for the whole screen, because tiles produced most false positives.

**GPU workaround.** Passing a category allowlist ("person") to MediaPipe on the GPU made it abort in native code, so the person filter is applied in Kotlin instead.

### 4.4 Face detection and gender classification

**Face detector:** SCRFD-500M (InsightFace `buffalo_s`) on ONNX Runtime. The screen is resized to a cap set by the preset (480, 640 or 800 px on the long side), and the outputs at three strides are decoded into boxes and five landmarks.

**Gender classifier:** InsightFace GenderAge, which takes a 96×96 RGB input with values 0–255. Each face crop is a square 1.5 times the face's larger side, resampled bilinearly. All faces in a frame go to the model as one batch. The classifier outputs female and male scores. The app uses their difference as the male log-odds.

The analyser also accepts a model with a single male-logit output. This was added so the team's own trained model (section 7) can be dropped in without code changes.

Face detection and gender run on a CPU thread at the same time as body detection runs on the GPU, so their time does not add up.

**Crash fix.** ONNX Runtime's XNNPACK execution provider aborted inside `createSession` on the Galaxy A51, which closed the app as soon as Start was pressed. XNNPACK was removed and ORT was pinned to 1.23.2. Plain CPU execution is stable.

### 4.5 Linking faces to bodies (SubjectFusion)

Gender comes from a face but blur covers the whole body, so each face must be linked to the body box that contains it. A face with no body becomes a head-and-shoulders region of its own.

When tiles were added, a person was often detected as a full-body box plus a partial box without a face. The faceless box had unknown gender and stayed blurred, so in Women mode men were partly blurred. The fix, `absorbFaceless`, joins a faceless box into a person with a known face when they overlap by at least 30%. This cut "face seen, body unknown" cases from 45% to 1.4% (section 6.1).

### 4.6 Tracking

`Tracker` is a ByteTrack-style multi-object tracker:

- **Two-stage matching.** High-confidence detections are matched first by IoU of at least 0.25. Low-confidence detections, down to 0.25, can only continue an existing track (IoU at least 0.45). Only detections at or above the strictness level's "new person" threshold can start a new track.
- **Constant-velocity prediction.** Each track stores its velocity. Between analysed frames, the overlay moves each box along it, so blur follows a scroll instead of lagging behind.
- **Coasting.** A track that is not seen survives for a short time (600 ms, longer when tiles are cycling), so blur does not blink off for one missed frame.
- **Gender evidence.** Each track keeps an exponential moving average of male log-odds (smoothing 0.4) and a count of face readings. A person who turns away keeps their earlier label.

### 4.7 Blur decision (BlurPolicy)

The decision was moved into its own small object so it can be unit-tested:

1. If the person was flagged explicit by NudeNet and explicit detection is on, always blur.
2. If the target is Everyone, always blur.
3. Otherwise, a person is cleared (unblurred) only when the averaged score in the safe direction is at least the strictness threshold (`unblurAt`), **and** their face has been read at least twice. Once cleared, they stay clear unless the score falls 1.5 below the threshold (hysteresis), so one bad frame does not make blur flicker.
4. A person not yet cleared is blurred if **Blur when unsure** is on, or if they are confidently the target gender.

The rule is asymmetric on purpose. In Women mode, leaving a woman unblurred is the costly error, so the app needs strong, repeated evidence before unblurring, and only weak evidence to keep blurring.

Strictness thresholds (log-odds, with the equivalent probability):

| Strictness | Unblur threshold | New-person score | Tile score |
|---|---|---|---|
| Relaxed | 2.0 (88%) | 0.55 | 0.70 |
| Balanced (default) | 3.0 (95%) | 0.45 | 0.60 |
| Strict | 4.0 (98%) | 0.35 | 0.50 |

### 4.8 Semantic (body-outline) blur

For each blurred person, the MediaPipe selfie segmenter (256×256, on the CPU) runs on that person's box, padded to a square so the body is not squashed. `BodyMask` then:

- thresholds the mask at 0.2, which is low on purpose so limbs are not cut off;
- dilates it by 7% of the box size as a safety margin;
- always adds the head region when a face was detected;
- falls back to the full box if the outline covers less than 40% of the box, which usually means the segmenter failed.

Each outline costs about 88 ms on the A51. Outlines are therefore cached per track for 500 ms, and at most two are recomputed per frame. The segmenter's GPU path aborted on the test phone, so it stays on the CPU.

### 4.9 Rendering the blur

The first version drew a mosaic. On user feedback ("instead of mosaic do proper blur"), a smooth blur became the default:

1. The person's region is averaged down to a small image whose short side is `16 − 11 × strength` pixels, so the strength slider runs from 16 px (light) to 5 px (heavy). Even the light end hides faces.
2. The small image gets two passes of a 3×3 box blur.
3. It is drawn upscaled with bilinear filtering, which gives a smooth, frosted look.
4. It is clipped to the body outline with `DST_IN`, then the sampling holes are punched.

Mosaic (cell size `16 dp × (0.6 + 0.9 × strength)`) and Solid remain as options.

**Overlay modes.** Since Android 12, a normal app overlay that lets touches through may be at most 80% opaque. An accessibility overlay (`TYPE_ACCESSIBILITY_OVERLAY`) has no such limit. The app supports both. The accessibility service only hosts the overlay and does not read screen content or events. The home screen shows which mode is active ("Full strength" or "80% opacity").

### 4.10 Explicit-content detection

**Model:** NudeNet v3 320n, a YOLOv8n with 18 classes, taken from the `nudenet` 3.4.2 Python package. The direct download link returned an HTML page.

The pre- and post-processing were ported to Kotlin (`NsfwDetector`). Two changes were made after measurement:

- **RGB instead of BGR.** The official package feeds BGR. Using faces as a proxy, because no explicit test images were used, RGB found 234 of 309 reference faces against 191 for BGR.
- **Frame-shaped input.** The model accepts dynamic input sizes, so portrait frames are fed at 224×480 instead of being squashed into 320×320. Faces found rose from 52% to 78% at the same cost.

The detector runs asynchronously on its own thread on the latest frame, at about 250–540 ms per run, so it never slows down person blur. A hit inside a tracked person marks that person explicit for as long as they are tracked. A hit with no person around it, such as a close-up, becomes its own blurred region with a margin. Hits expire after 1.5 s or at a scene cut.

| Mode | Classes | Score threshold |
|---|---|---|
| Off | none | – |
| Standard (default) | exposed genitalia, exposed female breasts, exposed buttocks, exposed anus | 0.45 |
| Strict | Standard, plus covered intimate areas, exposed belly and bare male chest | 0.35 |

The Kotlin port was verified against the official Python package. Fed the same BGR input, it gave identical results on 62 of 62 photos (unit test `matchesPythonReferenceOnGroupPhoto` covers the decoding).

### 4.11 Scene-change detection

When the user swipes to the next short video, the old person's blur should vanish at once. `SceneCut` compares 64-bin colour histograms of consecutive frames. A half-L1 distance above 0.3 clears all tracks, cached outlines and NSFW hits. On COCO photos it caught 94% of simulated video switches and never fired on a simulated scroll.

### 4.12 Performance presets

| Preset | Sample grid | Body detector per frame | Face input cap | Frame limit |
|---|---|---|---|---|
| Battery | 1 in 4×4 | whole screen only | 480 px | at most 4 per second |
| Balanced (default) | 1 in 4×4 | whole screen plus one tile, cycling | 640 px | none |
| Accuracy | 1 in 3×3 | whole screen plus every tile | 800 px | none |

Changing preset, strictness or target resets the pipeline, so old decisions do not carry over.

### 4.13 User interface

The interface was built with Jetpack Compose in a custom paper-and-green palette with a serif title, rather than default Material colours.

**Onboarding** (`OnboardingScreen.kt`) walks a new user through six steps with a progress bar and a skip option:

1. Welcome, with an illustration drawn on a Canvas
2. Choices: who to blur
3. Overlay permission ("Display over other apps")
4. Accessibility service, for full-strength blur, including the Android 13+ "Allow restricted settings" step for sideloaded apps
5. Notifications (Android 13+ only), so the foreground-service notification with its Stop button is visible
6. Ready

**Home screen** (`HomeScreen.kt`) contains:

- the target selector (Women, Men, Everyone);
- a large Start/Stop button;
- strictness (segmented control), explicit content (Off, Standard, Strict) and a blur-strength slider;
- blur style (Blur, Mosaic, Solid), blur shape (Body outline, Box) and "Blur when unsure";
- the performance preset;
- diagnostics: live per-model timings, people and faces found, NSFW timing, whether body detection is on the GPU, and the overlay mode;
- "Show detection boxes", a debug view in which red boxes are blurred and green are not, each labelled with predicted gender, male probability, or "NSFW";
- "Run setup again".

### 4.14 Privacy

MediaPipe's library adds the INTERNET permission to the merged manifest. HalalBlur removes it, and ACCESS_NETWORK_STATE, with `tools:node="remove"`, so the app cannot send screen content anywhere. All inference runs on the device.

### 4.15 APK size

The first build was 210 MB, because native libraries for every CPU type were stored uncompressed. Enabling compressed JNI packaging (`useLegacyPackaging`) and per-ABI APK splits (arm64-v8a, armeabi-v7a, x86_64, plus a universal APK) brought the size down. Model files are kept uncompressed (`noCompress` for `.tflite` and `.onnx`) so they can be memory-mapped.

## 5. Testing

### 5.1 Unit tests

There are 22 JUnit tests. They run on the desktop JVM with the **same ONNX models** as the app, using the desktop ONNX Runtime 1.23.2, the last version with an Intel-Mac build. All 22 pass.

| Class | Tests |
|---|---|
| FaceGenderAnalyzerTest (3) | groupPhotoFullResolution, groupPhotoPointSampledLikeTheScreenGrid, downscaledDetectionInput. The expected values were generated by a Python reference implementation |
| BodyMaskTest (6) | keepsBodyDropsBackgroundWithMargin, fallsBackToBoxWhenMaskIsTooSmall, headIsAlwaysCovered, dilationGrowsBySquareRadius, partialBoxesFromTilesMergeIntoOnePerson, tilesCoverTallScreenWithOverlap |
| NsfwDetectorTest (1) | matchesPythonReferenceOnGroupPhoto |
| TrackerTest (5) | faceIsAttachedToTheBodyThatContainsIt, faceWithoutBodyBecomesHeadRegion, genderIsRememberedWhenFaceDisappears, oneWeakContraryFrameDoesNotFlipGender, lostTrackCoastsThenExpires |
| FusionAbsorbTest (2) | partialBodyBoxJoinsThePersonWhoseFaceWasSeen, separatePeopleStaySeparate |
| StrictnessTest (5) | repeatedWeakReadingDoesNotBecomeCertainty, confidentManIsUnblurredOnlyAfterTwoReadings, stricterSettingNeedsMoreConfidenceToUnblur, unblurredPersonDoesNotFlickerOnOneWeakReading, newPersonThresholdFollowsSetting |

Run them with `./gradlew testDebugUnitTest`.

### 5.2 Offline evaluation in Python

Scripts in `tools/eval/` reproduce the app's pipeline in Python, including sampling, tiling, thresholds, fusion and masks, so that settings could be scored on labelled data before being tried on the phone:

| Script | Purpose |
|---|---|
| `ref.py` | Python reference implementation of SCRFD and GenderAge, used to generate the unit-test expectations |
| `evalcov.py`, `evalfull.py`, `evalfull_head.py` | Coverage and false-blur evaluation on COCO val2017 placed on a simulated 1080×2400 screen |
| `evalseg.py`, `evalseg2.py`, `evalseg3.py` | Body-outline quality against COCO's hand-drawn person masks |
| `evalgender.py` | Gender accuracy on FairFace at phone face size, and the unblur-threshold trade-off |
| `nsfwref.py` | NudeNet reference implementation and RGB/BGR and input-shape comparisons |

These scripts expect the COCO, FairFace and model files in folders next to them (`coco/`, `fairface/`, `models/`). Those folders were in a temporary working directory and are not included in the project.

### 5.3 On-device testing

All phone testing used a **Samsung Galaxy A51 running Android 13**. Debug builds include a `BenchmarkReceiver` that times each model on a fixed image:

```bash
adb shell am broadcast -n com.halalblur.app/.debug.BenchmarkReceiver   # optional: --es only detector|segmenter|faces|nsfw
adb logcat -s HalalBlurBench
```

While the app is blurring, it logs frame rate and per-model timings every second under the `HalalBlurStats` tag. The app was also tested by hand on Instagram, TikTok and YouTube feeds.

## 6. Results

### 6.1 Person coverage and false blurs

The test set was 586 people in 150 COCO val2017 photos, placed on a simulated 1080×2400 screen as feed posts and full-screen videos and sampled exactly as on the phone, plus 150 COCO photos with no people to count false blurs. A person counts as **missed** if less than 10% of them ended up blurred.

| Version | People missed | False blurs per screen (no people) | Face seen, body unknown |
|---|---|---|---|
| First version: whole screen, new tracks at 0.45 | 19.8% | 0.02 | 1.1% |
| Tiles, new tracks at 0.25 (briefly shipped, then reverted) | 3.2% | 0.25 | 45% |
| **Shipped:** tiles, stricter tile threshold, faceless boxes joined to faces | **8.5%** | **0.04** | **1.4%** |

By strictness setting:

| Strictness | People missed | False blurs per screen |
|---|---|---|
| Relaxed | 10.8% | 0.03 |
| Balanced | 8.5% | 0.04 |
| Strict | 5.8% | 0.10 |

The middle row of the first table is a lesson worth putting in the report. Optimising only for recall (3.2% missed) made the app worse in real use. False blurs rose six-fold, and nearly half of the people with a visible face also had an unlabelled partial box. That box was blurred, which is why users saw men blurred in Women mode.

### 6.2 Body outline vs box

This was scored against COCO's hand-drawn outlines on 320 people.

| Shape | Person pixels hidden | Background also blurred |
|---|---|---|
| Box | 100% | 66% |
| Body outline (shipped settings) | about 99% | about 46% |

The outline hides almost all of each person while blurring about 30% less of the surrounding screen.

### 6.3 Gender accuracy

InsightFace GenderAge was measured on FairFace validation faces shrunk to about 60 px, the typical size of a face in a phone feed on the sampling grid. Its accuracy was **about 76%**, far below its accuracy on large faces. The table shows the trade-off for the unblur threshold in Women mode:

| Unblur if male score ≥ | Women left unblurred | Men kept blurred |
|---|---|---|
| 0 (plain argmax) | 39% | – |
| 3 (Balanced) | 13.7% | 29.5% |
| 4 (Strict) | 8.2% | 38.1% |

This result motivated three things: the asymmetric decision rule, the requirement of two face readings before unblurring, and training a custom model (section 7). A real failure case from TikTok, where GenderAge gave a woman a male score of +1.9, is covered by the test `repeatedWeakReadingDoesNotBecomeCertainty`.

NudeNet's FACE_FEMALE and FACE_MALE classes were tried as a second opinion. They were only 48% accurate, biased towards female, and were dropped.

### 6.4 Explicit content

| Check | Result |
|---|---|
| Kotlin port vs official package, same BGR input | identical on 62 of 62 photos |
| Faces found: RGB vs official BGR | 234 vs 191 of 309 |
| Faces found: 224×480 frame-shaped vs 320×320 square | 78% vs 52%, same cost |
| Ordinary COCO phone frames falsely triggering Standard / Strict | 1.0% / 5.2% |

The miss rate on actual explicit content was **not measured**, because that needs a labelled explicit test set. Mention this as a limitation.

### 6.5 Speed on the Galaxy A51

| Version | Analysed frames per second |
|---|---|
| Everything on CPU, all tiles every frame | 0.6 |
| Body detector on GPU, one tile per frame, cached outlines | 2.3 – 3.9 |

| Model | Time per run |
|---|---|
| EfficientDet-Lite0, CPU int8 | 214 ms |
| EfficientDet-Lite0, GPU float16 | 105 ms |
| SCRFD faces + gender | about 170 ms |
| Selfie segmenter, per person | about 88 ms |
| NudeNet 320n (asynchronous) | about 250 – 540 ms |

Between analysed frames, the overlay moves each blur along the tracked velocity, so blur follows scrolling more smoothly than the analysis rate alone suggests.

## 7. Training a custom gender model

Because GenderAge is only about 76% accurate on small faces, the team started training its own classifier specialised for phone-sized faces.

| Item | Setting |
|---|---|
| Dataset | FairFace (CC BY 4.0), balanced across 7 ethnic groups. 86,744 training faces; 3,000 validation faces sampled from the FairFace validation split |
| Model | MobileNetV3-Small, ImageNet-pretrained, with a single-logit head (male log-odds) |
| Input / output | 96×96 RGB, 0–255, matching the app's crop. Normalisation is built into the exported graph. Output `male_logit` [N,1] |
| Augmentation | Simulates screen-sampled faces: random crop shift and scale (detector jitter), horizontal flip, shrinking to 20–96 px then back to 96, Gaussian blur, JPEG quality 30–90, colour jitter |
| Optimiser | AdamW (backbone learning rate 1e-3, head 2e-3, weight decay 1e-4), OneCycle schedule, batch size 128 |
| Planned length | 8 epochs |
| Hardware | Intel Mac CPU, about 18 minutes per epoch |
| Validation | Faces fixed at 48 px, harder than the 60 px used for GenderAge |

**Result so far.** After the first epoch, the model reached **82.6%** validation accuracy on 48 px faces. GenderAge scored about 76% on 60 px faces. The two numbers come from different protocols (fixed centre crop vs SCRFD detection and crop, 48 px vs 60 px, different validation samples), so they are indicative rather than a fair comparison.

**Status.** Training was interrupted during the second epoch, when the development session ended. The epoch-1 checkpoint is saved as `tools/train/gender_small_epoch0.pt`. The training script (`tools/train/train_gender.py`), the comparison script (`tools/train/compare.py`) and the training log are also saved. The model is **not yet in the app**. The app still ships GenderAge, but it already accepts a single-logit model, so swapping one in only needs a file name change in `BlurPipeline`.

To finish:

1. Run the full 8 epochs. On a free Google Colab GPU this should take roughly 15–20 minutes, against about 2.5 hours on the Mac CPU.
2. Run `compare.py`. It puts both models through the app's exact pipeline at 40, 60 and 90 px face sizes, and reports women left unblurred and men kept blurred at thresholds 2, 3 and 4, accuracy by ethnicity, and the TikTok failure screenshot.
3. If the new model wins, export it to ONNX (the script does this), copy it to `app/src/main/assets/`, retune the strictness thresholds from the compare results and re-test on the phone.

Training also fixes a licensing problem. InsightFace models are licensed for non-commercial use only, while a model trained on FairFace (CC BY 4.0) could be used commercially.

## 8. Problems faced and how they were solved

| # | Problem | Cause | Solution |
|---|---|---|---|
| 1 | Gradle sync failed in Android Studio | The installed Studio supports AGP up to 9.2.1 | Downgraded AGP from 9.4.1 to 9.2.1 |
| 2 | Build errors after updating libraries | Compose BOM 1.12 and core-ktx 1.19 require API 37 | Pinned compose-bom 2026.06.01, core 1.18, lifecycle 2.10, activity 1.12.4 |
| 3 | Unit tests failed with UnsatisfiedLinkError | Desktop ONNX Runtime 1.30 has no Intel-Mac binary | Tests use ORT 1.23.2, with the Android artifact excluded from the test classpath |
| 4 | **App closed when Start was pressed** | ORT's XNNPACK provider aborted natively on the A51 | Removed XNNPACK; pinned ORT 1.23.2 |
| 5 | MediaPipe GPU detector aborted | Category allowlist not supported on the GPU path | Filter "person" in Kotlin |
| 6 | EfficientDet-Lite2 int8 failed on the GPU; segmenter GPU aborted | Delegate limitations | Dropped Lite2; segmenter stays on the CPU |
| 7 | 0.6 frames per second | CPU detector plus 5 tiles per frame | GPU detector, round-robin tiles, parallel face thread, cached outlines: 2.3–3.9 fps |
| 8 | Blur flickered or went stale | The capture recorded the app's own blur | Hole sampling (4.2) |
| 9 | Small people missed on tall screens | Square model input squashed portrait frames | Overlapping square tiles (4.3) |
| 10 | **"Blurs things that don't need blurring", men blurred in Women mode** | Low tile thresholds and unlinked partial boxes | Stricter tile threshold, faceless-box absorption: 0.25 → 0.04 false blurs, 45% → 1.4% unknown |
| 11 | Blur did not clear when the video changed | Tracks coasted into the new video | Scene-cut detector (4.11) |
| 12 | Some women unblurred; detections in wrong places | GenderAge weak on small faces; single readings trusted | Averaged evidence, two-reading rule, asymmetric hysteresis, strictness levels; custom model training started |
| 13 | NudeNet download returned HTML | Hosting link changed | Took the model from the pip package |
| 14 | APK was 210 MB | Uncompressed native libraries for all ABIs | Compressed JNI and ABI splits |
| 15 | Accessibility switch greyed out on Android 13+ | Restricted settings for sideloaded apps | Onboarding explains "Allow restricted settings" |
| 16 | Accessibility service turned off after reinstall | Android disables it on reinstall | User re-enables it; onboarding can be run again |
| 17 | Python build lacked lzma, so torchvision failed to import | Interpreter built without lzma | Stub module in the training script |
| 18 | Test interference on the phone | HaramBlur's overlay was also active | Pause HaramBlur while testing HalalBlur |

## 9. Limitations

- **Gender depends on faces.** Someone whose face is never visible stays unknown. With "Blur when unsure" on, they are blurred in every mode.
- **Small-face gender accuracy is about 76%** with the current model. Some women can be unblurred, and some men stay blurred. Strictness trades one error for the other.
- **About 8.5% of people are missed** on the Balanced setting, mostly very small or heavily occluded people.
- **Frame rate is 2–4 analyses per second** on a mid-range phone. Very fast scrolling can briefly show content before it is blurred.
- **Explicit-content recall is unmeasured.**
- **Apps that block screenshots** (FLAG_SECURE: banking and some video apps) appear black to capture and cannot be analysed.
- **Tested on one phone**, the Galaxy A51.
- **Licences.** The InsightFace models are non-commercial. NudeNet's GitHub repository says AGPL-3.0 while its pip package says MIT. Both are fine for an FYP, but must be cleared before any release.

## 10. Future work

1. Finish training the gender model and swap it in (section 7).
2. Fine-tune on screenshots collected from real feeds, especially the failure cases.
3. Add a full-body gender classifier (for example trained on PA-100K) so people facing away can be classified. It would plug into `SubjectFusion`.
4. Build a labelled explicit-content test set and measure NudeNet's recall at each setting.
5. Test on more devices, from low-end to flagship, and use NNAPI or the GPU for the face models where stable.
6. Add per-app rules (for example, pause in a chosen app) and a scheduled on/off.
7. Run a user study on perceived accuracy and battery impact.

## 11. How to build and run

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest
```

Or open the folder in Android Studio and press Run. This needs Android 11 or newer and SDK platform 36.1.

## 12. Models and datasets used

| Purpose | Model | Source | Licence |
|---|---|---|---|
| Person detection | EfficientDet-Lite0 (float16 GPU, int8 CPU) | Google MediaPipe | Apache 2.0 |
| Body outline | Selfie segmenter 256×256 | Google MediaPipe | Apache 2.0 |
| Face detection | SCRFD-500M | InsightFace buffalo_s | Non-commercial |
| Gender | GenderAge 96×96 | InsightFace buffalo_s | Non-commercial |
| Explicit content | NudeNet v3 320n | nudenet 3.4.2 | AGPL-3.0 (repository) / MIT (package) |
| Custom gender (in training) | MobileNetV3-Small | Trained by the team on FairFace | Own |

| Dataset | Used for | Licence |
|---|---|---|
| COCO val2017 | Person coverage, false blurs, outline quality, scene cuts, NSFW false triggers | CC BY 4.0 |
| FairFace | Gender evaluation and training | CC BY 4.0 |
