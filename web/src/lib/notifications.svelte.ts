// SPDX-License-Identifier: AGPL-3.0-or-later
// The bell: unread count (polled) and what each notification says and opens.
import { api, auth } from './api';
import { t, type MessageKey } from './i18n.svelte';
import { isoToZoned } from './format';
import { go } from './router.svelte';
import { session, stopViewing, tz, viewMember, type PersonRef } from './session.svelte';

export interface Notification {
  id: string; type: 'comment' | 'coach_entry' | 'member_entry' | 'task' | 'task_done' | 'reaction' | 'announcement' | 'report' | 'group_chat' | 'record' | 'booking'; member: PersonRef; actor: PersonRef | null;
  recordKind?: string | null; recordId?: string | null; startTime?: string | null;
  count: number; createdAt: string; updatedAt: string; read: boolean;
  /** A group chat's group name. */
  group?: string | null;
}

export const bell = $state<{ unread: number; items: Notification[]; error: string }>({ unread: 0, items: [], error: '' });

let generation = 0;
export function resetBell() {
  ++generation;
  Object.assign(bell, { unread: 0, items: [], error: '' });
}

export async function refreshBell() {
  const token = auth.token;
  if (!token) return false;
  const run = ++generation;
  try {
    const data = await api.get<{ unread: number; items: Notification[] }>('/notifications');
    if (run === generation && token === auth.token) Object.assign(bell, data, { error: '' });
    return true;
  } catch (e) {
    if (run === generation && token === auth.token) bell.error = e instanceof Error ? e.message : t('common.somethingWrong');
    return false;
  }
}

export async function markRead(ids: string[] | 'all') {
  await api.post('/notifications/read', ids === 'all' ? { all: true } : { ids });
  await refreshBell();
}

const name = (p: PersonRef | null) => (p ? p.displayName || p.email : t('notify.someone'));

/** "a workout", "3 foods". */
function thing(kind: string | null | undefined, count: number): string {
  const k = ['exercise_session', 'nutrition', 'body_measurement', 'mood', 'progress_photo', 'meal_plan', 'workout_plan', 'program'].includes(kind ?? '') ? kind! : 'other';
  return t(`notify.thing.${k}` as MessageKey, { count });
}

const BOOKING_KINDS = ['booked', 'unbooked', 'session_cancelled', 'session_moved', 'booking_removed'];

/** One line, from the reader's point of view. */
export function describe(n: Notification): string {
  const me = session.me?.userId;
  const mine = n.member.id === me;
  const kinds = ['exercise_session', 'nutrition', 'sleep_session', 'task', 'day', 'mood', 'fast'];
  const entry = t(`notify.entry.${kinds.includes(n.recordKind ?? '') ? n.recordKind : 'other'}` as MessageKey);
  const actor = name(n.actor), member = name(n.member), count = n.count;
  // Whose entry it is: yours, the actor's own ("their"), or someone else's.
  const whose = mine ? 'Yours' : n.actor?.id === n.member.id ? 'Theirs' : 'Members';
  switch (n.type) {
    case 'comment':
      if (n.recordKind === 'message') return count > 1 ? t('notify.messages', { count, actor }) : t('notify.message', { actor });
      return count > 1 ? t(`notify.comments${whose}`, { count, entry, member }) : t(`notify.comment${whose}`, { actor, entry, member });
    case 'coach_entry':
      return n.recordKind === 'body_measurement'
        ? t('notify.coachCheckIn', { actor, what: thing(n.recordKind, count) })
        : t('notify.coachAdded', { actor, what: thing(n.recordKind, count) });
    case 'task':
      return t('notify.tasks', { actor, count });
    case 'reaction':
      // Members get reactions on their entries (or their comments); coaches only on their own comments.
      return mine ? t('notify.reactionYours', { actor, entry })
        : t(n.actor?.id === n.member.id ? 'notify.reactionCommentTheirs' : 'notify.reactionCommentMembers', { actor, entry, member });
    case 'announcement':
      return t('notify.announcement', { actor });
    case 'task_done':
      return t('notify.taskDone', { member });
    case 'group_chat':
      if (n.group) return count > 1 ? t('notify.chatManyIn', { count, group: n.group }) : t('notify.chatIn', { actor, group: n.group });
      return count > 1 ? t('notify.chatMany', { count }) : t('notify.chat', { actor });
    case 'report':
      return count > 1 ? t('notify.reports', { count }) : t('notify.report');
    case 'record':
      return mine ? t('notify.recordYours', { count }) : t('notify.recordMember', { member, count });
    case 'booking':
      return t(`notify.booking.${BOOKING_KINDS.includes(n.recordKind ?? '') ? n.recordKind : 'other'}` as MessageKey, { actor, count });
    case 'member_entry':
      return n.recordKind === 'body_measurement' ? t('notify.memberCheckIn', { member, what: thing(n.recordKind, count) })
        : n.recordKind === 'mood' ? t('notify.memberMood', { member })
        : t('notify.memberLogged', { member, what: thing(n.recordKind, count) });
  }
}

