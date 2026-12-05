# AnvilFit

A privacy-first, self-hostable fitness and health platform. It brings data from your phone's
Health Connect (heart rate, workouts, steps, sleep, body composition, nutrition) together with
check-ins, progress photos and calorie goals, and lets you share exactly what you choose with
your gym or coach.

**Status:** early development (Phase 0/1). Not ready for use yet. See [docs/plan.md](docs/plan.md).

## Repository layout

| Path | What it is |
|---|---|
| `core/` | Shared Kotlin domain library: data model, calorie engine, HR analytics, fake-data generator. Used by the server and the Android app. |
| `server/` | Ktor API server (PostgreSQL). |
| `docs/` | Plan, clean-room policy, Health Connect mapping. |

## Building

Requires JDK 17+.

```sh
./gradlew build      # compile and run all tests
./gradlew :core:test # core library tests only
```

## License

AnvilFit is free software under the [GNU Affero General Public License v3.0](LICENSE).
Commercial use is allowed. If you run a modified version as a network service, you must offer
its source to your users.

Before contributing, read [docs/clean-room.md](docs/clean-room.md). AnvilFit must not contain
code from projects under incompatible licenses.
