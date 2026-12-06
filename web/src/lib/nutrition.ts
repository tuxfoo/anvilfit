// SPDX-License-Identifier: AGPL-3.0-or-later
// Food entries: meal grouping, nutrients and totals. The nutrient list comes from the server
// (core's NutrientCatalog via /meta/nutrients), so every client shows the same fields.
import { isoToZoned, num } from './format';
import { session } from './session.svelte';
import type { MacroTargets, Nutrient, NutrientGroup, SyncRecord } from './types';

export type MealType = 'BREAKFAST' | 'LUNCH' | 'DINNER' | 'SNACK' | 'UNKNOWN';
export type Meal = Exclude<MealType, 'UNKNOWN'>;

export const MEALS: { meal: Meal; label: string }[] = [
  { meal: 'BREAKFAST', label: 'Breakfast' },
  { meal: 'LUNCH', label: 'Lunch' },
  { meal: 'DINNER', label: 'Dinner' },
  { meal: 'SNACK', label: 'Snacks' },
];

export interface NutritionPayload {
  kcal: number;
  name?: string;
  mealType?: MealType;
  note?: string;
  servings?: number;
  servingSize?: string;
  other?: Record<string, number>;
  /** Logged for the day and meal without a clock time (startTime is then the meal's typical time). */
  timeUnknown?: boolean;
  /** Media ids (see lib/media.ts). */
  photos?: string[];
  /** The package's barcode (normalised EAN/UPC digits). */
  barcode?: string;
  brand?: string;
  /** Credit lines for photos that came from elsewhere, by media id. */
  photoCredits?: Record<string, string>;
  [nutrient: string]: unknown;
}

/** Typical time of each meal: for entries added to another day, and entries without a clock time. */
export const MEAL_TIMES: Record<Meal, string> = { BREAKFAST: '08:00', LUNCH: '12:30', DINNER: '19:00', SNACK: '15:30' };

export const GROUP_LABELS: Record<NutrientGroup, string> = {
  MACROS: 'Macros', FATS: 'Fats', MINERALS: 'Minerals', VITAMINS: 'Vitamins', OTHER: 'Other',
};

/** Shown on every food row and in the day totals, with shorter labels for table headers. */
export const MAIN_KEYS = ['proteinG', 'carbsG', 'fatG', 'fiberG', 'sugarG'];
const SHORT: Record<string, string> = { proteinG: 'Protein', carbsG: 'Carbs', fatG: 'Fat', fiberG: 'Fibre', sugarG: 'Sugar' };

export const allNutrients = (): Nutrient[] => session.nutrients;
export const nutrient = (key: string) => session.nutrients.find((n) => n.key === key);
export const shortLabel = (n: Nutrient) => SHORT[n.key] ?? n.label;
export const mainNutrients = (): Nutrient[] => MAIN_KEYS.map(nutrient).filter((n): n is Nutrient => !!n);

/** Everything except the main five, grouped for forms and detail lists. */
export function moreByGroup(): { group: NutrientGroup; label: string; items: Nutrient[] }[] {
  const groups: NutrientGroup[] = ['MACROS', 'FATS', 'MINERALS', 'VITAMINS', 'OTHER'];
  return groups
    .map((g) => ({ group: g, label: GROUP_LABELS[g], items: session.nutrients.filter((n) => n.group === g && !MAIN_KEYS.includes(n.key)) }))
    .filter((g) => g.items.length);
}

/** Formats an amount with sensible precision: 152, 13.2, 0.45. */
export const amount = (v: number | null | undefined) =>
  v == null ? '—' : num(v, Math.abs(v) >= 100 ? 0 : Math.abs(v) >= 1 ? 1 : 2);

export type Goal = { value: number; limit: boolean };

/** Daily goals (reach at least) and limits (stay under) by nutrient key, from the macro targets. */
export function goalsFrom(t: MacroTargets | null | undefined): Record<string, Goal> {
  if (!t) return {};
  const out: Record<string, Goal> = {
    proteinG: { value: t.proteinG, limit: false },
    carbsG: { value: t.carbsG, limit: false },
    fatG: { value: t.fatG, limit: false },
  };
  for (const [k, v] of Object.entries(t.goals ?? {})) out[k] = { value: v, limit: false };
  for (const [k, v] of Object.entries(t.limits ?? {})) out[k] = { value: v, limit: true };
  return out;
}

export const payloadOf = (r: SyncRecord) => r.payload as NutritionPayload;

/** Same rule as core's MealType.forTime, for entries that don't say which meal they belong to. */
export function mealForTime(hhmm: string): Meal {
  if (hhmm >= '04:00' && hhmm < '10:30') return 'BREAKFAST';
  if (hhmm >= '11:00' && hhmm < '14:30') return 'LUNCH';
  if (hhmm >= '17:00' && hhmm < '21:30') return 'DINNER';
  return 'SNACK';
}

export function mealOf(r: SyncRecord, tz: string): Meal {
  const t = payloadOf(r).mealType;
  return t && t !== 'UNKNOWN' ? t : mealForTime(isoToZoned(r.startTime, tz).slice(11, 16));
}

export type Totals = Record<string, number>;

/** Sums every nutrient. Nutrients no entry reported are left out (except kcal and the main five). */
export function totals(entries: SyncRecord[]): Totals {
  const out: Totals = { kcal: 0 };
  for (const k of MAIN_KEYS) out[k] = 0;
  for (const r of entries) {
    const p = payloadOf(r);
    out.kcal += p.kcal ?? 0;
    for (const n of session.nutrients) {
      const v = p[n.key] as number | undefined;
      if (v != null) out[n.key] = (out[n.key] ?? 0) + v;
    }
    for (const [k, v] of Object.entries(p.other ?? {})) out[`other.${k}`] = (out[`other.${k}`] ?? 0) + v;
  }
  return out;
}

/** Percent of energy from protein, carbs and fat (4/4/9 kcal per g), or null with nothing logged. */
export function energySplit(t: Totals): { protein: number; carbs: number; fat: number } | null {
  const p = t.proteinG * 4, c = t.carbsG * 4, f = t.fatG * 9;
  const sum = p + c + f;
  if (sum <= 0) return null;
  return { protein: (p / sum) * 100, carbs: (c / sum) * 100, fat: (f / sum) * 100 };
}
