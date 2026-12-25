# How Triptych picks photos offline

The standard app defaults to local selection. Settings offers optional API review. For a separate app without network access, build with `-PofflineOnly` to install `info.rowesk.triptych.offline`. Its manifest removes Android’s INTERNET permission after library merging. The selection screen has no key entry or paid action. The app can read local photos, choose and swap highlights, and save copies without connectivity. A separate cloud gallery provider may require connectivity to supply an original.

## Models

- Google ML Kit face detection 16.1.7 estimates smiles and open eyes on sufficiently large frontal faces. Unknown scores are neutral. A smile softens the blink penalty. Face sharpness uses local contrast inside the face box.
- Google ML Kit image labelling 17.0.9 describes broad subjects. Classifications are approximate. A painted face can look real and distant people can disappear.
- Google LiteRT 1.4.1 runs the [MediaPipe MobileNet V3 Small image embedder, float32 v1](https://storage.googleapis.com/mediapipe-models/image_embedder/mobilenet_v3_small/float32/1/mobilenet_v3_small.tflite). The unmodified 224 × 224 RGB model ships as [scene.tflite](../app/src/main/assets/scene.tflite), SHA-256 `bbbb4c51a55a53905af1daec995ca1aae355046f8839bb8c9f5ce9271394bc40`. Its metadata credits MediaPipe under [Apache 2.0](../app/src/main/assets/scene-license.txt).

Triptych reads approved previews one at a time. It caches successful measurements in the current import by preview digest so cancelled runs can reuse them. Completing or discarding the import clears the cache. If model analysis fails, Triptych uses the previous picker and shows a notice. The user can still edit the album.

The picker keeps pins, removes exact duplicates and scores the remaining photos using light, detail, resolution and faces. It favours an establishing view and a closing view for multi-day albums of at least eight pictures. Each selection updates the best visual match for each remaining photo. The score penalises repeated subjects, crowded dates and similar shots. The picker measures clipped highlights and shadows, tonal range, the concentration of detail, its position and busy edges. These signals adjust ranking without excluding an image by themselves. A high-contrast object can attract the score even when it is not the subject.

Story order keeps dates and outings in sequence. A new day or a gap over 90 minutes between picks starts an outing. In windows of up to six frames the picker searches for an order that mixes places, people and details. It discounts repeated subjects, abrupt colour changes and large shifts from the original order. It also favours replacements that avoid repeating an adjacent shot. These rules cannot tell which moment matters most to you. Pins and date order remain available.

Each unselected photo can belong to just one pick. Weak matches leave empty slots. Up to six alternatives appear per pick.

The existing shortlist still runs before the models. For trips over 200 photos, choose **Include all eligible photos** to consider the remaining candidates. The 5,000-photo maximum has not been performance-tested with these models.

## Story edit check

On 25 December 2026 the Android 15 ARM64 emulator ran the standard build in airplane mode with Wi-Fi and mobile data disabled. The 81-photo Amalfi fixture yielded 20 picks across 18 take groups and 22 swaps. The 200-photo Italy fixture yielded 20 picks across 18 research labels and 51 swaps. Eight Amalfi picks and seven Italy picks differed from the previous offline selection. The fixture runs took 5.2 and 7.1 seconds including preparation, excluding Gallery import and saving. These are development runs on familiar fixtures. A scene count cannot tell us which edit a person prefers.

## Earlier benchmark at `4f237ba`

An Android 15 ARM64 AOSP emulator ran in airplane mode with Wi-Fi and mobile data disabled. The test checks that Android denies INTERNET. Each engine picked 20 from the same inputs. The original and experimental pickers used the same Android measurements. Terra results were recorded previously using different review prompts and input ordering. No requests were made for this comparison.

| Trip | Picker | Scene groups | Alternatives | Same group as pick | Exact Terra picks |
|---|---|---:|---:|---:|---:|
| Amalfi, 81 | Original | 16 | 0 | n/a | 3 |
| | Offline ML | 18 | 28 | 28 | 2 |
| | Recorded Terra | 19 | 55 | 55 | 20 |
| Italy, 200 | Original | 18 | 0 | n/a | 3 |
| | Offline ML | 18 | 42 | 40 | 3 |
| | Recorded Terra | 20 | 48 | 45 | 20 |

For both trips, 15 of 20 offline picks had at least one replacement. Group counts use the original generated take groups for Amalfi and the earlier research labels for Italy. These are rough measures of variety and relevance. Exact agreement measures preference overlap, not quality. These trips informed tuning, so neither is a blind evaluation.

The emulator took 4.66 and 7.36 seconds respectively for fixture preparation, analysis and ranking. The per-image model stage took 2.87 and 6.37 seconds. Those times exclude picking from Gallery, copying full-size originals and saving. They do not predict Samsung speed, thermal behaviour or battery cost.

## Reproduction

Use the build instructions in the README. Run `OfflineBenchmarkTest.bundledModelsAndAlbum` on an isolated emulator. It uses the 81 bundled test photos and writes `cache/offline-81.json` inside the debug app. For the optional private dataset, provide `cache/benchmark/1.jpg` through `200.jpg` and a `days` file with one day index per line in numerical image order. Pass `-e italy yes` to the instrumentation runner. The test reports filenames and indices only for these test fixtures. Neither private research photos nor prior model results are distributed here.

## Earlier checks at `4f237ba`

All 54 JVM tests and 24 Android instrumentation tests passed. The latter run used the debug APK and covered exclusion, selecting, swapping, saving and exporting. Lint reported zero errors and 12 warnings about dependency versions, ARM64-only packaging and a Kotlin extension suggestion. The optimised ARM64 APK was signed locally with the Android debug certificate. On the same disconnected emulator, it selected and saved nine of nine local JPEGs. This is an experimental build. No physical phone was tested.
