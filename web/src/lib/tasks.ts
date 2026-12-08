// SPDX-License-Identifier: AGPL-3.0-or-later
// Tasks a coach sets for members and groups, and members' own tasks.
import type { PersonRef } from './session.svelte';
import { num, type Units } from './format';
import { intlLocale, t as tr, type MessageKey } from './i18n.svelte';

export type Repeat = 'ONCE' | 'DAILY' | 'WEEKDAYS' | 'WEEKLY' | 'DAYS';
export type MeasureKind = 'time' | 'reps' | 'distance' | 'weight' | 'number';
/** What the member records. Values are seconds, reps, metres, kg, or [unit]. */
export interface Measure { kind: MeasureKind; unit?: string | null; better: 'higher' | 'lower'; timerSeconds?: number | null }
export interface TaskPart {
  id: string; title: string; details?: string | null; measure?: Measure | null;
  /** From a workout: the library exercise and what to do. */
  exerciseId?: string | null; target?: import('./workouts').ExerciseTarget | null;
}
export interface TaskResult { part: string; value?: number | null }
export interface PastResult { day: string; part: string; value: number }
export interface AutoCheck { kind: 'steps' | 'workout'; target?: number | null }
export interface GroupRef { id: string; name: string }
export interface Task {
  id: string; title: string; details: string | null; createdBy: PersonRef | null; member: PersonRef | null; group: GroupRef | null;
  date: string; repeat: Repeat; until: string | null; auto: AutoCheck | null;
  /** Everyone it's for: named members and groups. */
  members?: PersonRef[]; groups?: GroupRef[];
  weekdays?: number[]; measure?: Measure | null; parts?: TaskPart[]; personal?: boolean;
  /** Picture media ids. */
  photos?: string[];
}
export interface TaskDay {
  id: string; task: Task; day: string; done: boolean; auto: boolean; doneAt?: string | null; progress?: number | null; streak?: number | null;
  results?: TaskResult[]; previous?: Record<string, number>; best?: Record<string, number>;
}
/** A coach's group. [coaches]: its other coaches, besides [createdBy]. Members not assigned to the reader come without an email. */
export interface Group { id: string; name: string; members: PersonRef[]; chatEnabled?: boolean; createdBy?: PersonRef | null; coaches?: PersonRef[] }
export interface TaskProgress { task: Task; day: string; done: PersonRef[]; notDone: PersonRef[]; streaks?: Record<string, number>; results?: Record<string, number> }

/** Short weekday names, Monday first, in the reader's language. */
export const dayNames = () => [1, 2, 3, 4, 5, 6, 7].map((d) =>
  new Date(Date.UTC(2024, 0, d)).toLocaleDateString(intlLocale(), { weekday: 'short', timeZone: 'UTC' }));
const weekdayOf = (iso: string) => ((new Date(`${iso}T12:00:00Z`).getUTCDay() + 6) % 7) + 1;

export const repeatLabel = (t: Task) =>
  t.repeat === 'DAILY' ? tr('tasks.repeat.daily') : t.repeat === 'WEEKDAYS' ? tr('tasks.repeat.weekdays')
    : t.repeat === 'WEEKLY' ? tr('tasks.repeat.weekly', { day: dayNames()[weekdayOf(t.date) - 1] })
      : t.repeat === 'DAYS' ? new Intl.ListFormat(intlLocale(), { style: 'narrow', type: 'unit' }).format((t.weekdays ?? []).map((d) => dayNames()[d - 1])) : tr('tasks.repeat.once', { date: t.date });

/** Streaks count weeks for weekly tasks. */
export const streakLabel = (t: Task, n: number) => tr(t.repeat === 'WEEKLY' ? 'tasks.streakWeeks' : 'tasks.streakDays', { count: n });

export const MEASURE_KINDS: MeasureKind[] = ['time', 'reps', 'distance', 'weight', 'number'];
export const measureLabel = (k: MeasureKind) => tr(`tasks.measure.${k}` as MessageKey);

