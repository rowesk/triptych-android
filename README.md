<p align="center">
  <a href="https://rowesk.info/triptych-film.mp4"><img src="docs/cover.webp" width="100%" alt="Triptych for Android. Watch the 20-second film about choosing and sharing your holiday photos."></a>
</p>

<p align="center">
  <strong><a href="https://github.com/rowesk/triptych-android/releases/latest/download/Triptych-arm64.apk">Download Triptych 0.9.0 for Android · 25 MB</a></strong>
  &nbsp; · &nbsp; <a href="https://github.com/rowesk/triptych-android/releases/latest">Release notes</a>
  &nbsp; · &nbsp; <a href="https://rowesk.info/triptych">Try the demo</a>
  &nbsp; · &nbsp; <a href="docs/PRIVACY.md">Privacy</a>
</p>

<p align="center"><sub>Android 10 or newer &nbsp; · &nbsp; ARM64 &nbsp; · &nbsp; Works offline &nbsp; · &nbsp; No account required</sub></p>

<p align="center">If your device says the app is incompatible, try the <a href="https://github.com/rowesk/triptych-android/releases/latest/download/Triptych.apk">universal APK · 54.8 MB</a>. Both versions have the same features.</p>

## The holiday edit

You took twelve photos of the same view, three of lunch and one blurry picture of your friends that you absolutely want to keep. Pin that one. Triptych can help you choose the rest.

