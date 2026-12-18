# AnvilFit app privacy policy

*Applies to the AnvilFit Android app. Last updated 19 December 2026.*

AnvilFit is free, open-source software (AGPL-3.0). The app connects to **AnvilFit servers that you choose**:
usually your gym's or coach's server, or one you run yourself. The AnvilFit project does not run a
service that the app reports to, and it collects nothing from you.

## In short

- The app sends your data **only to the servers you add**, and only the kinds of data you tick for each one.
- There are no ads, no analytics, no tracking, and no third-party SDKs. The app doesn't use Google Play
  services or Firebase.
- Nothing is sold or shared with anyone else, and nothing is used for advertising.
- Each server is run by its operator (for example your gym), who is responsible for your data there.
  Their own privacy terms apply on that server.

## What the app reads, and why

**Health Connect (only with your permission).** If you allow it, the app reads data that your other
apps and devices have saved in Health Connect: activity (steps, distance, floors, wheelchair pushes,
calories), workouts and their routes, heart rate, sleep, body measurements (weight, body fat and
others), nutrition and water, vitals (such as blood pressure, glucose, oxygen, heart-rate variability
and temperature), and mindfulness sessions. Android's permission screen lists each kind, and you can
grant or remove any of them at any time. The in-app rationale screen says what each kind is used for.

For each account you choose which kinds the app sends. They are shown back to you, and to the coaches
you share them with, on the server's pages: Today, workouts, heart rate, sleep, calories and weight,
vitals and check-ins.

The app reads Health Connect in the background (about every 15 minutes) so the server stays up to date
without you opening the app. With your permission it also reads data older than 30 days, once, to send
your history when you first add an account.

**Writing to Health Connect (off unless you turn it on).** In the app's Settings you can turn on
writing water, food (calories and nutrients) and mindfulness sessions to Health Connect, each on its
own, so other apps on your phone see what you enter in AnvilFit. Android asks for each permission when
you turn it on. Only entries from the last 30 days are written, and edits and deletions in AnvilFit
follow. Turning it off stops new writes; what's already there stays in Health Connect until you delete
it there. The app never writes weight, workouts or anything else.

**Workout routes** (the GPS track of a run or ride) are sent only if you turn on *GPS routes of
workouts* for that account. The app doesn't use your phone's location itself.

**Camera (only when you scan).** Used to scan food barcodes. Frames are read on the phone to find the
barcode and are not stored or sent. Only the barcode number goes to your server, which may look it up
in Open Food Facts (the server's admin can turn that off; your phone never contacts Open Food Facts).

**Microphone (only when you record).** Used to record voice notes in messages and comments, up to three
minutes each. Nothing is recorded until you tap the button. The recording is kept in the app's temporary
files until you send or discard it, then goes to your server, where the people in that conversation can
play it.

**Notifications (optional).** If you turn them on, your server sends notifications (comments,
messages, tasks) through the UnifiedPush distributor you choose, such as ntfy. They're encrypted
end to end between your server and the phone.

**What you enter.** Food, water, weight, mood and other entries you make in the app go to the server
of the account you enter them in.

## What's stored on the phone

Your sign-in token for each server (encrypted with the Android Keystore), your choices for each
account, and a working copy of recent data waiting to be sent or shown. The app excludes itself from
Android's cloud backup. Removing an account from the app deletes its copy on the phone.

## Sending and security

Data goes straight from your phone to the server you added, over HTTPS. The app warns you if you enter
a plain `http://` address, which should only be used on your own home network.

## Your choices

- Change what each account receives at any time (account → *What this account gets from Health Connect*),
  or pause syncing.
- Remove Health Connect permissions in Android's settings.
- Download a copy of your data from a server, and import it into another AnvilFit server.
- Delete your account on a server and everything in it, from the app or the server's website. See
  [Delete your AnvilFit account](delete-account.md).

## Children

AnvilFit is not meant for children under 13. Gyms that run a server decide who may join it.

## Changes and contact

Changes to this policy are published with the app's source code, and the date above is updated. For
questions about the app, contact the project through its source repository. For questions about your
data on a server, contact that server's operator (for example your gym).
