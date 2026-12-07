// SPDX-License-Identifier: AGPL-3.0-or-later
// The bell: unread count (polled) and what each notification says and opens.
import { api } from './api';
import { isoToZoned } from './format';
import { go } from './router.svelte';
import { session, stopViewing, tz, viewMember, type PersonRef } from './session.svelte';

export interface Notification {
  id: string; type: 'comment' | 'coach_entry' | 'member_entry' | 'task' | 'task_done' | 'reaction' | 'announcement' | 'report' | 'group_chat'; member: PersonRef; actor: PersonRef | null;
  recordKind?: string | null; recordId?: string | null; startTime?: string | null;
  count: number; createdAt: string; updatedAt: string; read: boolean;
}

export const bell = $state<{ unread: number; items: Notification[] }>({ unread: 0, items: [] });

export async function refreshBell() {
  try { Object.assign(bell, await api.get<{ unread: number; items: Notification[] }>('/notifications')); }
  catch { /* offline or signed out: keep what we have */ }
}

export async function markRead(ids: string[] | 'all') {
  await api.post('/notifications/read', ids === 'all' ? { all: true } : { ids });
  await refreshBell();
}

const name = (p: PersonRef | null) => (p ? p.displayName || p.email : 'Someone');
const plural = (n: number, one: string, many = `${one}s`) => (n === 1 ? `a ${one}` : `${n} ${many}`);

function thing(kind: string | null | undefined, n: number): string {
  switch (kind) {
    case 'exercise_session': return plural(n, 'workout');
    case 'nutrition': return n === 1 ? 'a food' : `${n} foods`;
    case 'body_measurement': return n === 1 ? 'a measurement' : `${n} measurements`;
    case 'mood': return n === 1 ? 'how they feel' : `how they feel (${n} times)`;
    case 'progress_photo': return plural(n, 'progress photo');
    default: return plural(n, 'entry', 'entries');
  }
}

/** One line, from the reader's point of view. */
export function describe(n: Notification): string {
  const me = session.me?.userId;
  const mine = n.member.id === me;
  const entry = n.recordKind === 'exercise_session' ? 'workout' : n.recordKind === 'nutrition' ? 'food entry' : n.recordKind === 'sleep_session' ? 'sleep' : n.recordKind === 'task' ? 'task' : n.recordKind === 'day' ? 'day' : n.recordKind === 'mood' ? 'mood check-in' : n.recordKind === 'fast' ? 'fast' : 'entry';
  switch (n.type) {
    case 'comment': {
      if (n.recordKind === 'message') return n.count > 1 ? `${n.count} new messages from ${name(n.actor)}` : `${name(n.actor)} sent you a message`;
      const whose = mine ? 'your' : n.actor?.id === n.member.id ? 'their' : `${name(n.member)}'s`;
      return n.count > 1 ? `${n.count} new comments on ${whose} ${entry}` : `${name(n.actor)} commented on ${whose} ${entry}`;
    }
    case 'coach_entry':
      return n.recordKind === 'body_measurement'
        ? `${name(n.actor)} did a check-in for you (${thing(n.recordKind, n.count)})`
        : `${name(n.actor)} added ${thing(n.recordKind, n.count)} for you`;
    case 'task':
      return n.count > 1 ? `${name(n.actor)} gave you ${n.count} tasks` : `${name(n.actor)} gave you a task`;
    case 'reaction':
      // Members get reactions on their entries (or their comments); coaches only on their own comments.
      return mine ? `${name(n.actor)} reacted to your ${entry}` : `${name(n.actor)} reacted to your comment on ${n.actor?.id === n.member.id ? 'their' : `${name(n.member)}'s`} ${entry}`;
    case 'announcement':
      return `${name(n.actor)} posted an announcement`;
    case 'task_done':
      return `${name(n.member)} ticked off a task`;
    case 'group_chat':
      return n.count > 1 ? `${n.count} new messages in a group chat` : `${name(n.actor)} wrote in a group chat`;
    case 'report':
      return n.count > 1 ? `${n.count} new reports to look at` : 'Someone reported something: have a look';
    case 'member_entry':
      return n.recordKind === 'body_measurement'
        ? `${name(n.member)} did a check-in (${thing(n.recordKind, n.count)})`
        : n.recordKind === 'mood' ? `${name(n.member)} shared how they feel`
        : `${name(n.member)} logged ${thing(n.recordKind, n.count)}`;
  }
}

/** Opens what a notification is about: as the member's coach if it's a member's entry. */
export async function openNotification(n: Notification) {
  if (!n.read) markRead([n.id]).catch(() => {});
  const mine = n.member.id === session.me?.userId;
  if (n.recordKind === 'report') {
    if (session.viewing) stopViewing();
    go('admin', { tab: 'reports' });
    return;
  }
  if (n.recordKind === 'group_chat') {
    if (session.viewing) stopViewing();
    go('groups', n.recordId ? { g: n.recordId } : {});
    return;
  }
  if (n.recordKind === 'message') {
    if (session.viewing) stopViewing();
    go('messages', n.recordId ? { c: n.recordId } : {});
    return;
  }
  if (mine && session.viewing) stopViewing();
  else if (!mine && session.viewing?.id !== n.member.id) await viewMember(n.member);
  if (n.recordKind === 'exercise_session' || n.recordKind === 'nutrition' || n.recordKind === 'sleep_session') {
    const date = n.startTime ? isoToZoned(n.startTime, tz()).slice(0, 10) : undefined;
    go('log', { ...(date ? { date } : {}), ...(n.recordId ? { open: n.recordId } : {}) });
  } else if (n.recordKind === 'mood') {
    go('today', { ...(n.startTime ? { date: isoToZoned(n.startTime, tz()).slice(0, 10) } : {}), ...(n.recordId ? { mood: n.recordId } : {}) });
  } else if (n.recordKind === 'fast') {
    go('today', { ...(n.startTime ? { date: isoToZoned(n.startTime, tz()).slice(0, 10) } : {}), ...(n.recordId ? { fast: n.recordId } : {}) });
  } else if (n.recordKind === 'task' || n.recordKind === 'day') {
    // Their startTime is noon UTC on the member's own day: the UTC date is that day.
    go('today', n.startTime ? { date: n.startTime.slice(0, 10), ...(n.recordKind === 'day' ? { thread: '1' } : {}) } : {});
  } else if (n.recordKind === 'announcement') {
    go('today', n.startTime ? { date: isoToZoned(n.startTime, tz()).slice(0, 10) } : {});
  } else {
    go('checkins');
  }
}
