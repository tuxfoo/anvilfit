# Test tracker (development only)

Writes workouts into Health Connect as its own app, so AnvilFit reads them as another app's data
(routes included) — the case that can't be tested with AnvilFit's own fake data, whose routes it
can always read.

1. Make a workouts file (`workouts.json`, see `TrackerActivity` for the format). Never commit one
   made from real health data.
2. `./gradlew :testTracker:installDebug`, then
   `adb push workouts.json /data/local/tmp/` and
   `adb shell run-as app.anvilfit.testtracker cp /data/local/tmp/workouts.json files/`
3. Grant it the write permissions: `adb shell pm grant app.anvilfit.testtracker android.permission.health.WRITE_EXERCISE` (and
   `WRITE_EXERCISE_ROUTE`, `WRITE_DISTANCE`, `WRITE_ELEVATION_GAINED`, `WRITE_HEART_RATE`).
4. `adb shell am start -W -n app.anvilfit.testtracker/.TrackerActivity` — it writes everything and
   shows how many workouts it wrote (`--ez clear true` deletes what it wrote before).
