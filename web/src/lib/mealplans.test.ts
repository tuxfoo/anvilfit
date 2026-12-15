// SPDX-License-Identifier: AGPL-3.0-or-later
import { assert, test } from './testSupport';
import { dayName, loggedName, totalsOf } from './mealplans';

const oats = { name: 'Oats', amount: '60 g', kcal: 230, proteinG: 8, carbsG: 40, fatG: 4 };

test('only reported amounts count towards plan totals (MealPlansTest)', () => {
  assert.deepEqual(totalsOf([oats, { name: 'Coffee' }]), { kcal: 230, proteinG: 8, carbsG: 40, fatG: 4 });
  assert.deepEqual(totalsOf([oats, { name: 'Milk', kcal: null, proteinG: 2.5 }]), { kcal: 230, proteinG: 10.5, carbsG: 40, fatG: 4 });
  assert.equal(dayName(true, 0), 'Monday');
  assert.equal(dayName(false, 2), 'Day 3');
});

test('logged names omit blank portions', () => {
  assert.equal(loggedName(oats), 'Oats (60 g)');
  assert.equal(loggedName({ ...oats, amount: ' ' }), 'Oats');
});
