---
title: Security
description: How AnvilFit protects data, and what it leaves to you.
---
# Security

## What the server does

- **Passwords** are stored as bcrypt hashes, and sign-in tokens as SHA-256 hashes. Sessions expire after
  90 days. **Invite links are stored in readable form**, including invites to become a coach.
  Revoke unused links if a backup leaks.
- **Passkeys** work on the website over HTTPS (or localhost) and count as both sign-in steps.
  If you use a password with two-step sign-in, keep the ten recovery codes somewhere safe.
- **Sign-in limits** allow 10 failures per email and address, or 50 per address, in 15 minutes.
  The limit per email across all addresses is 100 in an hour. You can retry when the window ends.
  Wrong two-step codes and failed password checks in account settings share a limit of 10 per account
  per hour. These counters reset when the server restarts.
- **Docker encrypts stored photos, file attachments and voice notes** with a separate key. It also protects authenticator
  secrets and the SMTP password. Outside Docker, set `ANVILFIT_MEDIA_KEY_FILE` to enable encryption. The server
  strips photo metadata, including GPS and camera details.
- **Coaches** need a direct or group assignment to open a member’s records. Members control sharing
  on **Account**. Admins can assign themselves, issue reset links and read reported text.
- The site loads its own scripts and blocks framing. Embedded videos run in separate frames.
- **In Docker the server runs as an ordinary user** with no Linux capabilities and a read-only filesystem
  (it writes only to its keys volume and /tmp), as set in `docker-compose.yml`.
- **Uploads are limited in size,** and photos, voice notes and route files are checked and rebuilt or parsed before use.
  The storage quota (if you set one) is checked as each file is stored, so uploads sent together can't exceed it.
- **File attachments** must match an allowed extension and content signature. The server checks
  UTF-8 text for NULs and common HTML or SVG signatures at the start of the file. For PDFs it
  checks only for a versioned header and an `%%EOF` marker in the last 4 KiB. PDF readers handle
  cross-reference errors, and document streams can contain literal markup. The server limits archive
  expansion and checks Office and OpenDocument package entries. It uses generated IDs for
  storage and cleans filenames for download.
  Authenticated downloads check the current audience and use a fixed MIME type, attachment
  disposition, `nosniff` and private no-store caching. The web app only plays audio and video inline.
  Files retain their contents and metadata. Filenames and post metadata remain readable in the
  database. Format checks don't scan for malware. Only open downloads you trust.
- **Posting is limited** to 120 posts, comments, messages and edits per account in 10 minutes, and 20 reports
  an hour, so one account can't flood a group with messages and notifications. Like the sign-in limits, these
  reset when the server restarts.
- **Profile pictures** are rebuilt as small JPEGs without metadata. Only people who share a group, a coach
  link or a conversation with the owner (and admins) can load them; blocking hides them both ways.
- **Push notifications and notification emails** say who did what. They never contain the text of a message or comment.

## What it doesn't do

- **Health data in the database isn't encrypted,** apart from photos, file attachments and voice notes. Whoever runs the server, or gets
  hold of the machine or a backup, can read it. Use an encrypted disk and protect your backups.
- **It isn't end-to-end encrypted.** Only use a server run by someone you trust.
- **It doesn't do HTTPS itself.** [Put a proxy in front](install.md#4-put-it-on-https).

## A checklist for your server

1. HTTPS works, and port 8080 can't be reached from outside (`ANVILFIT_BIND=127.0.0.1`).
2. Sign-ups are closed unless you want them open.
3. Admins and coaches use a passkey or two-step sign-in.
4. Both keys are [backed up](backup.md), apart from the database backups.
5. The machine and the containers get updates.
6. Demo mode is off.
7. Proxy logs are protected. Private calendar addresses contain the secret in the path.

## Report a problem

If you find a security problem, please tell the project privately, not in a public issue, and don't test on
servers that aren't yours. Include the version and the steps to show it.