/**
 * The push wording in the current language, for the service worker (sw.js), which can't read the
 * message files: the same sentences as [describe] for one item, with {actor}, {member}, {entry} and
 * {what} left for it to fill in from the push's facts.
 */
export function pushText(): Record<string, string | Record<string, string>> {
  const v = { actor: '{actor}', member: '{member}', entry: '{entry}', what: '{what}' };
  const entry = ['exercise_session', 'nutrition', 'sleep_session', 'task', 'day', 'mood', 'fast', 'other'];
  const things = ['exercise_session', 'nutrition', 'body_measurement', 'mood', 'progress_photo', 'meal_plan', 'workout_plan', 'program', 'other'];
  return {
    entry: Object.fromEntries(entry.map((k) => [k, t(`notify.entry.${k}` as MessageKey)])),
    thing: Object.fromEntries(things.map((k) => [k, t(`notify.thing.${k}` as MessageKey, { count: 1 })])),
    someone: t('notify.someone'),
    message: t('notify.message', v),
    commentYours: t('notify.commentYours', v), commentTheirs: t('notify.commentTheirs', v), commentMembers: t('notify.commentMembers', v),
    coachCheckIn: t('notify.coachCheckIn', v), coachAdded: t('notify.coachAdded', v),
    task: t('notify.tasks', { ...v, count: 1 }),
    reactionYours: t('notify.reactionYours', v), reactionCommentTheirs: t('notify.reactionCommentTheirs', v), reactionCommentMembers: t('notify.reactionCommentMembers', v),
    announcement: t('notify.announcement', v), taskDone: t('notify.taskDone', v), chat: t('notify.chat', v), report: t('notify.report'),
    recordYours: t('notify.recordYours', { ...v, count: 1 }), recordMember: t('notify.recordMember', { ...v, count: 1 }),
    booking: Object.fromEntries([...BOOKING_KINDS, 'other'].map((k) => [k, t(`notify.booking.${k}` as MessageKey, { ...v, count: 1 })])),
    memberCheckIn: t('notify.memberCheckIn', v), memberMood: t('notify.memberMood', v), memberLogged: t('notify.memberLogged', v),
    test: t('notify.pushTest'),
  };
}

/** Opens what a notification is about: as the member's coach if it's a member's entry. */
export async function openNotification(n: Notification) {
  if (!n.read) {
    const token = auth.token;
    markRead([n.id]).catch((e) => { if (token && token === auth.token) bell.error = e.message; });
  }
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
  if (n.type === 'booking') {
    if (session.viewing) stopViewing();
    go('schedule', ['booked', 'unbooked'].includes(n.recordKind ?? '') ? { tab: 'run' } : {});
    return;
  }
  if (n.recordKind === 'workout_plan' || n.recordKind === 'program') {
    // A copy given to the reader: their own workouts.
    if (session.viewing) stopViewing();
    go('workouts', n.recordKind === 'program' ? { tab: 'programs' } : {});
    return;
  }
  if (n.recordKind === 'meal_plan') {
    // Given to the reader (a member or a coach): their own plans.
    if (session.viewing) stopViewing();
    go('meal-plans');
    return;
  }
  if (n.type === 'record') {
    if (mine && session.viewing) stopViewing();
    else if (!mine && session.viewing?.id !== n.member.id && !await viewMember(n.member)) return;
    go('records');
    return;
  }
  if (mine && session.viewing) stopViewing();
  else if (!mine && session.viewing?.id !== n.member.id && !await viewMember(n.member)) return;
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
