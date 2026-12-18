# Publishing the Android app: Google Play and F-Droid

Status and checklist for getting the app into Google Play (first) and F-Droid, from the notes of
2026-12-07. Policies change: check each item against the linked Google pages before submitting.

## One app for both stores

The app already avoids Google Play Services, Firebase and ML Kit (barcode scanning is ZXing; push is
UnifiedPush), so the same source can build for both stores. What differs:

| | Google Play | F-Droid |
|---|---|---|
| Built by | us, signed with the upload key | F-Droid's build server, from a tagged commit (reproducible builds let our signature be kept) |
| Proprietary libraries | allowed, but we use none | not allowed: keep it that way |
| Health Connect | the Jetpack client is Apache-2.0; fine for both | fine, but F-Droid flags apps that need a Google-provided app (Health Connect is part of Android 14+; on Android 13 and older it's a Play Store app). Expect an anti-feature note, and the app works without it (manual logging) |
| Tracking/anti-features | Data safety form | Anti-features in metadata: probably none, maybe `NonFreeDep` for Health Connect on Android 13 and older |

## Health Connect (Play policy)

Google's rules: request only the permissions the app's features need, show why in the app, fill in the
Health apps declaration (with its Health Connect questions) in Play Console, and treat the data as personal
and sensitive under the User Data policy (privacy policy, prominent disclosure, no selling, no ads use).

Already in place:
- A rationale screen (`ACTION_SHOW_PERMISSIONS_RATIONALE` and `VIEW_PERMISSION_USAGE` on Android 14+) that says what each kind of data is used for.
- People choose which kinds to read (*Reading N of M kinds of data → Change*); nothing is read until they agree.
- Data goes only to the server the person chose; there are no ads, analytics or third parties.

Each permission and the feature it feeds (every one must show up somewhere, or be dropped):

| Health Connect permission | Shown in |
|---|---|
| Steps, distance, floors, wheelchair pushes | Today tiles (steps, Walked & ran, floors, pushes), coach overview, step tasks |
| Exercise, exercise routes, elevation | Workouts on Today and Log, workout details, route maps |
| Heart rate, resting heart rate | Heart rate page (timeline, zones), workout charts, Today |
| Active and total calories, basal metabolic rate | Calorie target, Calories & weight page, check-ins (BMR) |
| Speed, power, steps cadence, cycling cadence | Workout detail charts |
| Sleep | Sleep page, Today, sleep score |
| Weight, body fat, lean, bone and water mass, height | Check-ins, Calories & weight (trend, adaptive TDEE) |
| Nutrition, hydration | Log, Today (eaten, macros, water) |
| HRV, blood pressure, glucose, oxygen, breathing rate, VO2 max, body and skin temperature | Vitals page |
| ~~Basal body temperature~~ | Dropped (Dec 2026): mainly a fertility measure, and AnvilFit has no cycle tracking. The app doesn't request or read it. |
| Mindfulness | Today tile |
| Read history (older than 30 days) | First import of a person's history (*Send history again*) |
| Read in background | Syncing every few hours without opening the app |
| Write hydration, nutrition, mindfulness | Settings → Write to Health Connect (opt-in, one switch each, requested when turned on) |

To do before submitting:
- [x] Privacy policy for the app: [privacy-policy.md](privacy-policy.md).
- [ ] Publish it (with delete-account.md) at one public address for the project, give that URL in Play Console, and link it from the rationale screen. Check the *under 13* line suits you.

**Why one project address works when every gym hosts its own server:** Google asks about *the app*,
and the app's publisher is the AnvilFit project (whoever owns the Play developer account), not the gyms.
- *Privacy policy URL:* describes what the app does (what it reads, that it sends it only to the server
  the person types in, no ads or tracking) and says each server's operator is responsible for the data
  there. That's [privacy-policy.md](privacy-policy.md), and it's the same for every server.
- *Account deletion URL:* Google accepts a page that explains how to delete an account. It doesn't have
  to be a form that deletes it. [delete-account.md](delete-account.md) explains: open *your* server's
  Account page (or `https://<your server>/#/account?delete=1`), or delete from the app, or ask your
  server's admin. The same page works for every server.
- *Where to host the two pages:* any stable public page will do, for example the source repository's
  pages (GitHub/Codeberg Pages, or the rendered files in the repo) or a small project website. It
  can't be a PDF or a page that requires signing in.
- Each gym can still publish its own privacy terms for its server. That's between the gym and its
  members, and Google doesn't ask for it.
- [ ] Health apps declaration and Data safety form in Play Console (data is collected and sent to a server the person chooses; encrypted in transit; deletable, see below).
- [ ] A short screen recording of the permission flow (Play often asks for one for health permissions).

## Account deletion (Play policy)

Apps that let people create accounts must offer deletion in the app **and** on a web page that works
without the app, and say so in the Data safety form.

- [x] In the app: account → *Remove account from this phone* → *Also delete my account and its data on the server*.
- [x] On the web: every server's Account page, with a direct link `https://<server>/#/account?delete=1`.
- [x] Offer a copy first: *Download a copy* in the delete step (web).
- [x] The page for the Play listing: [delete-account.md](delete-account.md) (publish it on the project site and give that URL in Play Console).
- [x] What's deleted, and that nothing is kept: everything, including reports about or by the person.
- [x] Android: *Download a copy first* in the delete step saves the export zip wherever the person chooses (system save dialog, no storage permission).

## People writing to each other (Play User Generated Content policy)

Comments, messages and announcements are user-generated content, and messages are one-to-one, so Google
requires ways to **report** content and people and to **block** people, easy to find and clearly labelled,
and for people to accept the terms before writing.

- [x] Report a comment or message (*Report* on each one), an announcement, or a person (*Report* on a conversation). Reasons, optional details, a copy of what was written kept with the report.
- [x] Block a person (on a conversation, or ticking *Also block* when reporting). Blocked: their comments, messages and announcements are hidden, notifications from them stop, and neither can message or comment on the other. Unblock on the Account page.
- [x] Admins are told about reports (bell and push) and handle them on the Server admin page: dismiss, remove the content, or remove it and disable the author.
- [x] Android app: *Report* on every message, comment, group post and announcement from someone else, and *Report* or *Block* for a person in their conversation. Unblock in Settings → the account.
- [x] Terms: community rules (default text shipped, admins edit them on Server admin, markdown). Agreed to when signing up (web and app: a required tick box, with the text one tap away). Writing comments, messages or announcements needs agreement (server refuses with `rules_not_accepted`); people who haven't agreed, or agreed before an admin asked everyone again, get the rules once per visit and on their Account page.

## Testers (Play closed testing)

Personal developer accounts created after 13 November 2023 must run a **closed test with at least 12
testers opted in for 14 days in a row** before they can apply for production. Organisation accounts
(which need a D-U-N-S number) are exempt. After the 14 days we still apply for production access, and
Google reviews that.

Options:
1. **Organisation account** (if there's an entity to register): skips the 12 testers; a D-U-N-S number can take a few weeks.
2. **Personal account + 12 testers**. Where to find them:
   - People who already run or want a self-hosted fitness setup: r/selfhosted, r/degoogle, the Gadgetbridge, Bangle.js and Pebble (Rebble) communities, Fediverse (#selfhosted, #FOSS, #fitness), Lemmy.
   - Gyms and coaches interested in owning their members' data.
   - Friends and family: easiest for keeping 12 opted in for the full 14 days.
   - Avoid paid "12 testers" services: Google has rejected production access when testing looks inactive.

### Pitch for testers (draft)

> **Test AnvilFit, a free and open-source fitness app that keeps your data on a server you choose.**
> AnvilFit brings together what your watch, scale and food apps put in Health Connect (steps, sleep,
> heart rate, workouts, weight, food) and shows it on your phone and on the web. Gyms and coaches can run
> it for their members; you can run it at home. No ads, no tracking, no Google services needed, AGPL
> licensed. We need 12 people to keep the test version installed for two weeks so Google will let us
> publish it. Use our demo server with made-up data, or your own. Tell us what breaks.

### Demo server for testers and reviewers

Built: `ANVILFIT_DEMO=true` plus `seed-demo` (nightly), see [demo-server.md](demo-server.md). The sign-in
page says it's a demo that resets every night and lists the shared accounts, which can't be deleted
or locked. Testers can also make their own account.
- [ ] Host it (HTTPS) with the nightly reset, and give the reviewer accounts in Play Console *App access*.

## F-Droid checklist

- [ ] Reproducible release build (pin the toolchain; no build timestamps) so F-Droid can publish with our signature.
- [ ] `fastlane/metadata/android/en-US/` with title, short and full description, screenshots from the emulator with fake data, changelogs per versionCode.
- [ ] Merge request to fdroiddata with the build recipe; anti-feature notes as above.
- [ ] Until then: our own signed APK (and Obtainium), as planned.

## Sources

- [Health Connect policy FAQ](https://support.google.com/googleplay/android-developer/answer/12991134)
- [Publish your health app on Google Play](https://developer.android.com/health-and-fitness/health-connect/publish)
- [Account deletion requirements](https://support.google.com/googleplay/android-developer/answer/13327111)
- [User Generated Content policy](https://support.google.com/googleplay/android-developer/answer/12923286)
- [App testing requirements for new personal developer accounts](https://support.google.com/googleplay/android-developer/answer/14151465)
