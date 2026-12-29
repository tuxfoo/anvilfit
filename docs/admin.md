---
title: Look after a server
description: Everyday tasks for an AnvilFit admin.
---
# Look after a server

All of this is on the **Server admin** page unless it says otherwise.

## First things to set

![The Server admin page: reports, the look of the portal, sign-ups, bookings, barcode lookups and storage](images/web-admin.png)

<small>Screenshots are from a [demo server](demo-server.md) with made-up data.</small>


1. **Look of the portal:** your gym's name, logo, colour and a line for the sign-in page. Coaches can change these too, under **Portal**.
   The name and colour are also used when someone adds the site to a phone's home screen, and a square logo
   (at least 192 pixels) becomes its icon.
2. **Email:** an SMTP server and the public site address for links. With it, members can reset a forgotten password themselves,
   confirm their address and get notifications by email. Send a test before relying on it.
3. **Community rules:** read the default text and make it suit your gym. Everyone agrees to it before they
   write to others.
4. **Your own sign-in:** add a passkey or two-step sign-in on your **Account** page.

## People and roles

| Role | Can do |
|---|---|
| Member | See and enter their own data |
| Coach | Also work with the members assigned to them and the groups they coach |
| Admin | Also run the server |

Admins manage all groups. To open a member’s health pages you still need a coaching assignment. Keep at least one enabled admin.

- **Add people:** use **Invite links** for members or coaches. Links work even when sign-ups are
  closed. Anyone holding the link can use it, so send coach invites privately and revoke spare links.
- **Make someone a coach:** change their role under *Accounts*, then assign members under *Coach assignments*.
- **Someone leaves:** *Disable* signs them out and keeps their data. *Delete* removes the account and
  its [account data](delete-account.md#what-is-deleted). Offer an export first.

## When someone can't sign in

- **Forgotten password:** with email on and their address confirmed, they use *Forgot password?*.
  Emailed links last an hour. Otherwise verify their identity and give them a link from *Accounts*
  privately. It lasts a day. Either type works once and replaces earlier links. Resetting the
  password signs them out everywhere.
- **Lost phone and recovery codes:** *Turn off 2-step* for their account, once you're sure it's really them.
- **Too many attempts:** wait for the [sign-in limit](security.md) to expire. Changing address may not help.

## Reports

Members and coaches can report comments, messages, announcements and people. Read what was written, then
dismiss the report, remove the text, or remove it and disable the author's account. Admins can see who reported it. The reported person isn’t told.
Reports keep a copy of the text, even after removal.

## Regular care

- Check that [backups](backup.md) are being made, and restore one now and then to see that it works.
- [Update](backup.md#update) AnvilFit, PostgreSQL's image and the machine itself.
- Check both direct assignments and group membership when a coach leaves.
- Check **Storage**. Photos, voice notes and attachments count. Members, coaches and admins each have a limit:
  leave coaches or admins empty for the same as the role below, or enter 0 for no limit. Uploads count against
  the account they're stored in, so a coach's photo for a member uses the member's space. Cleanup runs hourly
  for unused files over 24 hours old.
- Under **Storage**, also set the largest file that can be attached, from 1 to 25 MB (default 25 MB).

You're responsible for the health data on your server. Depending on where you are, data protection law (such as
the GDPR) may ask you to tell members what you keep and why.
