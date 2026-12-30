---
title: For members
description: Getting started with AnvilFit as a gym member or on your own.
---
# For members

## Get an account

Your gym or coach gives you an invite link or QR code, or the server's address if anyone may sign up.
Open it, enter your email and choose a password of at least 10 characters
(up to 72 bytes, fewer than 72 characters for some alphabets).

Then, in this order:

1. **Settings:** check your time zone and units. Days start and end in your time zone.
   In the Android app they're under **Settings → your account → Units, goals and targets**.
2. On **Today** choose **Set up your goal**, or use **Settings → Set up step by step**.
3. **[Connect the Android app](android.md)** if you have one, so workouts, sleep and steps arrive by themselves.

## Everyday use

**Today** adds up your day: calories eaten against your target, steps, workouts, water and last night's
sleep. See totals and averages for 7, 30 or 90 days, this year or last year.
Log your mood on Today. You can also enable fasting and set a water goal in **Settings**
(in the Android app: **Settings → your account → Units, goals and targets**).

![Today on the website: calories left, a message from the coach and today's tasks](images/web-today.png)

<small>Screenshots are from a [demo server](demo-server.md) with made-up data.</small>


**Log** is where you add food, water, workouts and sleep for any day.

- *Food:* type it in, pick a recent or favourite food, or scan a barcode. Your server can look it up in Open Food Facts.
- *Workouts:* enter one by hand, or import a GPX, TCX, FIT, KML, KMZ or GeoJSON file from a watch or app
  (up to 50 MB per file). You can add a route to a matching workout.
- *Sleep:* add a night or nap that your phone or watch missed. It counts for the day you woke up.

Before adding something, look at the day's list. It may have arrived from another app already.

**Weight & body** holds weight, body fat, tape measurements and progress photos.

**Training** has your **Workout plans** (workouts and programs to follow, written by you or your coach), the
**Exercise library** (how to do each exercise) and your **Personal records**.

The health pages show the details behind Today: **Sleep** (stages, bedtimes and a sleep score),
**Heart rate** (with workouts and sleep marked, and plain-language feedback) and **Calories & weight**.

![Sleep over 30 nights, by stage, with bedtimes and wake-up times](images/web-sleep.png)

![Calories eaten against the target and estimated expenditure, with nutrition for the last 14 days](images/web-energy.png)

On a phone the menu is under **Menu**, top right, and everything fits the narrow screen:

<img src="images/web-phone-today.png" width="300" alt="Today on a phone's browser">

## How the calorie target works

The default **Adaptive** mode starts with your estimated resting needs and activity level.
It can learn from your weight trend and food log after about four weeks. It needs food logged
on at least 14 of the last 21 completed days and a weight trend starting a week before that window.
Your goal and any safety floor adjust the result. Open the breakdown on Today to see the steps.
**Settings** also lets you add all or part of your active calories instead.

Even a partial day counts as logged. Include every meal, estimating amounts if needed.

## Who sees your data

Directly assigned coaches and coaches of your groups can see your profile, goals and most
health records by default. Admins can assign themselves. Whoever runs the server has access
to its database.

Choose what to share before a coach is assigned. Open **Account → Who can see your data** to see who has access.

- Untick categories such as mood or sleep for all your coaches. A coach still sees entries they made for you.
- Share GPS routes (off by default), or share just one from its workout. Shared routes hide the area
  around each end by default (200 m), every time you pass through it.
- Share all progress photos or leave the default so each coach sees only those they took for you.

Coaches can comment, give you tasks and add check-ins and progress photos for you at any time; you get a notification when they do. They can’t edit your own logged records.
They can manage your **Meal plans**. Check task progress too. Automatic tasks can show your steps
or workout count.

## Messages, groups and bookings

On the web, go to **Account → Profile picture**, choose a PNG or JPEG, check the preview and select **Save**.
On Android, choose a photo from your gallery. The app resizes it and uploads it as a JPEG.
Use **Remove picture** to go back to initials. You, people in your groups, your coaches (or, for a coach,
their members) and admins can see your picture. When a coach stops being yours, they no longer see it,
even in your old messages. If either of you blocks the other, your pictures and your conversation are
hidden from both of you.

![A conversation with a coach](images/web-messages.png)

- **Messages** are between you and a coach. Group chats under **Social** are visible to the group and its coaches.
- **Report** sends admins the reported text and your identity. Blocking someone stops direct
  messages. To remove a coach’s access, ask your admin to check both assignments and groups.
- On **Schedule** you book sessions and cancel them. Subscribe to your private calendar address to have
  bookings appear in your calendar app. Anyone with that address can see them, so keep it private. Create a new address to retire the old one.

## Format text and add pictures

On the web, messages, comments, Social posts, tasks and announcements have a formatting bar, so
you don't need to know Markdown. Select text and choose **B** (bold) or **I** (italic), or start a
**• List** or **1. List**. **Link** turns the selected text into a link.

There are two ways to add a picture:

- **Picture in text** puts it in the text where the cursor is. You can also paste a picture
  (for example a screenshot) or drop one into the text.
- **Attach** adds it under the message instead.

Either way it counts toward the four pictures and files a message can have. On Android, the
formatting bar works the same way.

## Attach pictures and files on the web

Choose **Attach** in Messages, record and day comments, tasks and their comments,
announcements, and Social posts and replies. The picker shows pictures and the file types
below together, and you can choose several at once. Pictures are attached as photos (made
smaller, with their location removed); anything else is attached as a file. You can mix up
to four pictures and files. Each file uses your storage and can be up to 25 MB, or less if
your admin has set a lower limit.

- Documents can be PDF, UTF-8 TXT or CSV, DOCX, XLSX, PPTX, ODT, ODS or ODP.
- Audio can be MP3, M4A, AAC, OGG or Opus. Video can be MP4 or WebM.

Use **Download** to save a copy or **Load player** for audio and video your browser supports.
Check the filename and any personal information in the file before posting. Recipients can
keep downloaded copies even after you delete the post.

## Keep your account safe

On **Account**, add a passkey (sign in with your screen lock) or turn on two-step sign-in. In the Android app,
two-step sign-in is under **Settings → your account**. Store the
recovery codes away from your phone. If you lose a phone, sign it out there under *Where you're signed in*.

On shared computers, use a private window and close it afterwards. Browsers can cache photos and
voice notes. Sign out before leaving.

If your server sends email, confirm your address on **Account** so *Forgot password?* works.
The confirmation link lasts two days and the reset link one hour. If you can’t use email,
ask your admin for a reset link.

## Take your data with you

**Account → Export → Download export** creates a ZIP. Keep it private. Photos, files and voice notes
inside are unencrypted. The [export](export-format.md) omits sign-in details and bookings.

On the other server, use **Account → Import** (up to 1 GB). Choose record types and dates.
Preview sends the whole ZIP to that server. Importing settings also restores the profile picture if present.
You can restore files you uploaded as private downloads under **Account → Import → Show imported files**.
This does not recreate the conversations. Only photos linked to imported records are restored.
If space runs out, free some and import the same ZIP again to restore the missing photos. Importing settings replaces
your preferences, including coach sharing. Repeat imports use the same record IDs. Comments,
voice notes, meal plans, workout templates and programs are for reading only.

To leave, see [Delete your account](delete-account.md).

## Something looks wrong

| What you see | Try |
|---|---|
| A workout shows twice | Two apps may have recorded it. Each entry says which app it came from: delete one. |
| Sleep or a workout is on the wrong day | Check the time zone in Settings. |
| A drive counts as your fastest run | On Personal records, leave that workout out. |
| No calorie target | Finish *Set up your goal*. It needs a profile and a weight. |
| Nothing arrives from your phone | See [Android app: if data doesn't arrive](android.md#if-data-doesnt-arrive). |
