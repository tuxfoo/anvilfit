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
| `web/` | Svelte web app, served by the server. |
| `mobile/` | Phone apps: the Android app (Health Connect sync with one or more servers), room for an iPhone app. See [mobile/README.md](mobile/README.md). |
| `docs/` | Plan, clean-room policy, Health Connect mapping. |

## Building

Requires JDK 17+.

```sh
./gradlew build      # compile and run all tests
./gradlew :core:test # core library tests only
```

Web dashboard development (needs Node 22+):

```sh
(cd web && npm install && npm run build)
./gradlew :server:runDev   # embedded PostgreSQL, demo@example.com / "demo password", http://localhost:8080
(cd web && npm run dev)    # optional: hot reload on http://localhost:5173, proxies the API to :8080
```

## Self-hosting (early)

```sh
cp .env.example .env   # set ANVILFIT_DB_PASSWORD
docker compose up -d   # web dashboard and API on http://localhost:8080
```

Open http://localhost:8080 and create an account. The first account becomes the admin; after
that, sign-ups are closed unless `ANVILFIT_REGISTRATION_OPEN=true` (the starting value; the admin can
switch sign-ups on or off at any time on the **Server admin** page). The API is under `/api/v1`.

**Photos are encrypted at rest** with a key the server creates on first start in the `anvilfit-keys`
volume (`/var/lib/anvilfit/media.key`), kept apart from the database. Back it up somewhere other than
your database backups: a database backup alone can't show anyone's photos, and without the key the
photos can't be read at all.

```sh
docker compose cp server:/var/lib/anvilfit/media.key ./media.key   # store this safely
```

**Push notifications** (Account → Notifications on your devices) use Web Push, which browsers
support natively and the Android app will get through UnifiedPush. The server signs pushes with a
key it creates in the same volume (`/var/lib/anvilfit/push.key`). If you lose it, devices just have
to turn notifications on again. Browsers only allow push over HTTPS (or on `localhost`), so put the
server behind a TLS reverse proxy. Optional settings:

| Variable | Default | Meaning |
|---|---|---|
| `ANVILFIT_PUSH_CONTACT` | `mailto:admin@example.com` | How push services can reach the server's admin (a `mailto:` or `https:` URL). Set it to yours. |
| `ANVILFIT_PUSH_ALLOW_PRIVATE` | `false` | Allow push endpoints on private addresses or plain HTTP, e.g. a self-hosted ntfy server on your LAN. Leave it off otherwise: the server makes requests to these URLs. |

Pushes say who did what ("Sam commented on your workout"). They never contain comment or message
text, and each one is encrypted for its device.

To try it with fake data (never real health data):

```sh
docker compose run --rm server seed-fake demo@example.com 'demo password' 120
```

## License

AnvilFit is free software under the [GNU Affero General Public License v3.0](LICENSE).
Commercial use is allowed. If you run a modified version as a network service, you must offer
its source to your users.

Before contributing, read [docs/clean-room.md](docs/clean-room.md). AnvilFit must not contain
code from projects under incompatible licenses.
