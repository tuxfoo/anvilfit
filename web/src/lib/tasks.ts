// SPDX-License-Identifier: AGPL-3.0-or-later
// Daily tasks a coach sets for members and groups.
import type { PersonRef } from './session.svelte';

export type Repeat = 'ONCE' | 'DAILY' | 'WEEKDAYS';
export interface AutoCheck { kind: 'steps' | 'workout'; target?: number | null }
export interface GroupRef { id: string; name: string }
export interface Task {
  id: string; title: string; details: string | null; createdBy: PersonRef | null; member: PersonRef | null; group: GroupRef | null;
  date: string; repeat: Repeat; until: string | null; auto: AutoCheck | null;
  /** Everyone it's for: named members and groups. */
  members?: PersonRef[]; groups?: GroupRef[];
}
export interface TaskDay { id: string; task: Task; day: string; done: boolean; auto: boolean; doneAt?: string | null; progress?: number | null; streak?: number | null }
export interface Group { id: string; name: string; members: PersonRef[] }
export interface TaskProgress { task: Task; day: string; done: PersonRef[]; notDone: PersonRef[]; streaks?: Record<string, number> }

export const repeatLabel = (t: Task) =>
  t.repeat === 'DAILY' ? 'Every day' : t.repeat === 'WEEKDAYS' ? 'Weekdays' : `On ${t.date}`;

export const autoLabel = (a: AutoCheck | null) =>
  !a ? null : a.kind === 'steps' ? `Ticks itself at ${a.target?.toLocaleString()} steps` : 'Ticks itself when a workout is logged';

/** An announcement. A member reading it sees [group] (the group of theirs it came through, null if sent to them by name). */
export interface Announcement {
  id: string; author: PersonRef | null; body: string; createdAt: string; editedAt?: string | null;
  group: GroupRef | null; members: PersonRef[]; groups: GroupRef[];
}

/** "12-week program, Sam and 2 others" for a list of who something is for. */
export function audienceLabel(members: PersonRef[] = [], groups: GroupRef[] = []): string {
  const names = [...groups.map((g) => g.name), ...members.map((m) => m.displayName || m.email)];
  if (names.length <= 3) return names.join(', ');
  return `${names.slice(0, 2).join(', ')} and ${names.length - 2} more`;
}
