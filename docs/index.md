---
title: AnvilFit
---
# AnvilFit

AnvilFit is a fitness platform that you, your gym or your coach can host. It brings together what your
phone already records (workouts, heart rate, sleep, steps, food, weight) and lets you decide who sees it.

**It isn't production ready.** AnvilFit is in early development: try it with made-up data, for example
on a [demo server](demo-server.md), but don't rely on it for real health data yet. If you do run it for
real, keep your own backups and expect changes.

## Where to start

| You want to | Read |
|---|---|
| Keep track of your training, food and sleep | [For members](members.md) |
| Connect your phone's health data | [Android app](android.md) |
| Coach people | [For coaches](coaches.md) |
| Run a server for yourself or a gym | [Install a server](install.md) |

## How it fits together

- **A server** stores the data and serves the website. Each server is independent: there is no central
  AnvilFit service. See [what each server contacts](configuration.md#what-the-server-contacts).
- **The website** works in any recent browser, on a phone or a computer. Use it for account, coaching and server settings.
- **The Android app** reads Health Connect, where fitness apps and watches save their data, and sends
  it to the servers you add. It works on phones without Google services.
- **iPhone:** there's no iPhone app yet. You can use the website in Safari and enter things by hand,
  but it can't read Apple Health. To open it like an app, tap Share, then **Add to Home Screen**
  (Android browsers offer the same as **Install app** or **Add to Home screen**). On an iPhone,
  notifications only work when you open the site from the home screen.

Already use an app you like for workouts or food? Keep it. If it saves to Health Connect, its entries
show up in AnvilFit, marked with the app they came from. For anything you have no app for, you can
enter it in AnvilFit itself.

## What you control

- For each server, you tick the kinds of data your phone sends. GPS routes are on unless you turn them off, and coaches see them only if you share them.
- On **Account**, choose which categories of health records your coaches can see.
- You can [export your records and move them](members.md#take-your-data-with-you) to another server.
- You can [delete your account](delete-account.md) yourself.

AnvilFit gives general fitness information. It isn't a medical device and doesn't replace a doctor.
