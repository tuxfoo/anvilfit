# AnvilFit

A privacy-first, self-hostable fitness and health platform. It brings data from your phone's
Health Connect (heart rate, workouts, steps, sleep, body composition, nutrition) together with
check-ins, progress photos and calorie goals, and lets you share exactly what you choose with
your gym or coach.

**Status:** early development. You can run it and try it, but expect changes and keep backups.
See [docs/plan.md](docs/plan.md) for what's built and what's next.

**Documentation:** [docs/](docs/index.md) has guides for members, coaches and people who run a server. It's also
built as a website (GitHub Pages): `scripts/docs-site.sh` builds it locally and checks its links.

## Repository layout

| Path | What it is |
|---|---|
| `core/` | Shared Kotlin domain library: data model, calorie engine, HR analytics, fake-data generator. Used by the server and the Android app. |
| `server/` | Ktor API server (PostgreSQL). |
| `web/` | Svelte web app, served by the server. |
| `mobile/` | Phone apps: the Android app (Health Connect sync with one or more servers), room for an iPhone app. See [mobile/README.md](mobile/README.md). |
| `docs/` | The documentation site, plus the plan and other working notes. |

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

The same key protects two-step sign-in secrets and the email (SMTP) password. If the server starts
with the key missing or a different one (say the volume was recreated), it refuses to start rather
than make a new key, and its log says so: put your backup back as described in
[Back up and update](docs/backup.md#if-the-key-is-missing) and start it again. Only if the key is gone for good, set `ANVILFIT_MEDIA_KEY_LOST=true` to start anyway: photos and two-step sign-in
set up before then are lost (members turn two-step sign-in on again, and the admin re-enters the
email password).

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

### Email

Email is off until an admin sets it up on **Server admin → Email** with an SMTP server (your
provider's, or a relay). Then members can confirm their address, reset a forgotten password
themselves ("Forgot password?" on the sign-in page), and choose notifications by email, each as
it happens or as a morning digest. Nothing but the confirmation link goes to an address its owner
hasn't confirmed. The client checks the mail server's certificate and won't send a password
unencrypted (except to a relay on the same machine). The SMTP password is encrypted with the media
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
under the Open Database License, photos CC BY-SA). The server makes the lookups, never members'
devices, and sends only the barcode with a generic User-Agent; answers are cached and shared by
everyone on the server. Admins can turn it off on the Server admin page.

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
ANVILFIT_BIND=127.0.0.1      # only the proxy can reach the server
ANVILFIT_TRUST_PROXY=true    # take the client's address from the proxy (X-Forwarded-For)
```

Set `ANVILFIT_TRUST_PROXY` only when a proxy really is in front. Without a proxy, clients could
pick their own address. If your proxy limits upload sizes (nginx allows 1 MB unless told
otherwise), allow at least 64 MB for photos and route files, or 1 GB to restore account exports
(nginx: `client_max_body_size 1g;`).
The server already gzips text responses (pages, scripts, JSON) over 1 KB, so the proxy doesn't
need to compress them again.

What the server does on its own:

- **Sign-in attempts are limited.** 10 wrong passwords for one email from one address means waiting
  15 minutes. 50 from one address, or 100 for one email from anywhere, are also limits. Sign-ups
  (20 an hour) and unused invite or reset links (30 in 15 minutes) are limited per address too.
  A signed-in session gets 10 wrong passwords an hour (changing the password, deleting the account,
  two-step settings), so a stolen session can't be used to guess the password.
- **Request sizes are capped.** 1 MB for ordinary requests, 32 MB for a batch from the phone (it sends
  smaller batches if needed), and each upload type has its own limit.
- **Pages get a Content Security Policy.** It allows scripts only from the server itself and images
  from the server plus the map tile server you set. The pages can't be framed by other sites.
- **Passwords are stored as bcrypt hashes and sign-in tokens as SHA-256 hashes.** A database leak
  doesn't give anyone a working token.
- **Passkeys (optional, per account).** Members can add passkeys on the Account page and then sign
  in with their phone's or computer's screen lock: no password, and nothing a look-alike site could
  reuse. A passkey counts as both sign-in steps. Passkeys need HTTPS with a domain name (or
  `localhost`); set `ANVILFIT_PUBLIC_URL` to the address members use (e.g.
  `https://fit.example.org`), especially behind a proxy that changes the Host header.
- **Two-step sign-in (optional, per account).** Members can turn on codes from any authenticator app
  (TOTP) on the Account page, with 10 one-time recovery codes. Each code works once, and wrong codes
  are limited to 10 an hour per account. The secrets are encrypted with the server's key in the data
  volume. An admin can turn it off for someone who lost their phone and their recovery codes.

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
