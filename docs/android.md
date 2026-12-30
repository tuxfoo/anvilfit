---
title: Android app
description: Connect Health Connect to your AnvilFit server.
---
# Android app

The app reads Health Connect and sends what you choose to your AnvilFit servers. It needs Android 14 or
newer and no Google services.

It isn't in an app store yet. Download the APK from the
[releases page](https://github.com/tuxfoo/anvilfit/releases) (releases marked pre-release are test
builds), get it from whoever runs your server, or [build it yourself](#build-it-yourself). Each
release lists the APK's SHA-256, to check the download.

Releases are signed with AnvilFit's own key. A build from elsewhere (your server's admin, or one you
built yourself) has a different signature, so Android won't install a release over it: uninstall it
first, then add your accounts again.

## Connect your phone

1. Open the app and choose **Add account**. Enter your server's address, for example `fit.example.com`.
2. Sign in, or create an account if the server allows it.
3. Tick what this account gets from Health Connect, and choose how much history to send.
4. In **Settings → Health Connect**, tap **Choose what to read** (or **Change**). Allow background access and
   access to older data if you want syncing without opening the app and history beyond 30 days.

In your watch's or fitness app's own settings, check that it saves to Health Connect. AnvilFit only sees
what those apps put there.

You can add more than one account. Each starts with 30 days of history selected. Vitals and mindfulness
are off by default; GPS routes are on. Turning a category on can send past entries too. Turning it off
doesn’t erase earlier uploads. What coaches see is a separate choice: open the account in **Settings** and
tap **What my coaches can see**.

Use HTTPS. Plain HTTP on a local network exposes your password and data to others on that network.

## What it does

<p>
  <img src="images/android-today.png" width="220" alt="Today: a message from the coach and calories left">
  <img src="images/android-trends.png" width="220" alt="Trends over 30 days">
  <img src="images/android-tasks.png" width="220" alt="Tasks from the coach, one ticking itself off from steps">
</p>
<p>
  <img src="images/android-conversation.png" width="220" alt="A conversation with the coach">
  <img src="images/android-group-chat.png" width="220" alt="A group chat with comments and reactions">
</p>

<small>Screenshots are from a [demo server](demo-server.md) with made-up data.</small>


- Syncs about every 15 minutes when there's a network, and when you open it. Android may delay this to save battery.
- Lets you add food, water, weight, mood, sleep and workouts by hand. Without a connection they're kept
  on the phone and sent later.
- Shows what's already recorded before you add food, weight or sleep, to help avoid duplicates.
- Shows your day, sleep, heart rate, trends, records, tasks, messages and bookings. Tap an entry to open it:
  a personal record opens the workout it came from, a check-in its measurements, a night its sleep.
- Lets you change a workout's type and title, or delete it, with **⋮** on the workout. This works for workouts
  from other apps too: your change stays in AnvilFit, and the other app keeps its own copy.
  **Undo my changes** goes back to the other app's version.
- Lets you open a food entry (tap it on the day view or under **Eaten today**) to see everything in it and
  change its name, meal, servings, calories and macros, or delete it. Changing servings changes every
  nutrient to match. Entries from other apps can be changed too, the same way as workouts.
- On the home screen, tap a figure to open where it comes from: calories left or eaten opens your food,
  steps your day, workouts the **Workout history** list, sleep your nights.
- Heart rate readings are listed by day under **Weight, mood, sleep, workouts**; tap one to see it on the day's
  chart. On the chart, workouts are hatched and sleep is shaded; tap one to open it. In **Trends**, tap a
  resting heart rate bar to open that day.
- Under **Members**, coaches can create, edit or delete **Coach tasks** and **Announcements** for any mix
  of members and groups. Tap a picture to see it full size. **Coach tasks** also
  shows today’s progress and lets you assign a workout or program. On a member’s day, open a task to see
  results and history or leave a comment. Only the member can record results.
- From **Members** you can also message someone, view workouts, nights and check-ins, and add measurements
  or progress photos for any day. The member is told what you added.
- **Settings → About** shows the app's version and the version of each server your accounts are on.
- Lets you add your own tasks under **Tasks → Your own tasks**.
- Lets you write workouts and programs under **Workout plans**, put them on your tasks for today or other days,
  look up how an exercise is done, and list the equipment you have.
- Lets you change, delete and report messages, and block people. Open the account in **Settings** to unblock
  them, change your password or sign out a lost phone.

