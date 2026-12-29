# AnvilFit mobile apps

| Path | What it is |
|---|---|
| `androidApp/` | The Android app (below). |
| `iosApp/` | SwiftUI placeholder linked to core. See "iPhone" below. |
| `../core/` | Shared with the server and every app: data model, sync protocol, the sync loop (`SyncSession`), share rules (`SharePolicy`). |

The apps should behave the same. Anything that isn't about the platform (what gets shared, how syncing
works, how records map to AnvilFit's model) belongs in `core`, so each app only adds its health-data
bridge (Health Connect / HealthKit), storage, networking and screens.

## Android

Bridges Health Connect to one or more AnvilFit servers (your own, your gym's, …), each with its own
login and share settings. No Google Play services: it runs on GrapheneOS, LineageOS and the plain
AOSP emulator, where Health Connect is part of Android 14+.

### What it does today

- Reads 34 Health Connect record types (workouts with routes and HR, steps, cadence, sleep, heart
  rate, body measurements, nutrition, water, vitals, …), including history on first connect (none, 30 days,
  a year or everything) and changes after that.
- Sends each account only the categories you share with it; GPS routes are off unless you turn them on.
- Pulls changes back (food or water logged on the website shows up in the app), keeps a local copy
  and shows today's totals per account. Quick water buttons.
- Syncs every 15 minutes in the background when there's a network (and Health Connect allows
  background reads), on opening the app, and from the sync button.
- Tokens are encrypted with a key in the Android Keystore. Backups are off.

- Notifications through UnifiedPush: install a distributor (for example ntfy from F-Droid, which can use its own
  server or a self-hosted one), then turn on "Notifications on this phone" per account. No Google services.

- Shows past days offline, from its own copy.
- Can write water, food and mindfulness back to Health Connect (each off until turned on).
- On a tablet on its side: conversations and group chats next to the open one; Home, a day and a workout in
  two columns.

### Building

Needs JDK 17+ and the Android SDK (platform 37). The build includes `../core`, so build from a
checkout of the whole repository, in `mobile/`.

```sh
cd mobile
echo "sdk.dir=/path/to/android-sdk" > local.properties   # or set ANDROID_HOME
./gradlew :androidApp:testDebugUnitTest    # unit tests
./gradlew :androidApp:assembleDebug        # androidApp/build/outputs/apk/debug/androidApp-debug.apk (large, not minified)
./gradlew :androidApp:assembleRelease      # minified (about 3 MB), unsigned: sign it with your own key
```

Signing a release build:

```sh
zipalign -f 4 androidApp/build/outputs/apk/release/androidApp-release-unsigned.apk aligned.apk
apksigner sign --ks your-release.jks --out anvilfit.apk aligned.apk
```

### Trying it on the emulator

Use a plain AOSP image (no Google APIs needed), API 34 or newer:

```sh
sdkmanager "system-images;android-35;default;x86_64"
avdmanager create avd -n anvilfit35 -k "system-images;android-35;default;x86_64"
emulator -avd anvilfit35 &
adb install androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

The emulator reaches a server on your computer at `http://10.0.2.2:8080` (e.g. `./gradlew :server:runDev`
from the repository root, or the docker compose stack). Plain http is allowed but the app warns about it;
use https for anything real.

Debug builds include a screen that fills the emulator's Health Connect with a week of made-up data
(workouts with routes, steps, sleep, heart rate, weight, food, water):

```sh
adb shell am start -n app.anvilfit.android/.debug.FakeHealthDataActivity
```

Screenshots for docs and pull requests come only from the emulator with this fake data, never from a real phone.

## iPhone

**Help wanted.** There is no iPhone app yet, and we need someone to build it. Until then iPhone users
can use the website in Safari, but it can't read Apple Health.

### What it should be

- **The same app as on Android.** It should have the same features (Health sync with one or more servers,
  Home, the Day view, workouts, logging, messages, groups, tasks, coaching and admin) and the same screens,
  names and order, so a member or coach who switches phones, or helps someone on the other kind, isn't
  confused. Follow iPhone conventions only where they matter (system back gesture, share sheet, permission
  prompts), not in layout or wording.
- **Shared code, not a second copy.** The usual way to do this with Kotlin is
  [Kotlin Multiplatform](https://kotlinlang.org/docs/multiplatform.html) for the logic and
  [Compose Multiplatform](https://www.jetbrains.com/compose-multiplatform/) for the screens. The Android
  app's screens are already written in Compose, so both apps could draw the same ones.

### What it needs

- **macOS to build it.** Apple's iPhone tools (Xcode) only run on macOS, and Kotlin builds for the iPhone
  only on macOS too. A cloud Mac is enough. CI already builds a placeholder on GitHub's free macOS runner
  (below), so nobody needs to own a Mac to keep the build working.
- **An Apple Developer account** (about US$99 a year) to sign the app for TestFlight and the App Store.
- **A real iPhone** to test the Apple Health sync: the simulator can't show real Health data.

### How far the Android code carries over

- **`core`** is now a [Kotlin Multiplatform](https://kotlinlang.org/docs/multiplatform.html) module.
  The server and Android use its JVM target. The iPhone app links the same logic through
  `AnvilFitCore.xcframework` for ARM64 devices and simulators. The sync protocol, day totals, units,
  Markdown, tasks, food, FIT and GeoJSON live in `commonMain`, with shared tests in `commonTest`.
  GPX, TCX, KML and KMZ import still needs an iOS reader. The JVM reader uses Java XML and ZIP APIs.
- **The screens** are Compose but tied to Android today: most use Android types for pictures, files and
  links, and their text comes from Android resources (`R.string`). Sharing them means moving them into a
  shared module, with their text in Compose Multiplatform resources and the Android-only parts behind small
  interfaces.
- **Android-only parts** need iPhone counterparts: Health Connect → HealthKit (mapped to `SyncChange` the
  same way `HcMapper` does), WorkManager → background tasks, the Keystore → the Keychain, UnifiedPush →
  Apple's push service (the server would need APNs support), and the camera barcode scanner.

### The placeholder

[`iosApp/`](iosApp/) is a one-screen SwiftUI app that says the app isn't ready and links here. Its
title comes from `CoachText.shared.plainText(source:)` in the shared framework.
[XcodeGen](https://github.com/yonaskolb/XcodeGen) generates the Xcode project from
[`iosApp/project.yml`](iosApp/project.yml). The `ios` CI job builds the debug framework, builds the
unsigned simulator app with the version from `gradle.properties`, then runs the shared simulator tests.

On an Apple silicon Mac with Xcode and JDK 17, start at the repo root and run

```sh
brew install xcodegen
./gradlew :core:assembleAnvilFitCoreDebugXCFramework
cd mobile/iosApp && xcodegen generate && open AnvilFit.xcodeproj
```

Rerun the framework task after changing core. To run the shared tests on the simulator, use
`./gradlew :core:iosSimulatorArm64Test` from the repo root. Linux builds skip the iOS targets.

Next, move screens over one at a time (sign-in and Home first), then add HealthKit.
