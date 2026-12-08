// SPDX-License-Identifier: AGPL-3.0-or-later
// Scheduling: coaches publish sessions (classes or one-to-one slots); their members book them.
import { auth } from './api';
import type { PersonRef } from './session.svelte';

export interface BookableSession {
  id: string; coach: PersonRef; title: string; description: string; location: string;
  startsAt: string; endsAt: string; capacity: number; booked: number; mine: boolean;
  groupId?: string | null; groupName?: string | null; cancelled: boolean; attendees?: PersonRef[] | null;
}
export interface SessionInput {
  title: string; description: string; location: string; startsAt: string; endsAt: string;
  capacity: number; groupId?: string | null; slotMinutes?: number | null; weeks: number;
}

/** The calendar feed's address for a secret: https for copying, webcal to open a calendar app. */
export function feedUrls(token: string) {
  const https = `${location.origin}/api/v1/calendar/${encodeURIComponent(token)}.ics`;
  return { https, webcal: https.replace(/^https?:/, 'webcal:') };
}

/** Downloads one session as a calendar file (it needs the sign-in, so not a plain link). */
export async function downloadIcs(s: BookableSession) {
  const res = await fetch(`/api/v1/bookings/sessions/${encodeURIComponent(s.id)}/ics`, { headers: auth.token ? { Authorization: `Bearer ${auth.token}` } : {} });
  if (!res.ok) throw new Error(res.statusText);
  const url = URL.createObjectURL(await res.blob());
  const a = Object.assign(document.createElement('a'), { href: url, download: `${s.title.replace(/[^\p{L}\p{N} _-]+/gu, '').trim() || 'session'}.ics` });
  document.body.append(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 10_000);
}
