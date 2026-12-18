---
title: Settings
description: The settings in .env and on the Server admin page.
---
# Settings

There are two places. `.env` holds what the server needs to start; run `docker compose up -d` after changing
it. Everything else is on the **Server admin** page and applies immediately.

## In `.env`

| Setting | Default | What it does |
|---|---|---|
| `ANVILFIT_DB_PASSWORD` | none, required | The database password. Set it once, before the first start. |
| `ANVILFIT_PUBLIC_URL` | the address in each request | The address people open, such as `https://fit.example.org`. Passkeys are tied to it, so set it before anyone adds one. |
| `ANVILFIT_BIND` | `0.0.0.0` | The address to listen on. Use `127.0.0.1` behind a proxy on the same machine. |
| `ANVILFIT_HOST_PORT` | `8080` | The port on your machine. |
| `ANVILFIT_TRUST_PROXY` | `false` | Take visitors' addresses from the proxy's `X-Forwarded-For`. Only with a proxy in front. |
| `ANVILFIT_REGISTRATION_OPEN` | `false` | Whether anyone may sign up, as a starting value. Afterwards the switch on Server admin decides. |
| `ANVILFIT_PUSH_CONTACT` | a placeholder | How push services can reach you: a `mailto:` or `https:` address. |
| `ANVILFIT_PUSH_ALLOW_PRIVATE` | `false` | Allow push to private addresses, for a ntfy server on your own network. Otherwise leave it off: the server makes requests to those addresses. |
| `ANVILFIT_FOOD_DB_URL` | Open Food Facts | Where barcodes are looked up, for example your own mirror. |
| `ANVILFIT_MEDIA_KEY_LOST` | `false` | Start without the old media key, giving up what it protected. See [the lost key](backup.md#if-the-key-is-missing). |
| `ANVILFIT_DEMO` | `false` | Demo mode. **Never on a server with real data.** See [Demo server](demo-server.md). |

## On the Server admin page

| Section | At first |
|---|---|
| Look of the portal | Name, logo, colour and sign-in text: AnvilFit's own |
| Sign-ups | Closed after the first account |
| Email | Off until you enter an SMTP server |
| Barcode lookups | On |
| Photo storage | 1,024 MB for each account; 0 means no limit |
| Maps | On, with OpenStreetMap's tiles |
| Scheduling and bookings | On |
| Community rules | A default text you can change |

## What the server contacts

- **Open Food Facts**, with only the barcode, when someone scans a product that nobody here has looked up before.
- **Push services** that members' browsers or phones use, with encrypted notifications.
- **Your mail server**, if you set one up.

Members' browsers load map tiles straight from the tile address, so its operator can see which areas they
look at. Use your own tile server, or turn tiles off, to avoid that.
