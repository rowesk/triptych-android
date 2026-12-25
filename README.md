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

Tap **Pick on this phone** to see your highlights in date order. If there aren’t enough strong shots, you’ll get fewer. You can add more up to 100 without another review. Open a pick to compare similar takes, swap in a favourite or add anything Triptych missed.

<p align="center">
  <img src="docs/screens/size.webp" width="31%" alt="Album size dialog suggesting 31 highlights from 81 photos">
  &nbsp;
  <img src="docs/screens/offline.webp" width="31%" alt="Twenty photos selected on the phone, ordered by date">
  &nbsp;
  <img src="docs/screens/compare.webp" width="31%" alt="Comparing a favourite with other takes before swapping">
</p>

**Save to a new album** copies the full-size files into <code>Pictures/Triptych</code>. Your originals stay where they are. Share individual photos or send the whole trip as a single HTML gallery that opens offline.

<sub>Android emulator screenshots with generated holiday photos. The middle screen shows the local picker. The comparison screen uses a test review.</sub>

## How it chooses

| | On your phone | Optional OpenAI review |
|---|---|---|
| What it looks for | Detail, light, similar views and the gaps between shots | Expressions, subjects, composition and how the photos tell a story |
| What leaves the app | No review uploads | Approved JPEG previews, relative trip days and review instructions go directly to OpenAI |
| What you need | Photos on your device | Your own OpenAI API key, model access and API balance |

The local picker can spot similar frames taken days apart. A different angle can fool it, and it can't tell whether someone's eyes are closed. It offers up to six alternatives when it finds close matches. You can always choose manually.

If you opt into GPT-6.1 Terra, check the previews and estimated cost before sending. Larger albums can require more output tokens and extra rounds of comparison. Triptych holds your key in memory for the session. [See exactly what gets sent](docs/PRIVACY.md#optional-openai-review).

## Install

1. Download the signed [Triptych.apk](https://github.com/rowesk/triptych-android/releases/latest/download/Triptych.apk) on your phone.
2. Open it from **Downloads**. If Android asks, allow the app opening the file to install it. You can revoke that permission afterwards.
3. Tap **Get started** and choose your photos. If date search misses a picture, select it directly. Some photos have no capture date.

For updates, install the newer signed APK over the previous version. Each [release](https://github.com/rowesk/triptych-android/releases) includes a SHA-256 checksum.

<details>
<summary><strong>Build and test from source</strong></summary>

Use JDK 17, Android SDK Platform 36 and Build Tools 35.0.0. Open the project in Android Studio or set <code>JAVA_HOME</code> and <code>ANDROID_HOME</code> and run the Gradle wrapper.

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

The debug APK lands in <code>app/build/outputs/apk/debug/</code>. It uses a different signing certificate from the release, so use a separate emulator if you already have Triptych installed.

With just one disposable emulator connected, run the device suite.

```sh
./gradlew :app:connectedDebugAndroidTest
```

The tests use 81 generated images and a replacement network transport. They need no API key. The full fixture set lives in the Android test package. The welcome screen uses three images from the same shoot.

</details>

<details>
<summary><strong>Explore the Kotlin source</strong></summary>

- [Shortlisting](app/src/main/java/info/rowesk/triptych/Selection.kt) groups similar takes and handles duplicates.
- [Local picks](app/src/main/java/info/rowesk/triptych/OnDevice.kt) ranks the approved photos and finds alternatives.
- [Vision requests](app/src/main/java/info/rowesk/triptych/Vision.kt) contains the prompt and response checks.
- [Album saving](app/src/main/java/info/rowesk/triptych/Save.kt) handles interrupted copies and retries.
- [Font licences](app/src/main/assets/font-licenses.txt) cover the bundled typefaces.

</details>
