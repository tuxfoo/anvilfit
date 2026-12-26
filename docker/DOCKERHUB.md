# AnvilFit

A privacy-first, self-hostable fitness and health platform. It brings together what members' phones
already record through Health Connect (workouts, heart rate, steps, sleep, body measurements, food)
with check-ins, progress photos, calorie goals, coaching, tasks and messages. Each member chooses
which kinds of records their coaches can see.

This image is the server: the API and the website, in one container. It needs PostgreSQL.

**Not production ready.** AnvilFit is in early development and these images are test builds. Try it
with made-up data (the demo below is the easiest way); don't rely on it for real health data yet.

- Source and issues: https://github.com/tuxfoo/anvilfit
- Documentation: https://tuxfoo.github.io/anvilfit/
- Android app: https://github.com/tuxfoo/anvilfit/releases

## Tags

| Tag | What it is |
|---|---|
| `dev` | The newest commit on `main` that passed all tests. Changes often. |
| `dev-<commit>` | One exact commit, for going back or pinning a test setup. |

There are no release tags (and no `latest`) yet.

## Try the demo

A demo server with a made-up gym: an admin, a coach and four members with 90 days of fake data, all with
the password `anvilfit demo` (the sign-in page lists them). **Demo mode wipes the database** when it's
filled, so use it only on its own.

```sh
mkdir anvilfit-demo && cd anvilfit-demo
curl -fsSLO https://raw.githubusercontent.com/tuxfoo/anvilfit/main/docker-compose.yml
curl -fsSL -o .env https://raw.githubusercontent.com/tuxfoo/anvilfit/main/.env.example
# In .env: set ANVILFIT_DB_PASSWORD, and add:
#   ANVILFIT_IMAGE=tuxfoo/anvilfit:dev
#   ANVILFIT_DEMO=true
#   ANVILFIT_BIND=127.0.0.1
docker compose -p anvilfit-demo pull
docker compose -p anvilfit-demo up -d
docker compose -p anvilfit-demo run --rm server seed-demo
```

Open http://localhost:8080. Run `seed-demo` again for a fresh start;
`docker compose -p anvilfit-demo down -v` removes it. More, including a public demo that resets
nightly: [demo server guide](https://tuxfoo.github.io/anvilfit/demo-server.html).

## Quick start with Docker Compose

Get [`docker-compose.yml`](https://github.com/tuxfoo/anvilfit/blob/main/docker-compose.yml) and
[`.env.example`](https://github.com/tuxfoo/anvilfit/blob/main/.env.example) from the repository,
then:

```sh
cp .env.example .env
# In .env: set ANVILFIT_DB_PASSWORD (openssl rand -base64 24), and add:
#   ANVILFIT_IMAGE=tuxfoo/anvilfit:dev
docker compose pull
docker compose up -d
```

Open http://localhost:8080 and create an account: the first account becomes the server's admin.

For anything beyond trying it out, put it behind a reverse proxy with HTTPS. The
[install guide](https://tuxfoo.github.io/anvilfit/install.html) shows how, and covers backups.

## What to keep

| Volume | Holds | Back up |
|---|---|---|
| `/var/lib/anvilfit` | `media.key` (encrypts photos and voice notes) and `push.key` | Yes, apart from the database backups: without `media.key` photos can't be read |
| PostgreSQL's data | Everything else | Yes, with `pg_dump` |

## Main settings

| Variable | Meaning |
|---|---|
| `ANVILFIT_DB_URL`, `ANVILFIT_DB_USER`, `ANVILFIT_DB_PASSWORD` | The PostgreSQL database |
| `ANVILFIT_PUBLIC_URL` | The address people open, e.g. `https://fit.example.org` (passkeys need it) |
| `ANVILFIT_REGISTRATION_OPEN` | Whether anyone can create an account (the admin can change it later) |
| `ANVILFIT_TRUST_PROXY` | `true` behind a reverse proxy, to see visitors' real addresses |

All settings: [configuration](https://tuxfoo.github.io/anvilfit/configuration.html).

The container runs as an unprivileged user, listens on port 8080 and has a health check (`/health`).
Settings → About on the website shows the version and commit it runs.

## Licence

AGPL-3.0-or-later.
