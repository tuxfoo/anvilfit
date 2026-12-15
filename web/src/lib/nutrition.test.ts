// SPDX-License-Identifier: AGPL-3.0-or-later
import { assert, record, test } from './testSupport';
import { energySplit, mealForTime, mealOf, totals, trendTotals } from './nutrition';

const food = (payload: Record<string, unknown>) => record('NUTRITION', '2026-12-01T19:00Z', payload);

test('totals distinguish unreported nutrients from reported zeroes', () => {
  const sum = totals([
    food({ kcal: 120, proteinG: 7.5, carbsG: 9, ironMg: 0, other: { trace: 0.25 } }),
    food({ kcal: 60, proteinG: 1.5, carbsG: 4.5, fatG: 10, ironMg: null, other: { trace: 0.5 } }),
  ]);
  assert.deepEqual(sum, { kcal: 180, proteinG: 9, carbsG: 13.5, fatG: 10, sugarG: 0, fiberG: 0, ironMg: 0, 'other.trace': 0.75 });
  assert.deepEqual(energySplit(sum), { protein: 20, carbs: 30, fat: 50 });
  assert.equal(energySplit(totals([])), null);
});

test('trend totals leave out main nutrients no entry recorded, but keep recorded zeroes', () => {
  const sum = trendTotals([food({ kcal: 120, proteinG: 7.5, sugarG: 0 }), food({ kcal: 60, proteinG: 1.5 })]);
  assert.deepEqual(sum, { kcal: 180, proteinG: 9, sugarG: 0 });
});

test('meal windows use local time unless a meal was specified', () => {
  assert.deepEqual(['03:59', '04:00', '10:30', '11:00', '14:30', '17:00', '21:30'].map(mealForTime),
    ['SNACK', 'BREAKFAST', 'SNACK', 'LUNCH', 'SNACK', 'DINNER', 'SNACK']);
  assert.equal(mealOf(food({ mealType: 'UNKNOWN' }), 'Pacific/Auckland'), 'BREAKFAST');
  assert.equal(mealOf(food({ mealType: 'DINNER' }), 'Pacific/Auckland'), 'DINNER');
});
