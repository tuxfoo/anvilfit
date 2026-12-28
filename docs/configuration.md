---
title: Settings
description: The settings in .env and on the Server admin page.
---
# Settings

These are the Docker Compose settings. Run `docker compose up -d` after changing `.env`.
Changes on **Server admin** take effect when saved.

## In `.env`

| Setting | Default | What it does |
|---|---|---|
| `ANVILFIT_DB_PASSWORD` | none, required | The database password. Set it once, before the first start. |
| `ANVILFIT_PUBLIC_URL` | request Host | The address people open, such as `https://fit.example.org`. Passkeys are tied to it, so set it before anyone adds one. |
| `ANVILFIT_BIND` | `0.0.0.0` | The address to listen on. Use `127.0.0.1` behind a proxy on the same machine. |
| `ANVILFIT_HOST_PORT` | `8080` | The port on your machine. |
| `ANVILFIT_TRUST_PROXY` | `false` | Take visitors' addresses from the last address in `X-Forwarded-For`. Only with a proxy in front. |
| `ANVILFIT_REGISTRATION_OPEN` | `false` | Whether anyone may sign up, as a starting value. Once server settings are saved, the saved switch decides. |
| `ANVILFIT_PUSH_CONTACT` | `mailto:admin@example.com` | How push services can reach you: a `mailto:` or `https:` address. |
| `ANVILFIT_PUSH_ALLOW_PRIVATE` | `false` | Allow plain HTTP or push to private addresses, for a ntfy server on your own network. Otherwise leave it off: the server makes requests to those addresses. |
| `ANVILFIT_FOOD_DB_URL` | `https://world.openfoodfacts.org` | Where barcodes are looked up, for example your own mirror. |
| `ANVILFIT_MEDIA_KEY_LOST` | `false` | Start without the old media key, giving up what it protected. See [the lost key](backup.md#if-the-key-is-missing). |
| `ANVILFIT_DEMO` | `false` | Demo mode. **Never on a server with real data.** See [Demo server](demo-server.md). |
| `ANVILFIT_DEMO_TIME_ZONE` | `UTC` | Demo mode only: the time zone the demo gym lives in (for example `Europe/London`), so morning runs happen in the morning there. |

## On the Server admin page

| Section | At first |
|---|---|
| Look of the portal | Name, logo, colour and sign-in text: AnvilFit's own |
| Sign-ups | Closed after the first account |
| Email | Off until you enter an SMTP server |
| Barcode lookups | On |
| Photo storage | 1,024 MB per account including thumbnails and voice notes. Set 0 for unlimited or up to 10,000,000 MB |
| Maps | On, with OpenStreetMap tiles, max zoom 19 (range 1–22) |
| Scheduling and bookings | On |
| Community rules | A default text you can change |

## What the server contacts

- **Open Food Facts** or your configured service receives the barcode on a lookup. Results are reused
  for 30 days, misses for one day. The server can also fetch a photo from the product’s image host.
- **Push services** that members' browsers or phones use, with encrypted notifications.
- **Your mail server**, if you set one up.

Browsers and the Android app load map tiles straight from the tile address, so its operator can see which areas they
look at. Use your own tile server, or turn tiles off, to avoid that. Custom tile URLs
need `{z}`, `{x}` and `{y}` and a credit for the provider. Playing an embedded video also connects
the browser to its host.

## Upload limits

Photos can be up to 15 MB and 50 megapixels, route files 50 MB, and account imports 1 GB
compressed. Voice notes can last up to three minutes. The standard 1 MB request limit applies to
voice uploads. Phone sync batches can be up to 32 MB.
