// SPDX-License-Identifier: AGPL-3.0-or-later
// Food entries: meal grouping, nutrient fields and totals. Mirrors core's Payloads.Nutrition.
import { isoToZoned } from './format';
import type { SyncRecord } from './types';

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
  other?: Record<string, number>;
  [nutrient: string]: unknown;
}

export interface Nutrient { key: string; label: string; unit: string; step: number }

/** Shown on every entry row and in the totals. */
export const MAIN: Nutrient[] = [
  { key: 'proteinG', label: 'Protein', unit: 'g', step: 0.1 },
  { key: 'carbsG', label: 'Carbs', unit: 'g', step: 0.1 },
  { key: 'fatG', label: 'Fat', unit: 'g', step: 0.1 },
  { key: 'fiberG', label: 'Fibre', unit: 'g', step: 0.1 },
  { key: 'sugarG', label: 'Sugar', unit: 'g', step: 0.1 },
];

/** Shown in the entry details and the "more nutrients" part of the form. */
export const MORE: Nutrient[] = [
  { key: 'saturatedFatG', label: 'Saturated fat', unit: 'g', step: 0.1 },
  { key: 'transFatG', label: 'Trans fat', unit: 'g', step: 0.1 },
  { key: 'monounsaturatedFatG', label: 'Monounsaturated fat', unit: 'g', step: 0.1 },
  { key: 'polyunsaturatedFatG', label: 'Polyunsaturated fat', unit: 'g', step: 0.1 },
  { key: 'cholesterolMg', label: 'Cholesterol', unit: 'mg', step: 1 },
  { key: 'sodiumMg', label: 'Sodium', unit: 'mg', step: 1 },
  { key: 'potassiumMg', label: 'Potassium', unit: 'mg', step: 1 },
  { key: 'calciumMg', label: 'Calcium', unit: 'mg', step: 1 },
  { key: 'ironMg', label: 'Iron', unit: 'mg', step: 0.1 },
  { key: 'vitaminAUg', label: 'Vitamin A', unit: 'µg', step: 1 },
  { key: 'vitaminCMg', label: 'Vitamin C', unit: 'mg', step: 0.1 },
  { key: 'caffeineMg', label: 'Caffeine', unit: 'mg', step: 1 },
  { key: 'alcoholG', label: 'Alcohol', unit: 'g', step: 0.1 },
  { key: 'waterMl', label: 'Water content', unit: 'ml', step: 1 },
];

export const ALL_NUTRIENTS = [...MAIN, ...MORE];

/**
 * Daily goals (reach at least) and limits (stay under) for nutrients, from the macro targets.
 * Keyed by payload field.
 */
export function goalsFrom(t: import('./types').MacroTargets | null | undefined): Record<string, { value: number; limit: boolean }> {
  if (!t) return {};
  const out: Record<string, { value: number; limit: boolean }> = {
    proteinG: { value: t.proteinG, limit: false },
    carbsG: { value: t.carbsG, limit: false },
    fatG: { value: t.fatG, limit: false },
  };
  const opt: [string, number | null, boolean][] = [
    ['fiberG', t.fiberG, false], ['sugarG', t.sugarMaxG, true], ['saturatedFatG', t.saturatedFatMaxG, true],
    ['sodiumMg', t.sodiumMaxMg, true], ['cholesterolMg', t.cholesterolMaxMg, true],
    ['caffeineMg', t.caffeineMaxMg, true], ['alcoholG', t.alcoholMaxG, true],
  ];
  for (const [k, v, limit] of opt) if (v != null) out[k] = { value: v, limit };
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

/** Sums every nutrient. Keys a nutrient was never logged for are left out (except kcal and MAIN). */
export function totals(entries: SyncRecord[]): Totals {
  const out: Totals = { kcal: 0 };
  for (const n of MAIN) out[n.key] = 0;
  for (const r of entries) {
    const p = payloadOf(r);
    out.kcal += p.kcal ?? 0;
    for (const n of ALL_NUTRIENTS) {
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
