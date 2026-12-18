---
title: Install a server
description: Run AnvilFit with Docker Compose.
---
# Install a server

You need a Linux machine with Docker and the Compose plugin, and the AnvilFit source code. The image is
built on your machine the first time, which takes a few minutes.

## 1. Start it

In the folder with the source code:

```sh
cp .env.example .env
openssl rand -base64 24      # prints a password
```

Put that password in `.env` as `ANVILFIT_DB_PASSWORD`, then:

```sh
docker compose up -d --build
```

Open `http://localhost:8080`, or the machine's address from another computer on your network.

## 2. Create your account straight away

**The first account becomes the admin.** Create it before anyone else can reach the server. After that,
sign-ups are closed, and you add people with invite links.

## 3. Save the key

The server makes a key that encrypts photos, voice notes and some secrets. It isn't in the database, and
without it those can't be read. Copy it somewhere safe now:

```sh
docker compose cp server:/var/lib/anvilfit/media.key ./media.key
```

Keep it apart from your database backups. [Back up and update](backup.md) covers the rest.

## 4. Put it on HTTPS

The server speaks plain HTTP. For anything beyond a try on your own computer, put a reverse proxy with
HTTPS in front. Passwords and health data would otherwise cross the network unprotected, and passkeys and
push notifications only work over HTTPS.

With [Caddy](https://caddyserver.com) on the same machine, which gets certificates by itself:

```
fitness.example.org {
    reverse_proxy 127.0.0.1:8080
    header Strict-Transport-Security "max-age=31536000"
}
```

And in `.env`:

```sh
ANVILFIT_BIND=127.0.0.1                          # only the proxy can reach the server
ANVILFIT_TRUST_PROXY=true                        # take visitors' addresses from the proxy
ANVILFIT_PUBLIC_URL=https://fitness.example.org  # the address people open
```

Run `docker compose up -d` again to apply it. Set `ANVILFIT_TRUST_PROXY` only when there really is a proxy:
without one, visitors could fake their address and get around the sign-in limits.

If your proxy limits upload sizes, allow 64 MB, or 1 GB so members can import account exports. In nginx
that's `client_max_body_size 1g;`.

## 5. Set it up

Go through [Look after a server](admin.md): name and logo, email, coaches and invites.

## Look around with made-up data

```sh
docker compose run --rm server seed-fake demo@example.com 'demo password' 120
```

This adds an account with 120 days of made-up data. Use it on a server for trying things out, and delete the
account afterwards. If the server has no accounts yet, create yours first so this one doesn't become the
first. For a public demo, see [Demo server](demo-server.md).

## If it doesn't start

`docker compose ps` shows what's running, and `docker compose logs server` says why the server stopped.

| What you see | What to do |
|---|---|
| `set ANVILFIT_DB_PASSWORD in .env` | Set the password in `.env`. |
| The port is already in use | Set `ANVILFIT_HOST_PORT` to another port in `.env`. |
| Password authentication failed | The password was changed after the first start. The database keeps the one it was created with: put the old one back. |
| It refuses to start because of the media key | The key is missing or different. Put your copy back: see [the lost key](backup.md#if-the-key-is-missing). |
