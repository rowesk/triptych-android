<p align="center">
  <img src="docs/cover.webp" width="100%" alt="Triptych for Android. Your holiday, beautifully edited.">
</p>

<p align="center">
  <strong><a href="https://github.com/rowesk/triptych-android/releases/latest/download/Triptych.apk">Download Triptych for Android</a></strong>
  &nbsp; · &nbsp; <a href="https://github.com/rowesk/triptych-android/releases/latest">Release notes</a>
  &nbsp; · &nbsp; <a href="docs/PRIVACY.md">Privacy</a>
</p>

<p align="center"><sub>Android 10 or newer &nbsp; · &nbsp; Works offline &nbsp; · &nbsp; No account required</sub></p>

## The holiday edit

You took twelve photos of the same view, three of lunch and one blurry picture of your friends that you absolutely want to keep. Pin that one. Triptych can help you choose the rest.

Choose photos or a range of dates, then tap **Album size**. Start with 20, choose 10, 30 or 50, or enter any number from 1 to 100. Triptych can also suggest a size based on the days, different views and pinned photos in your trip.

Tap **Pick on this phone** to see your highlights in story order. Switch to **By date** for the original timeline. If there aren’t enough strong shots, you’ll get fewer. You can add more up to 100 from your library. Open a pick to compare similar takes, swap in a favourite or add anything Triptych missed.

Tap **Refine** on a new on-device selection to see the whole edit. Drag the size slider, try a different style or ask for more people, places or candid moments. **Try another edit** favours different photos and keeps your pins. **Hidden gems** offers overlooked moments you can add and pin. Tap **Apply** to keep the preview or **Cancel** to return to your previous selection. You can undo an applied edit.

**Save to a new album** copies the full-size files into <code>Pictures/Triptych</code>. Your originals stay where they are. Share individual photos or send the whole trip as a single HTML gallery that opens offline.

<p align="center">
  <img src="docs/screens/ml-approve.webp" width="31%" alt="Approve 81 photos for offline selection">
  <img src="docs/screens/edit-results.webp" width="31%" alt="Twenty picks in story order">
  <img src="docs/screens/ml-compare.webp" width="31%" alt="Two alternative views of Positano">
</p>

<p align="center">
  <img src="docs/screens/edit-refine.webp" width="31%" alt="Preview a shorter album with a pinned picture">
  <img src="docs/screens/edit-styles.webp" width="31%" alt="Choose a style and a preference">
  <img src="docs/screens/edit-gems.webp" width="31%" alt="Add an overlooked photo and pin it">
</p>

These Android 15 emulator screenshots show the offline picker running on the generated Amalfi trip.

## How it chooses

Triptych runs bundled Google ML Kit models on approved previews. Face measurements help distinguish blinks from smiles. Labels describe subjects, and a MobileNet image embedding helps group similar views. Triptych checks for lost detail in highlights and shadows, distracting edges and repeated views. It keeps outings in order and mixes wide views, people and details within each outing. It can miss people, mislabel objects and repeat a landmark. Check the album before sharing.

In **Settings**, you can add a session key for OpenAI GPT-6.1 Terra, Anthropic Claude Sonnet 5.6 or DeepSeek V4.1 Flash through OpenCode. This adds a second review button. You see the cost estimate and confirm before any previews leave the app for review. **Pick on this phone** still runs locally.

The standard build has internet permission. The optional offline-only build removes it. Keep your photos on the phone for offline use. A gallery provider can fetch cloud files independently. [Privacy details](docs/PRIVACY.md) · [How the picker works and where it struggles](docs/OFFLINE.md)

<details>
<summary><strong>Build and test from source</strong></summary>

Use JDK 17, Android SDK Platform 36 and Build Tools 35.0.0. Open the project in Android Studio or set <code>JAVA_HOME</code> and <code>ANDROID_HOME</code> and run the Gradle wrapper.

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

The debug APK lands in <code>app/build/outputs/apk/debug/</code>. Add <code>-Parm64Only</code> for a smaller ARM64 build. Use <code>-PpreviewApp</code> to install alongside the published app as <code>info.rowesk.triptych.preview</code>. Use <code>-PofflineOnly</code> for <code>info.rowesk.triptych.offline</code> with no provider settings or internet permission.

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
- [Album saving](app/src/main/java/info/rowesk/triptych/Save.kt) handles interrupted copies and retries.
- [Font licences](app/src/main/assets/font-licenses.txt) cover the bundled typefaces.

</details>