**New in [0.9.0](https://github.com/rowesk/triptych-android/releases/tag/v0.9.0)** · Save multiple albums in Triptych without duplicating your photos. You can install this update over 0.8.0.

**Find your holiday.** Search by date, narrow the trip by place or choose photos from Gallery. Tap a picture to pin it. Untick anything you want to leave out. For large trips, choose whether Triptych should consider every eligible photo or just the shortlist. You can also choose every picture yourself.

**Read the album.** Tap **Preview** to see the complete frames in order. Open a photo in the editor to compare alternatives, pin it or make it the cover. The cover has its own crop. Changing it leaves both your photo and the story order alone.

**Make it yours.** Tap the count to enter a size up to 100. Open **Adjust** to try a different style, see overlooked photos or ask for more people or scenery. Compare what came in and what went out, restore an individual shot or discard the whole change. Drag to rearrange the story. Choose **Order** to switch to capture dates.

**Save in Triptych.** Tap **Name and save**, then **Save album**. Open **My albums** to revisit a trip, swap a shot or change the cover. You can put the same photo in several albums without making extra copies.

**Share your picks.** Send your picks straight to another app, even before you save the album. **Export offline webpage** keeps your cover and photo order in one file.

**Want a separate album in Gallery?** Choose **Save to Gallery** to check the [folder name and storage estimate](docs/screens/flow-gallery-export.webp) before making full-size copies under `Pictures/Triptych`.

> Albums in Triptych link to the originals. Removing an album leaves your photos and Gallery copies alone. If an original goes missing, Triptych can help you reconnect it. Uninstalling Triptych or clearing its storage removes your linked albums.

<p align="center">
  <img src="docs/screens/flow-home.webp" width="31%" alt="Find a holiday">
  <img src="docs/screens/flow-source.webp" width="31%" alt="Search by date or choose from Gallery">
  <img src="docs/screens/flow-approve.webp" width="31%" alt="Check the photos and pin favourites">
</p>

<p align="center">
  <img src="docs/screens/flow-results.webp" width="31%" alt="Edit, rearrange or preview the album">
  <img src="docs/screens/flow-styles.webp" width="31%" alt="Preview seven styles with your trip photos">
  <img src="docs/screens/flow-album.webp" width="31%" alt="Read the album in order with uncropped photos">
</p>

<p align="center">
  <img src="docs/screens/flow-compare.webp" width="31%" alt="Compare alternatives">
  <img src="docs/screens/flow-name.webp" width="31%" alt="Name your album and save without copying photos">
  <img src="docs/screens/flow-saved.webp" width="31%" alt="View, edit or share a saved Triptych album">
</p>

These Android 15 emulator screenshots show the offline picker running on the generated Amalfi trip. See also [date search](docs/screens/flow-dates.webp), [album size and pins](docs/screens/flow-adjust.webp), [fine-tuning](docs/screens/flow-tune.webp), [comparing an edit](docs/screens/flow-preview.webp) and [photos worth another look](docs/screens/flow-gems.webp).

## How it chooses

Triptych runs bundled Google ML Kit models on the photos in your chosen pool. Face measurements help distinguish blinks from smiles. Labels describe subjects, and a MobileNet image embedding helps group similar views. Triptych checks for lost detail in highlights and shadows, distracting edges and repeated views. It keeps outings in order and mixes wide views, people and details within each outing. It can miss people, mislabel objects and repeat a landmark. Check the album before sharing.

From **Optional AI review** on Home, you can add a session key for OpenAI GPT-6.1 Terra, Anthropic Claude Sonnet 5.6 or DeepSeek V4.1 Flash through OpenCode. This adds a second review button. You see the cost estimate and confirm before any previews leave the app for review. You can still tap **Suggest** to pick photos on your phone.

The standard build has internet permission. The optional offline-only build removes it. Keep your photos on the phone for offline use. A gallery provider can fetch cloud files independently. [Privacy details](docs/PRIVACY.md) · [How the picker works and where it struggles](docs/OFFLINE.md)

<details>
<summary><strong>Build and test from source</strong></summary>

Use JDK 17, Android SDK Platform 36 and Build Tools 35.0.0. Open the project in Android Studio or set <code>JAVA_HOME</code> and <code>ANDROID_HOME</code> and run the Gradle wrapper.

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

The debug APK lands in <code>app/build/outputs/apk/debug/</code>. Add <code>-Parm64Only</code> for a smaller ARM64 build. Use <code>-PpreviewApp</code> to install alongside the published app as <code>info.rowesk.triptych.preview</code>. Use <code>-PofflineOnly</code> for <code>info.rowesk.triptych.offline</code> with no provider settings or internet permission.

For a release, build the two APKs separately. Both builds write to the same path. Sign and save each APK before starting the next build.

| Download | Gradle command | Processors |
| --- | --- | --- |
| `Triptych-arm64.apk` | `./gradlew :app:assembleRelease -Parm64Only` | ARM64 |
| `Triptych.apk` | `./gradlew :app:assembleRelease` | ARM64, ARMv7, x86 and x86_64 |

Use the same signing key and version for both. Keep both filenames in each GitHub release so the download links keep working. Include both APKs in `SHA256SUMS`.

With just one disposable emulator connected, run the device suite.

```sh
./gradlew :app:connectedDebugAndroidTest
```

The tests use 81 generated images and the bundled models. Provider tests use a replacement transport. They need no API key. The full fixture set lives in the Android test package. The welcome screen uses three images from the same shoot.

</details>

<details>
<summary><strong>Explore the Kotlin source</strong></summary>

- [Shortlisting](app/src/main/java/info/rowesk/triptych/Selection.kt) groups similar takes and handles duplicates.
- [Local picks](app/src/main/java/info/rowesk/triptych/OnDevice.kt) ranks the approved photos and finds alternatives.
- [Scene analysis](app/src/main/java/info/rowesk/triptych/OfflineVision.kt) runs the models. [Curation](app/src/main/java/info/rowesk/triptych/Curation.kt) ranks moments and alternatives.
- [Album tools](app/src/main/java/info/rowesk/triptych/AlbumTools.kt) show style previews. [Editing](app/src/main/java/info/rowesk/triptych/Refinement.kt) reuses the trip analysis when you change size or style.
- [Album preview](app/src/main/java/info/rowesk/triptych/AlbumPreview.kt) displays each full photo and keeps the cover crop separate.
- [My albums](app/src/main/java/info/rowesk/triptych/AlbumLibrary.kt) stores links to originals. [Gallery export](app/src/main/java/info/rowesk/triptych/Save.kt) handles interrupted copies and retries.
- [Font licences](app/src/main/assets/font-licenses.txt) cover the bundled typefaces.

</details>
