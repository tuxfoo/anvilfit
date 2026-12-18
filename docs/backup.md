---
title: Back up and update
description: Back up, restore and update an AnvilFit server.
---
# Back up and update

Run these in the folder with your `docker-compose.yml`.

## What to back up

| What | Why |
|---|---|
| The database | Everything people entered, synced or uploaded |
| `media.key` | Photos, voice notes, two-step sign-in and the mail password can't be read without it |
| `push.key` | Without it, people have to turn notifications on again |
| `.env` | Your settings and the database password |

Store the keys somewhere other than the database backups. Then a stolen backup doesn't show anyone's photos.
The rest of the database, including health data, **isn't** encrypted in the backup, so protect those files too.

## Back up

```sh
docker compose exec -T db pg_dump -U anvilfit -Fc anvilfit > anvilfit-$(date +%F).dump
```

The server can keep running. Copy the keys once, after installing:

```sh
docker compose cp server:/var/lib/anvilfit/media.key ./media.key
docker compose cp server:/var/lib/anvilfit/push.key ./push.key
```

To make a database backup every night at 02:30, add this to `crontab -e` (change the two folders, and note
that cron needs `\%` for `%`):

```
30 2 * * * cd /srv/anvilfit && docker compose exec -T db pg_dump -U anvilfit -Fc anvilfit > /srv/backups/anvilfit-$(date +\%F).dump
```

Keep copies on another machine as well, and delete old ones.

## Restore

**This replaces everything in the database.** On a new machine, first [install](install.md) the same version
with your old `.env`.

```sh
docker compose up -d
docker compose stop server
docker compose exec -T db dropdb -U anvilfit anvilfit
docker compose exec -T db createdb -U anvilfit anvilfit
docker compose exec -T db pg_restore -U anvilfit -d anvilfit --exit-on-error < anvilfit-2026-12-31.dump
docker compose run --rm -T --no-deps --entrypoint sh server -c \
  'cd /var/lib/anvilfit && rm -f media.key && umask 077 && cat > media.key' < media.key
docker compose run --rm -T --no-deps --entrypoint sh server -c \
  'cd /var/lib/anvilfit && rm -f push.key && umask 077 && cat > push.key' < push.key
docker compose start server
```

The two long commands write the keys as the server's own user. With `docker compose cp` they would belong to you,
and the server couldn't read them.

Then sign in and open a photo, to check that both the data and the key are right.

## Update

1. Make a backup.
2. Get the new version of the source code.
3. Run `docker compose up -d --build`.

The server updates its database when it starts. There's no way back to an older version except restoring the
backup, so don't skip the first step. Watch `docker compose logs -f server` if it doesn't come back up.

Moving to a new major version of PostgreSQL (such as 17 to 18) needs a backup and a restore: the new version
can't read the old one's files.

## If the key is missing

If the server starts with the media key missing or different, it stops instead of making a new one, and the log
says so. Put your copy back and start it:

```sh
docker compose stop server
docker compose run --rm -T --no-deps --entrypoint sh server -c \
  'cd /var/lib/anvilfit && rm -f media.key && umask 077 && cat > media.key' < media.key
docker compose start server
```

Only if the key is gone for good, set `ANVILFIT_MEDIA_KEY_LOST=true` in `.env` and run `docker compose up -d`.
Photos, voice notes and two-step sign-in from before are lost. Members set up two-step sign-in again, and you enter
the mail password again. Then take the setting out, and back up the new key.