Open **Settings → your account → Choose picture** to upload a PNG or JPEG with the system photo picker.
The server crops it to a square for chats, messages and member lists. Your groups, assigned coaches and members,
direct message contacts and admins can see it. Tap **Remove picture** to show initials again.

## Formatting text

In messages, record and day comments, group posts, tasks and announcements, select text or place
the cursor and tap **Bold**, **Italic**, a list button or **Link**. The text shows bold, italic, as a
list or as a link while you write, as on the website: there's no Markdown to learn. Tap the same style
again to remove it from a selection. Links need an address starting with `https://` or `http://`. Tap the eye to preview
the result. Group chat replies stay plain and single-line.

## Pictures and files

In direct messages, comments on records or days, group chat posts and replies, tasks (your own or a
coach’s) and announcements, you can attach **four pictures and files in total**. Tap the paperclip
(**Attach**) and choose pictures, documents, audio or video, several at once if you like. Pictures are
sent as photos (made smaller, with their location removed). Android’s system picker shares only what you
choose. Files upload when you pick them. Tap the × to remove a file from a draft.

- Documents can be PDF, TXT, CSV, DOCX, XLSX, PPTX, ODT, ODS or ODP.
- Audio can be MP3, AAC, M4A, OGG or Opus. Video can be MP4 or WebM.
- Your server checks the contents, the size per file (up to 25 MB) and your remaining storage.

Tap a file’s name to **Open** it in another app or **Save** a copy where you choose.

To put a picture between paragraphs, place the cursor and tap **Picture in text** on the
formatting bar. The picture uploads immediately and appears as [Picture] in the editor. When editing a group
post, choose from the pictures already attached to it. Removing a picture from a task or announcement’s
attachments also removes it from the text.

## Server admin

Open **Settings → your account → Server admin** while online. Only administrators see this option.
Review open and handled reports, search accounts, manage roles and sign-in, remove pictures, check
photo storage or delete accounts. Share a one-time password reset link only with the verified account owner.
You can also issue or revoke invites, assign members or groups to coaches and change entry notifications.

**Server settings** controls registration, bookings, barcode lookup, storage quotas by role
and the size limit for each file (1–25 MB). **Community rules**
lets you publish changes and ask everyone to agree again. Use **Open the website** for branding,
email delivery (SMTP) and map tiles.

## GPS routes

Routes are on for every account unless you turn them off; then the account still gets workout statistics without a map.
Coaches only see routes you share with them. Turning routes back on can also send past routes within your chosen history. Open the app to collect
routes withheld during background sync. Viewing a map can tell the tile provider which area you’re looking at.

Health Connect may ask you to allow routes from other apps one workout at a time, or all at once.

## Write to Health Connect

In **Settings → Write to Health Connect** you can share water, food and mindfulness sessions you enter in
AnvilFit with your other apps. Each has its own switch, and all are off at first. Weight and workouts are
never written. Each switch covers the last 30 days on **all unpaused accounts**, including website
entries. Turning it off leaves earlier writes in Health Connect.

## Notifications

Install a UnifiedPush distributor, for example ntfy from F-Droid, then turn on notifications for the
account in AnvilFit. Notifications say who did what, never the text of a message.

## If data doesn't arrive

Check these in order:

1. **Is it in Health Connect?** In Android's settings, search for Health Connect and look at the data
   there. If it's missing, the app that recorded it isn't saving to Health Connect.
2. **May AnvilFit read it?** In Health Connect's app permissions, AnvilFit needs that kind of data.
3. **Is it ticked for this account?** Open the account in AnvilFit and look at what it gets.
4. **Is the account paused, or signed out?** The app says so on its first screen.
5. **Only when the app is open?** Allow background access in Health Connect, and let AnvilFit run in the
   background in Android's battery settings.
6. **Only the last 30 days?** Allow access to past data in Health Connect, then choose **Send history again…** on the account.

Tap **Sync now** on the home screen. To reread a date range for active accounts, use
**Settings → Health Connect → Sync now…**.

## Build it yourself

You need a JDK (17 or newer), Android SDK platform 37 and the whole repository. Set `ANDROID_HOME`
or put the SDK path in `mobile/local.properties` before building.

```sh
cd mobile
./gradlew :androidApp:assembleDebug
adb install androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

`mobile/README.md` in the repository covers signed release builds and testing on an emulator.

What the app reads and why is in its [privacy policy](privacy-policy.md).
