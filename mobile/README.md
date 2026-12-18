# AnvilFit mobile apps

| Path | What it is |
|---|---|
| `androidApp/` | The Android app (below). |
| `iosApp/` | Not started: see "iPhone" at the end. |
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

Not built yet (it needs a Mac with Xcode and an iPhone to test on), but nothing on the server or in the
sync protocol assumes Android. The intended route:

1. Turn `core` into a Kotlin Multiplatform module (JVM for the server and Android, iOS for the iPhone app).
   It is plain Kotlin with kotlinx libraries, so this is mostly build configuration.
2. Add `iosApp/`: a HealthKit bridge that maps samples to `SyncChange` the same way `HcMapper` does for
   Health Connect, plus storage, networking and screens. Screens could be SwiftUI, or Compose Multiplatform
   to share them with Android too.
3. Notifications through Apple's push service: the server already sends standard Web Push, which iOS
   supports for web apps; a native app would need APNs support on the server.

