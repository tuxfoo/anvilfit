// SPDX-License-Identifier: AGPL-3.0-or-later
// Workouts (exercises with targets) and programs (workouts over weeks); see core exercises/Workouts.kt.
import { intlLocale, t } from './i18n.svelte';
import { fromKg, type Units } from './format';
import type { OwnedEquipment } from './types';

export interface ExerciseTarget {
  sets?: number | null; reps?: string | null; weightKg?: number | null; seconds?: number | null; distanceM?: number | null; restSeconds?: number | null;
}
export interface WorkoutItem { exerciseId?: string | null; name: string; target: ExerciseTarget; note?: string | null }
export interface Workout { name: string; description: string; items: WorkoutItem[] }
export interface WorkoutView { id: string; workout: Workout; equipment: string[]; updatedAt: string }
export interface ProgramDay { weekday: number; workoutId: string }
export interface ProgramWeek { days: ProgramDay[]; note?: string | null; deload?: boolean }
/** Every weighted exercise gets [weightKg] heavier each [everyWeeks] weeks; deload weeks don't count. */
export interface Progression { weightKg: number; everyWeeks: number }
export interface Program { name: string; description: string; weeks: ProgramWeek[]; progression?: Progression | null }
export interface ProgramView { id: string; program: Program; updatedAt: string }

export const MAX_ITEMS = 20;
export const MAX_WEEKS = 52;

const n = (v: number, digits = 1) => v.toLocaleString(intlLocale(), { maximumFractionDigits: digits });

/** "1:30" for 90 s, "45 s" under a minute, "1:02:00" past an hour. */
export function clock(seconds: number): string {
  if (seconds < 60) return t('workouts.seconds', { v: seconds });
  const h = Math.floor(seconds / 3600), m = Math.floor((seconds % 3600) / 60), s = seconds % 60;
  const pad = (x: number) => String(x).padStart(2, '0');
  return h ? `${h}:${pad(m)}:${pad(s)}` : `${m}:${pad(s)}`;
}

/** "3 × 8–12 · 12 kg · rest 1:30". */
export function targetText(tg: ExerciseTarget | null | undefined, units: Units): string {
  if (!tg) return '';
  const reps = tg.reps?.replace(/^(\d+)\s*-\s*(\d+)$/, '$1–$2');
  const head = tg.sets && reps ? t('workouts.setsReps', { sets: tg.sets, reps })
    : tg.sets && tg.seconds ? t('workouts.setsTime', { sets: tg.sets, time: clock(tg.seconds) })
    : tg.sets ? t('workouts.sets', { count: tg.sets })
    : reps ? t('workouts.reps', { reps }) : '';
  const parts = [
    head,
    tg.weightKg ? (units === 'IMPERIAL' ? t('units.lb', { v: n(fromKg(tg.weightKg, units)) }) : t('units.kg', { v: n(tg.weightKg) })) : '',
    tg.seconds && !(tg.sets && !reps) ? clock(tg.seconds) : '',
    tg.distanceM ? (units === 'IMPERIAL' ? t('units.mi', { v: n(tg.distanceM / 1609.344, 2) }) : t('units.km', { v: n(tg.distanceM / 1000, 2) })) : '',
    tg.restSeconds ? t('workouts.rest', { time: clock(tg.restSeconds) }) : '',
  ];
  return parts.filter(Boolean).join(' · ');
}

/** The weight closest to [kg] among the member's equipment of [kind] (as core closestWeight). */
export function closestWeight(have: OwnedEquipment[], kind: string, kg: number): number | null {
  let best: number | null = null;
  const consider = (w: number) => { if (best == null || Math.abs(w - kg) < Math.abs(best - kg)) best = w; };
  for (const e of have) {
    if (e.kind !== kind) continue;
    for (const w of e.weightsKg ?? []) consider(w);
    if (e.minKg != null && e.maxKg != null) {
      if (!e.stepKg) consider(Math.min(e.maxKg, Math.max(e.minKg, kg)));
      else for (let w = e.minKg, i = 0; w <= e.maxKg + 1e-9 && i < 500; w += e.stepKg, i++) consider(Math.round(w * 1000) / 1000);
    }
  }
  return best;
}

/** How many increases week [index] (from 0) has had (as core Program.step). */
export function step(p: Program, index: number): number {
  const g = p.progression;
  if (!g || !(g.weightKg > 0)) return 0;
  let counted = 0;
  for (let i = 1; i <= index; i++) if (!p.weeks[i]?.deload) counted++;
  return Math.floor(counted / Math.max(1, g.everyWeeks));
}

export const newWorkout = (): Workout => ({ name: '', description: '', items: [] });
export const newProgram = (weeks = 4): Program => ({ name: '', description: '', weeks: Array.from({ length: weeks }, () => ({ days: [] })) });
