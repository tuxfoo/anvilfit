# AnvilFit app privacy policy

*Applies to the AnvilFit Android app. Last updated 19 December 2026.*

AnvilFit is free, open-source software (AGPL-3.0). The app connects to **AnvilFit servers that you choose**:
usually your gym's or coach's server, or one you run yourself. The AnvilFit project does not run a
service that the app reports to, and it collects nothing from you.

## In short

- You choose which Health Connect data to sync to each server. Maps and optional services are described below.
- The app has no ads, analytics or tracking. It uses libraries including ZXing for barcodes and
  UnifiedPush for notifications. It doesn't require Google Play services or Firebase.
- The AnvilFit project doesn’t sell your data or use it for advertising.
- Each server is run by its operator (for example your gym), who is responsible for your data there.
  Their own privacy terms apply on that server.

## What the app reads, and why

**Health Connect (only with your permission).** If you allow it, the app reads data that your other
apps and devices have saved in Health Connect: activity (steps, distance, floors, wheelchair pushes,
calories), workouts and their routes, heart rate, sleep, body measurements (weight, body fat and
others), nutrition and water, vitals (such as blood pressure, glucose, oxygen, heart-rate variability
and temperature), and mindfulness sessions. Android's permission screen lists each kind, and you can
grant or remove any of them at any time. The in-app rationale screen says what each kind is used for.

Your server receives the entries you select, including their source app. Assigned coaches can see
most categories by default. Review this in the app under **Settings → your account → What my coaches can
see**, or on the website’s **Account** page. These choices are
separate from what the phone sends. The server operator can access the database.

With background access, the app checks Health Connect about every 15 minutes when connected.
Permission for older data lets it read beyond 30 days when you add an account, enable more
categories or ask to send history again.

**Writing to Health Connect (off unless you turn it on).** In the app's Settings you can turn on
writing water, food (calories and nutrients) and mindfulness sessions to Health Connect, each on its
own. Each switch covers **all unpaused accounts**, including entries made on the website.
Other apps with read permission can see these entries. Writing requires Android permission for each
kind. Only entries from the last 30 days are written, including edits and deletions in that window.
Turning it off stops new writes. Previous entries stay in Health Connect until you delete them there. The app never writes weight, workouts or anything else.

**Workout routes** (the GPS track of a run or ride) are sent only if you turn on *GPS routes of
workouts* for that account. The app doesn't use your phone's location itself.

**Maps and videos.** Opening a workout map can fetch tiles directly from the provider chosen
by your server (OpenStreetMap by default). It sees your IP address and the map areas requested.
Opening a video link takes you to the video provider.

**Camera (only when you scan).** Used to scan food barcodes. Frames are read on the phone to find the
barcode and are not stored or sent. For a lookup the app sends the barcode to your server. The server may ask
Open Food Facts or its configured alternative for the product and fetch a product photo.

**Microphone (only when you record).** Used to record voice notes in messages, comments and group posts
for up to 2 minutes 58 seconds each. Nothing is recorded until you tap the button. The recording is kept in the app's temporary
files until you discard it or upload it. When you send it, the server stores it for playback in that thread.

**Notifications (optional).** If you turn them on, your server sends notifications (comments,
messages, tasks) through the UnifiedPush distributor you choose, such as ntfy. They're encrypted
between your server and the phone. Your server gets the delivery address and encryption keys.
The distributor handles delivery and can see when notifications arrive.

**What you enter.** Sign-in details, your device label (including phone model), time zone, entries
and photos you upload go to the selected server. Messages go to the other participant and group
posts to the group and its coaches. Admins can read reported text and see who reported it.
If you enable email notifications, your server uses its mail provider to deliver them.

## What's stored on the phone

Your sign-in token for each server (encrypted with the Android Keystore), your choices for each
account, and a local database of synced records and pending uploads. The database doesn’t have separate
app-level encryption. Android cloud backup is disabled. Removing an account clears its settings,
records and pending uploads. Shared sync information can remain, including Health Connect IDs,
entry times and titles of workouts waiting for route permission.

## Sending and security

Server connections default to HTTPS. The app warns about plain `http://` and restricts it to local
network addresses. On HTTP, others on the network could read your password and health data.

## Your choices

- Change what each account receives at any time (account → *What this account gets from Health Connect*),
  or pause syncing. Pausing stops transfers during sync. The phone can still read and queue data.
  Entries still waiting to be sent follow your new choices. Earlier uploads aren’t erased.
- Remove Health Connect permissions in Android's settings.
- Download an export. The website can import [selected data](members.md#take-your-data-with-you).
- Delete your server account from the app or the server's website. See
  [Delete your AnvilFit account](delete-account.md).

## Children

AnvilFit is not meant for children under 13. Gyms that run a server decide who may join it.

## Changes and contact

Changes to this policy are published with the app's source code, and the date above is updated. For
questions about the app, contact the project through its source repository. For questions about your
data on a server, contact that server's operator (for example your gym).
