// SPDX-License-Identifier: AGPL-3.0-or-later
// Meal plans: days of planned meals that repeat; a member follows one at a time.
import type { PersonRef } from './session.svelte';
import type { Meal } from './nutrition';
import { intlLocale, t } from './i18n.svelte';

export interface PlannedFood { name: string; amount?: string | null; kcal?: number | null; proteinG?: number | null; carbsG?: number | null; fatG?: number | null }
export interface PlannedMeal { meal: Meal; items: PlannedFood[]; note?: string | null }
export interface PlanDay { meals: PlannedMeal[]; note?: string | null }
export interface MealPlan { name: string; description: string; days: PlanDay[]; weekdays: boolean }
export interface PlanTotals { kcal: number; proteinG: number; carbsG: number; fatG: number }
export interface MealPlanView {
  id: string; plan: MealPlan; createdBy?: PersonRef | null; active: boolean; startDate?: string | null;
  averageKcal?: number | null; updatedAt: string;
}
export interface PlanDayView { planId: string; name: string; dayIndex: number; days: number; weekdays: boolean; day: PlanDay; totals: PlanTotals }

export const MAX_PLAN_DAYS = 28;

/** "Monday" for a weekly plan, otherwise "Day 3". */
export function dayName(weekdays: boolean, index: number): string {
  if (!weekdays) return t('mealPlans.dayN', { n: index + 1 });
  // 2024-01-01 was a Monday.
  return new Intl.DateTimeFormat(intlLocale(), { weekday: 'long', timeZone: 'UTC' }).format(new Date(Date.UTC(2024, 0, 1 + index)));
}

export function totalsOf(items: PlannedFood[]): PlanTotals {
  const sum = (k: keyof PlanTotals) => items.reduce((a, f) => a + (f[k] ?? 0), 0);
  return { kcal: sum('kcal'), proteinG: sum('proteinG'), carbsG: sum('carbsG'), fatG: sum('fatG') };
}

/** What a planned food is called once logged: "Oats (60 g)". */
export const loggedName = (f: PlannedFood) => (f.amount?.trim() ? `${f.name} (${f.amount})` : f.name);

export const emptyDay = (): PlanDay => ({ meals: [] });
export const newPlan = (): MealPlan => ({ name: '', description: '', days: [emptyDay()], weekdays: false });
