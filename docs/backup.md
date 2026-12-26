---
title: Back up and update
description: Back up, restore and update an AnvilFit server.
---
# Back up and update

Run these in the folder with your `docker-compose.yml`. Keep keys and dumps outside that folder.
Docker copies the source folder into the build. Use private directories.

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
umask 077
docker compose exec -T db pg_dump -U anvilfit -Fc anvilfit > "$HOME/anvilfit-$(date +%F).dump"
```

The server can keep running. Copy the keys once, after installing:

```sh
mkdir -p -m 700 "$HOME/anvilfit-keys"
docker compose cp server:/var/lib/anvilfit/media.key "$HOME/anvilfit-keys/media.key"
docker compose cp server:/var/lib/anvilfit/push.key "$HOME/anvilfit-keys/push.key"
```

To make a database backup every night at 02:30, add this to `crontab -e` (change the two folders, and note
that cron needs `\%` for `%`):

```
30 2 * * * umask 077 && cd /srv/anvilfit && docker compose exec -T db pg_dump -U anvilfit -Fc anvilfit > /srv/backups/anvilfit-$(date +\%F).dump
```

Keep copies on another machine as well, and delete old ones.

## Restore

**This replaces everything in the database.** Try it on a separate machine first. Use the same
source version and your old `.env`. Keep the server private until the restore finishes. Put the
dump and keys in the locations used above and substitute your dump date below. The commands
stop at the first error. If that happens, keep the server stopped until the restore succeeds.

```sh
(
set -e
dump="$HOME/anvilfit-2026-12-31.dump"
test -s "$HOME/anvilfit-keys/media.key"
test -s "$HOME/anvilfit-keys/push.key"
docker compose build server
docker compose stop server
docker compose up -d --wait db
docker compose exec -T db pg_restore --list < "$dump" > /dev/null
docker compose exec -T db dropdb -U anvilfit anvilfit
docker compose exec -T db createdb -U anvilfit anvilfit
docker compose exec -T db pg_restore -U anvilfit -d anvilfit --exit-on-error < "$dump"
docker compose run --rm -T --no-deps --entrypoint sh server -c \
  'cd /var/lib/anvilfit && rm -f media.key && umask 077 && cat > media.key' < "$HOME/anvilfit-keys/media.key"
docker compose run --rm -T --no-deps --entrypoint sh server -c \
  'cd /var/lib/anvilfit && rm -f push.key && umask 077 && cat > push.key' < "$HOME/anvilfit-keys/push.key"
docker compose up -d server
)
```

Writing the keys as the server’s own user ensures it can read them.

Then sign in, open a photo and check two-step sign-in and email if enabled.
Restoring an older backup can bring back deleted accounts and previously revoked sessions.
Review changes since the backup before reopening access.

## Update

1. Make a backup.
2. Get the new version of the source code.
3. Run `docker compose pull db` for PostgreSQL fixes within the same major version.
4. Run `docker compose up -d --build`.

The server updates its database when it starts. There's no way back to an older version except restoring the
backup, so don't skip the first step. Watch `docker compose logs -f server` if it doesn't come back up.

With the prebuilt image (`ANVILFIT_IMAGE` in `.env`), step 4 is `docker compose pull` and then
`docker compose up -d` instead.

To check which version is running, open Settings → About on the website ([versions](releasing.md)).

Moving to a new major version of PostgreSQL (such as 17 to 18) needs a backup and a restore: the new version
can't read the old one's files.

## If the key is missing

The server checks the key against an encrypted verification value in the database. On the first
start after upgrading an older encrypted database, the server saves that value if the key can
decrypt at least one stored photo, voice note, two-step secret or mail password. Later starts
check only the saved value. If the key is missing or fails the check, startup stops.
To put the key back, run the following commands.

```sh
docker compose stop server &&
docker compose run --rm -T --no-deps --entrypoint sh server -c \
  'cd /var/lib/anvilfit && rm -f media.key && umask 077 && cat > media.key' < "$HOME/anvilfit-keys/media.key" &&
docker compose start server
```

Only if the key is gone for good, set `ANVILFIT_MEDIA_KEY_LOST=true` in `.env` and run `docker compose up -d`.
After one successful start, remove the setting and run `docker compose up -d` again.
The server now checks the replacement key. Back it up and take a new database dump.
Old photos and voice notes remain unreadable. Use recovery codes or ask another admin to turn off
two-step sign-in, then set it up again. Re-enter the mail password.
