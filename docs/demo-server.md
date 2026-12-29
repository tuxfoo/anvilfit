# Running a demo server

A public AnvilFit server with made-up people, for app testers, Google Play's reviewers, and anyone
who wants to look around before running their own. It resets every night. **Never put real data on
it**, and never turn demo mode on for a real server: `seed-demo` empties the whole database.

## What it has

`seed-demo` fills the server with a made-up gym, *Demo Gym*:

| Account | Role | What to try |
|---|---|---|
| `admin@demo.example` | admin | Server admin: branding, sign-ups, accounts, reports, community rules |
| `coach@demo.example` | coach | Members, coaching (tasks, groups, announcements), messages |
| `riley@demo.example`, `jordan@demo.example`, `casey@demo.example`, `morgan@demo.example` | members | Today, sleep, heart rate, mood, calories and weight, tasks, messages |

All use the password `anvilfit demo`, and the sign-in page lists them. Each member has 90 days of
fake data from the generator (steps from a watch and a phone, split nights, runs with routes, food,
weigh-ins four days a week), plus evening mood check-ins on most of the last 60 days that follow
how well they slept. There's a group with tasks and past results, a fitness test in parts,
a member's own task, an announcement, a group chat with posts, comments and reactions, messages
and a coach's comment on a workout.

In demo mode the shared accounts can't be deleted or disabled, and nobody can change their password
or add a second step or passkey, so one visitor can't lock the others out. Everything else works,
including writing comments and reporting them. Sign-ups are open, so testers can make their own account
(and try deleting it); addresses at `demo.example` are kept for the shared accounts.

## Try it on your own computer

You need Docker with the Compose plugin; no source code. In an empty folder:

```sh
curl -fsSLO https://raw.githubusercontent.com/tuxfoo/anvilfit/main/docker-compose.yml
curl -fsSL -o .env https://raw.githubusercontent.com/tuxfoo/anvilfit/main/.env.example
```

In `.env`, set `ANVILFIT_DB_PASSWORD` (any password, for example from `openssl rand -base64 24`) and
add these lines:

```sh
ANVILFIT_IMAGE=tuxfoo/anvilfit:dev
ANVILFIT_DEMO=true
ANVILFIT_BIND=127.0.0.1
# Where the demo gym is (UTC if left out): its runs, meals and nights happen in this zone.
ANVILFIT_DEMO_TIME_ZONE=Europe/London
```

Then start it and fill it with the demo gym:

```sh
docker compose -p anvilfit-demo pull
docker compose -p anvilfit-demo up -d
docker compose -p anvilfit-demo run --rm server seed-demo
```

Open http://localhost:8080 and sign in with one of the accounts above. To use the Android app with it,
the phone must reach the computer: an emulator reaches it at `http://10.0.2.2:8080`. Run `seed-demo`
again whenever you want a fresh start, and `docker compose -p anvilfit-demo down -v` to remove it with
all its data.

## Setting it up for others

On its own machine or next to a real server, in a separate directory (its own database). With the
source code, build the image; without it, use the prebuilt image as above (`ANVILFIT_IMAGE`, and
`pull` instead of `--build`):

```sh
cp .env.example .env    # set ANVILFIT_DB_PASSWORD, and:
#   ANVILFIT_DEMO=true
#   ANVILFIT_HOST_PORT=8081          # if 8080 is taken
#   ANVILFIT_PUBLIC_URL=https://demo.example.org
docker compose -p anvilfit-demo up -d --build
docker compose -p anvilfit-demo run --rm server seed-demo
```

Reset it every night with cron on the host (03:00 here):

```
0 3 * * * cd /srv/anvilfit-demo && docker compose -p anvilfit-demo run --rm server seed-demo >/dev/null
```

With the prebuilt image, update it now and then with `docker compose -p anvilfit-demo pull` and
`docker compose -p anvilfit-demo up -d`; the next `seed-demo` fills the new version.

Put it behind HTTPS like any server. Leave push notifications unconfigured, and consider turning off
map tiles (Server admin → Maps) if the demo gets busy, out of fairness to OpenStreetMap.

## For Google Play

In Play Console → *App access*, give the reviewer the server address, `riley@demo.example` (member)
and `coach@demo.example` (coach), and the password.

## Screenshots for the documentation

The pictures in these guides and the README come from a local demo server, never from real data.
With one running and seeded (as above, here on port 8097):

```sh
cd web
node e2e/screenshots.mjs http://127.0.0.1:8097 /tmp/shots
for f in /tmp/shots/*.png; do magick "$f" -strip -colors 256 ../docs/images/$(basename "$f"); done
```

The browser can't reach any other site while it takes them. The Android ones are taken on an emulator
signed in to the same demo server, with the status bar in demo mode
(`adb shell settings put global sysui_demo_allowed 1`), and resized to 540 pixels wide.
