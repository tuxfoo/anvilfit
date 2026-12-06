// SPDX-License-Identifier: AGPL-3.0-or-later
// Daily tasks a coach sets for members and groups.
import type { PersonRef } from './session.svelte';

export type Repeat = 'ONCE' | 'DAILY' | 'WEEKDAYS';
export interface AutoCheck { kind: 'steps' | 'workout'; target?: number | null }
export interface GroupRef { id: string; name: string }
export interface Task {
  id: string; title: string; details: string | null; createdBy: PersonRef | null; member: PersonRef | null; group: GroupRef | null;
  date: string; repeat: Repeat; until: string | null; auto: AutoCheck | null;
}
export interface TaskDay { id: string; task: Task; day: string; done: boolean; auto: boolean; doneAt?: string | null; progress?: number | null; streak?: number | null }
export interface Group { id: string; name: string; members: PersonRef[] }
export interface TaskProgress { task: Task; day: string; done: PersonRef[]; notDone: PersonRef[]; streaks?: Record<string, number> }

export const repeatLabel = (t: Task) =>
  t.repeat === 'DAILY' ? 'Every day' : t.repeat === 'WEEKDAYS' ? 'Weekdays' : `On ${t.date}`;

export const autoLabel = (a: AutoCheck | null) =>
  !a ? null : a.kind === 'steps' ? `Ticks itself at ${a.target?.toLocaleString()} steps` : 'Ticks itself when a workout is logged';
