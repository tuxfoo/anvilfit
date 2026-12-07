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
| `riley@demo.example`, `jordan@demo.example`, `casey@demo.example`, `morgan@demo.example` | members | Today, sleep, heart rate, calories and weight, tasks, messages |

All use the password `anvilfit demo`, and the sign-in page lists them. Each member has 90 days of
fake data from the generator (steps from a watch and a phone, split nights, runs with routes, food,
weigh-ins four days a week). There's a group with tasks and past results, a fitness test in parts,
a member's own task, an announcement, a group chat with posts, comments and reactions, messages
and a coach's comment on a workout.

In demo mode the shared accounts can't be deleted or disabled, and nobody can change their password
or add a second step or passkey, so one visitor can't lock the others out. Everything else works,
including writing comments and reporting them. Sign-ups are open, so testers can make their own account
(and try deleting it); addresses at `demo.example` are kept for the shared accounts.

## Setting it up

On its own machine or next to a real server, in a separate directory (its own database):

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

Put it behind HTTPS like any server. Leave push notifications unconfigured, and consider turning off
map tiles (Server admin → Maps) if the demo gets busy, out of fairness to OpenStreetMap.

## For Google Play

In Play Console → *App access*, give the reviewer the server address, `riley@demo.example` (member)
and `coach@demo.example` (coach), and the password. See [play-store.md](play-store.md).