/** The unit a value is typed in. */
export function inputUnit(m: Measure, units: Units): string {
  switch (m.kind) {
    case 'time': return tr('tasks.unit.time');
    case 'reps': return tr('tasks.unit.reps');
    case 'distance': return units === 'IMPERIAL' ? 'mi' : 'km';
    case 'weight': return units === 'IMPERIAL' ? 'lb' : 'kg';
    default: return m.unit ?? '';
  }
}

/** "1:45", "32 reps", "1.20 km", "60 kg", "12 laps". */
export function formatResult(m: Measure | null | undefined, v: number | null | undefined, units: Units): string {
  if (v == null || !m) return '—';
  switch (m.kind) {
    case 'time': {
      const s = Math.round(v), h = Math.floor(s / 3600), mi = Math.floor((s % 3600) / 60), sec = s % 60;
      return h ? `${h}:${String(mi).padStart(2, '0')}:${String(sec).padStart(2, '0')}` : `${mi}:${String(sec).padStart(2, '0')}`;
    }
    case 'reps': return tr('tasks.repsValue', { count: v });
    case 'distance': return units === 'IMPERIAL' ? `${num(v / 1609.344, 2)} mi` : `${num(v / 1000, 2)} km`;
    case 'weight': return units === 'IMPERIAL' ? `${num(v / 0.45359237, 1)} lb` : `${num(v, 1)} kg`;
    default: return `${Number.isInteger(v) ? num(v) : num(v, 2)} ${m.unit ?? ''}`.trim();
  }
}

/** Parses what the member typed into the stored value, or null if it doesn't make sense. "1:45" or "105" for a time. */
export function parseResult(m: Measure, text: string, units: Units): number | null {
  const t = text.trim().replace(',', '.');
  if (!t) return null;
  if (m.kind === 'time') {
    if (!/^\d+(:\d{1,2}){0,2}(\.\d+)?$/.test(t)) return null;
    return t.split(':').reduce((acc, p) => acc * 60 + Number(p), 0);
  }
  const n = Number(t);
  if (!isFinite(n) || n < 0) return null;
  switch (m.kind) {
    case 'distance': return n * (units === 'IMPERIAL' ? 1609.344 : 1000);
    case 'weight': return units === 'IMPERIAL' ? n * 0.45359237 : n;
    default: return n;
  }
}

/** The value as it would be typed back in (for editing). */
export function resultInput(m: Measure, v: number, units: Units): string {
  if (m.kind === 'time') return formatResult(m, v, units);
  if (m.kind === 'distance') return String(+(v / (units === 'IMPERIAL' ? 1609.344 : 1000)).toFixed(3));
  if (m.kind === 'weight') return String(+(units === 'IMPERIAL' ? v / 0.45359237 : v).toFixed(1));
  return String(v);
}

export const autoLabel = (a: AutoCheck | null) =>
  !a ? null : a.kind === 'steps' ? tr('tasks.autoSteps', { count: a.target ?? 0 }) : tr('tasks.autoWorkout');

/** An announcement. A member reading it sees [group] (the group of theirs it came through, null if sent to them by name). */
export interface Announcement {
  id: string; author: PersonRef | null; body: string; createdAt: string; editedAt?: string | null;
  group: GroupRef | null; members: PersonRef[]; groups: GroupRef[];
  photos?: string[];
}

/** "12-week program, Sam and 2 others" for a list of who something is for. */
export function audienceLabel(members: PersonRef[] = [], groups: GroupRef[] = []): string {
  const names = [...groups.map((g) => g.name), ...members.map((m) => m.displayName || m.email)];
  const list = (xs: string[]) => new Intl.ListFormat(intlLocale(), { style: 'narrow', type: 'unit' }).format(xs);
  if (names.length <= 3) return list(names);
  return tr('tasks.audienceMore', { names: list(names.slice(0, 2)), count: names.length - 2 });
}
