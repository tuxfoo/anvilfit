// SPDX-License-Identifier: AGPL-3.0-or-later
import { MEALS, mealOf, payloadOf, totals, type Meal } from './nutrition';
import type { SyncRecord } from './types';

/** Resolve local time just once for each entry without an explicit meal. */
export function diaryMeals(entries: SyncRecord[], tz: string) {
  const buckets = new Map<Meal, SyncRecord[]>(MEALS.map(m => [m.meal, []]));
  for (const r of entries) buckets.get(mealOf(r, tz))?.push(r);
  return MEALS.map(m => {
    const items = buckets.get(m.meal)!;
    items.sort((a, b) => a.startTime.localeCompare(b.startTime));
    return { ...m, items, total: totals(items) };
  });
}

/** Logged names may include an amount. All matches for a planned prefix sort together. */
export function loggedFoodSearch(items: SyncRecord[]) {
  const names = items.map(r => (payloadOf(r).name ?? '').toLowerCase()).sort();
  return (name: string) => {
    const prefix = name.toLowerCase();
    let lo = 0, hi = names.length;
    while (lo < hi) {
      const mid = Math.floor((lo + hi) / 2);
      if (names[mid] < prefix) lo = mid + 1;
      else hi = mid;
    }
    return names[lo]?.startsWith(prefix) ?? false;
  };
}
