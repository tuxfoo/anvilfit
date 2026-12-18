---
title: Security
description: How AnvilFit protects data, and what it leaves to you.
---
# Security

## What the server does

- **Passwords** are stored as bcrypt hashes, and sign-in tokens as SHA-256 hashes. A copy of the database
  doesn't give anyone a working sign-in.
- **Passkeys and two-step sign-in** are available for every account.
- **Sign-in attempts are limited:** 10 wrong passwords for one email from one address, 50 from one address, or 100
  for one email from anywhere. Then there's a 15-minute wait. Sign-ups and invite and reset links are limited too.
- **Photos and voice notes are encrypted** in the database, with a key kept outside it. Location and camera details are
  removed from photos.
- **Access is checked on every request.** Coaches see only their own members, only what each member shares, and
  that includes photos and totals.
- **Pages only run the server's own scripts,** and other sites can't frame them.
- **Uploads are limited in size,** and photos, voice notes and route files are checked and rebuilt or parsed before use.
- **Notifications and emails** say who did what. They never contain the text of a message or comment.

## What it doesn't do

- **Health data in the database isn't encrypted,** apart from photos and voice notes. Whoever runs the server, or gets
  hold of the machine or a backup, can read it. Use an encrypted disk and protect your backups.
- **It isn't end-to-end encrypted.** Only use a server run by someone you trust.
- **It doesn't do HTTPS itself.** [Put a proxy in front](install.md#4-put-it-on-https).

## A checklist for your server

1. HTTPS works, and port 8080 can't be reached from outside (`ANVILFIT_BIND=127.0.0.1`).
2. Sign-ups are closed unless you want them open.
3. Admins and coaches use a passkey or two-step sign-in.
4. `media.key` is backed up, apart from the database backups.
5. The machine and the containers get updates.
6. Demo mode is off.

## Report a problem

If you find a security problem, please tell the project privately, not in a public issue, and don't test on
servers that aren't yours. Include the version and the steps to show it.
