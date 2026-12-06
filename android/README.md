# AnvilFit for Android

Bridges Health Connect to one or more AnvilFit servers (your own, your gym's, …), each with its own
login and share settings. No Google Play services: it runs on GrapheneOS, LineageOS and the plain
AOSP emulator, where Health Connect is part of Android 14+.

## What it does today

- Reads 19 Health Connect record types (workouts with routes and HR, steps, cadence, sleep, heart
  rate, body measurements, nutrition, water, …), including history on first connect (none, 30 days,
  a year or everything) and changes after that.
- Sends each account only the categories you share with it; GPS routes are off unless you turn them on.
- Pulls changes back (food or water logged on the website shows up in the app), keeps a local copy
  and shows today's totals per account. Quick water buttons.
- Syncs every 15 minutes in the background when there's a network (and Health Connect allows
  background reads), on opening the app, and from the sync button.
- Tokens are encrypted with a key in the Android Keystore. Backups are off.

- Notifications through UnifiedPush: install a distributor (for example ntfy from F-Droid, which can use its own
  server or a self-hosted one), then turn on "Notifications on this phone" per account. No Google services.

Not yet: writing back to Health Connect, offline views of past days.

## Building

Needs JDK 17+ and the Android SDK (platform 37). The build includes `../core`, so build from a
checkout of the whole repository.

```sh
cd android
echo "sdk.dir=/path/to/android-sdk" > local.properties   # or set ANDROID_HOME
./gradlew :app:testDebugUnitTest    # unit tests
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk (large, not minified)
./gradlew :app:assembleRelease      # minified (about 3 MB), unsigned: sign it with your own key
```

Signing a release build:

```sh
zipalign -f 4 app/build/outputs/apk/release/app-release-unsigned.apk aligned.apk
apksigner sign --ks your-release.jks --out anvilfit.apk aligned.apk
```

## Trying it on the emulator

Use a plain AOSP image (no Google APIs needed), API 34 or newer:

```sh
sdkmanager "system-images;android-35;default;x86_64"
avdmanager create avd -n anvilfit35 -k "system-images;android-35;default;x86_64"
emulator -avd anvilfit35 &
adb install app/build/outputs/apk/debug/app-debug.apk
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
