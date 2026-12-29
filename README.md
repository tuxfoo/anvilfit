# AnvilFit

A privacy-first, self-hostable fitness and health platform. It brings data from your phone's
Health Connect (heart rate, workouts, steps, sleep, body composition, nutrition) together with
check-ins, progress photos and calorie goals, and lets you choose which health records to share
with your coaches.

> **Not production ready.** AnvilFit is in early development. Try it with made-up data, for example
> on a [demo server](https://tuxfoo.github.io/anvilfit/demo-server.html), but don't rely on it for real health data yet: there are no
> stable releases, data formats and features still change, and it hasn't had an outside security
> review. If you run it with real data anyway, keep backups and the photo key.

## Features

**For members** ([guide](https://tuxfoo.github.io/anvilfit/members.html))
- Your phone's Health Connect data in one place: workouts, heart rate, steps, sleep, weight and body
  measurements, food and water, from whichever apps and watches you already use.
- A daily overview with a calorie target that adapts to your activity, macros and nutrients, water,
  fasting and mood; trends over weeks, months and years.
- Log food (barcode scanning with Open Food Facts), workouts (or import GPX, TCX, FIT and more files),
  sleep, check-ins and progress photos.
- Heart-rate zones and plain-language feedback, sleep scores, GPS route maps and personal records.
- Workouts and programs with an exercise library, and tasks from your coach or your own.
- Group chats and messages with your coach, with profile pictures. Format text without Markdown, put
  pictures in the text, and attach documents, audio and video.

**For coaches** ([guide](https://tuxfoo.github.io/anvilfit/coaches.html))
- Members' days, trends and records, limited to what each member shares.
- Check-ins and progress photos for a member, any day; the member is told.
- Tasks, programs, meal plans, groups with chat, announcements, messages and comments.
- Classes and one-to-one sessions that members book themselves.

**Privacy and control**
- Self-hosted: each server is independent, with no central AnvilFit service.
- Members choose which kinds of records each coach sees ([who sees your data](https://tuxfoo.github.io/anvilfit/members.html#who-sees-your-data)).
- Photos, voice notes and attached files are encrypted at rest; passkeys and two-step sign-in.
- Export your data and move it to another server, or delete your account yourself.

**Running a server** ([install](https://tuxfoo.github.io/anvilfit/install.html), [admin](https://tuxfoo.github.io/anvilfit/admin.html))
- Docker Compose with PostgreSQL; invite links or open sign-ups, branding, community rules and reports.
- Storage limits for members, coaches and admins (or none), and a per-file size limit.
- Notifications by email and push (UnifiedPush on Android, web push in the browser).

**Android app** ([guide](https://tuxfoo.github.io/anvilfit/android.html)): reads Health Connect and syncs with one or more servers;
works without Google services. Most of the website is in the app too.

**iPhone:** there is no iPhone app yet. iPhone users can use the website in Safari (not tested much
on an iPhone so far) and add it to the home screen, but it can't read Apple Health, so health data has
to be entered by hand.
**Help wanted:** we need someone to build the iPhone app, with the same features and screens as the
Android app and sharing its code. A placeholder already builds in CI; what's needed and the planned
route are in [mobile/README.md](mobile/README.md#iphone).

See [the plan](docs/plan.md) for what's built and what's next.

## Screenshots

All from a [demo server](https://tuxfoo.github.io/anvilfit/demo-server.html): the gym, people and
numbers are made up.

| Today, for a member | Heart rate |
|---|---|
| ![The Today page: calories left, a message from the coach and today's tasks](docs/images/web-today.png) | ![Heart rate over three days with sleep and workouts marked, and plain-language feedback](docs/images/web-heart.png) |
| **A coach's members** | **Messages** |
| ![The Members page: each member's tasks, workouts, food and steps for the week](docs/images/web-members.png) | ![A conversation between a member and their coach](docs/images/web-messages.png) |

The Android app:

<p>
  <img src="docs/images/android-today.png" width="200" alt="Today in the Android app">
  <img src="docs/images/android-trends.png" width="200" alt="Trends over 30 days">
  <img src="docs/images/android-tasks.png" width="200" alt="Tasks from the coach">
  <img src="docs/images/android-group-chat.png" width="200" alt="A group chat with reactions">
</p>

More in the guides for [members](https://tuxfoo.github.io/anvilfit/members.html),
[coaches](https://tuxfoo.github.io/anvilfit/coaches.html), [admins](https://tuxfoo.github.io/anvilfit/admin.html)
and the [Android app](https://tuxfoo.github.io/anvilfit/android.html).

**Documentation:** [the documentation site](https://tuxfoo.github.io/anvilfit/) has guides for members, coaches and people who run a server. It's also
built from `docs/` (GitHub Pages): `scripts/docs-site.sh` builds it locally and checks its links.

## Repository layout

| Path | What it is |
|---|---|
| `core/` | Kotlin Multiplatform domain library shared by the server, Android app and iPhone placeholder. Includes the data model, calorie engine, HR analytics and fake-data generator. |
| `server/` | Ktor API server (PostgreSQL). |
| `web/` | Svelte web app, served by the server. |
| `mobile/` | Phone apps: the Android app (Health Connect sync with one or more servers), an iPhone placeholder (`iosApp/`, help wanted). See [mobile/README.md](mobile/README.md). |
| `docs/` | Source of the [documentation site](https://tuxfoo.github.io/anvilfit/), plus the plan and other working notes. |

## Building

Requires JDK 17+.

```sh
./gradlew build      # build and test the Kotlin modules
./gradlew :core:jvmTest # core library tests only
```

Web dashboard development (use Node 24+ for the full web test suite). Use fake data only.
The development server has open registration, a known admin password and no media encryption.
Keep it off public networks. Run Vite in a separate terminal.

```sh
(cd web && npm install && npm run build)
./gradlew :server:runDev   # embedded PostgreSQL, demo@example.com / "demo password", http://localhost:8080
(cd web && npm run dev)    # optional: hot reload on http://localhost:5173, proxies the API to :8080
```

## Self-hosting (early)

To look around first, run a [demo server](https://tuxfoo.github.io/anvilfit/demo-server.html) with a made-up gym: it takes two
commands and no source code.

A test image is on Docker Hub as [`tuxfoo/anvilfit:dev`](https://hub.docker.com/r/tuxfoo/anvilfit)
(set `ANVILFIT_IMAGE=tuxfoo/anvilfit:dev` in `.env` to use it instead of building). The Android app's
APKs are on the [releases page](https://github.com/tuxfoo/anvilfit/releases). See
[Versions and releases](https://tuxfoo.github.io/anvilfit/releasing.html).

```sh
cp .env.example .env   # set ANVILFIT_DB_PASSWORD and ANVILFIT_BIND=127.0.0.1
docker compose up -d   # web dashboard and API on http://localhost:8080
```

Open http://localhost:8080 and create an account. The first account becomes the admin; after
that, sign-ups are closed unless `ANVILFIT_REGISTRATION_OPEN=true` (the starting value; the admin can
switch sign-ups on or off at any time on the **Server admin** page). The API is under `/api/v1`.

**In Docker, photos and voice notes are encrypted at rest** with a key the server creates on first start in the `anvilfit-keys`
volume (`/var/lib/anvilfit/media.key`), kept apart from the database. Back it up somewhere other than
your database backups: a database backup alone can't show anyone's photos, and without the key the
photos can't be read at all.

```sh
mkdir -p -m 700 "$HOME/anvilfit-keys"
docker compose cp server:/var/lib/anvilfit/media.key "$HOME/anvilfit-keys/media.key"   # store this safely
```

The same key protects two-step sign-in secrets and the email (SMTP) password. Outside Docker,
set `ANVILFIT_MEDIA_KEY_FILE` to a persistent, private file to enable encryption.
See [Back up and update](https://tuxfoo.github.io/anvilfit/backup.html#if-the-key-is-missing) before overriding a failed key check.

**Push notifications** (Account → Notifications on your devices) use Web Push, which browsers
support natively and the Android app gets through UnifiedPush. The server signs pushes with a
key it creates in the same volume (`/var/lib/anvilfit/push.key`). If you lose it, devices just have
to turn notifications on again. Browsers only allow push over HTTPS (or on `localhost`), so put the
server behind a TLS reverse proxy. Optional settings:

| Variable | Default | Meaning |
|---|---|---|
| `ANVILFIT_PUSH_CONTACT` | `mailto:admin@example.com` | How push services can reach the server's admin (a `mailto:` or `https:` URL). Set it to yours. |
| `ANVILFIT_PUSH_ALLOW_PRIVATE` | `false` | Allow push endpoints on private addresses or plain HTTP, e.g. a self-hosted ntfy server on your LAN. Leave it off otherwise: the server makes requests to these URLs. |

Pushes say who did what ("Sam commented on your workout"). They never contain comment or message
text, and each one is encrypted for its device.

### Email

Email is off until an admin sets it up on **Server admin → Email** with an SMTP server (your
provider's, or a relay). Then members can confirm their address, reset a forgotten password
themselves ("Forgot password?" on the sign-in page), and choose notifications by email, each as
it happens or as a morning digest. Resets and notifications require a confirmed address. The client checks the mail server's certificate and won't send a password
unencrypted (except to a relay on the same machine). In Docker the SMTP password is encrypted with the media
key and is never shown again once saved. Notification emails, like pushes, say who did what and
never include comment or message text.

### Scheduling and calendars

Coaches publish sessions and open slots on **Schedule**; their members book and cancel there. Each
booking can be downloaded as an `.ics` file, and everyone can make a private calendar address
(`/api/v1/calendar/<secret>.ics`) that calendar apps subscribe to. Calendar apps can't sign in, so
the secret in the address is the only key: the server keeps only its hash, a new address retires
the old one, and wrong guesses are rate-limited. If your reverse proxy restricts `/api/`, let that
path through. Admins can turn scheduling off on the Server admin page.

### Exercise library

The server comes with about 1,800 exercises, loaded into the database at startup (again when a new
version ships), from two open datasets:

- [Free Exercise DB](https://github.com/yuhonas/free-exercise-db), in the public domain (Unlicense).
- [wger](https://wger.de) exercise data, under CC BY-SA 3.0/4.0 or CC0, by the wger contributors
  named on each exercise.

Every exercise shows where it came from, its licence and its authors. Coaches can hide any of them
from members, and change a copy rather than the original: copies keep the credit and, for CC BY-SA
ones, are shared under the same licence. Images are left out. `tools/exercise-library/build.py`
rebuilds the bundled file from the two sources.

### Barcode lookups

Scanning a food's barcode looks it up in [Open Food Facts](https://world.openfoodfacts.org) (data
under the Open Database License, photos CC BY-SA). The server sends the barcode with a generic User-Agent and caches
answers for everyone. It can also fetch a photo from the product’s image host. Admins can turn it off on the Server admin page.

| Variable | Default | Meaning |
|---|---|---|
| `ANVILFIT_FOOD_DB_URL` | `https://world.openfoodfacts.org` | Where to look products up, e.g. your own Open Food Facts mirror (same API; it may be on your LAN). |

### HTTPS and security

The server speaks plain HTTP, so on anything but your own computer put a TLS reverse proxy in front
of it. With [Caddy](https://caddyserver.com) on the same machine (it gets certificates itself):

```
fitness.example.org {
    reverse_proxy 127.0.0.1:8080
    header Strict-Transport-Security "max-age=31536000"
}
```

and in `.env`:

```sh
ANVILFIT_BIND=127.0.0.1      # listen locally
ANVILFIT_PUBLIC_URL=https://fitness.example.org
ANVILFIT_TRUST_PROXY=true    # take the client's address from the proxy (X-Forwarded-For)
```

Set `ANVILFIT_TRUST_PROXY` only when a proxy really is in front. Without a proxy, clients could
pick their own address. If your proxy limits upload sizes (nginx allows 1 MB unless told
otherwise), allow at least 64 MB for photos and route files, or 1 GB to restore account exports
(nginx: `client_max_body_size 1g;`).
The server already gzips text responses (pages, scripts, JSON) over 1 KB, so the proxy doesn't
need to compress them again.

What the server does on its own:

- **Sign-in attempts are limited.** See [Security](https://tuxfoo.github.io/anvilfit/security.html) for the windows and per-account limits.
  Each address also gets 20 registration attempts an hour and 30 invalid invite previews, reset,
  email confirmation or calendar links combined in 15 minutes.
- **Request sizes are capped.** 1 MB for ordinary requests, 32 MB for a batch from the phone (it sends
  smaller batches if needed), and each upload type has its own limit.
- **Pages get a Content Security Policy.** It allows scripts only from the server itself and images
  from the server, local data and blob URLs, and permitted map sources. Embedded videos load in HTTPS frames. The pages can't be framed by other sites.
- **Passwords are stored as bcrypt hashes and sign-in tokens as SHA-256 hashes.** A database leak
  doesn't give anyone a working token.
- **Passkeys (optional, per account).** Members can add passkeys on the Account page and then sign
  in with their phone's or computer's screen lock: no password, and nothing a look-alike site could
  reuse. A passkey counts as both sign-in steps. Passkeys need HTTPS with a domain name (or
  `localhost`); set `ANVILFIT_PUBLIC_URL` to the address members use (e.g.
  `https://fit.example.org`), especially behind a proxy that changes the Host header.
- **Two-step sign-in (optional, per account).** Members can turn on codes from any authenticator app
  (TOTP) on the Account page, with 10 one-time recovery codes. Each code works once, and wrong codes
  are limited to 10 an hour per account. In Docker the secrets are encrypted with the server's key in the data
  volume. An admin can turn it off for someone who lost their phone and their recovery codes.

To try it with fake data (never real health data):

```sh
docker compose run --rm server seed-fake demo@example.com 'demo password' 120
```

## License

AnvilFit is free software under the [GNU Affero General Public License v3.0](LICENSE).
Commercial use is allowed. If you run a modified version as a network service, you must offer
its source to your users.

Before contributing, read the [clean-room rules](https://tuxfoo.github.io/anvilfit/clean-room.html). AnvilFit must not contain
code from projects under incompatible licenses.
