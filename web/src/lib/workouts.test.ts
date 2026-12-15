// SPDX-License-Identifier: AGPL-3.0-or-later
import { assert, test } from './testSupport';
import { clock, closestWeight, step, targetText } from './workouts';

test('progression skips deload weeks and starts at the prescribed weight', () => {
  const weeks = [false, false, true, false].map(deload => ({ days: [], deload }));
  const p = { name: 'Test', description: '', weeks, progression: { weightKg: 2.5, everyWeeks: 1 } };
  assert.deepEqual(weeks.map((_, i) => step(p, i)), [0, 1, 1, 2]);
  assert.equal(step({ ...p, progression: null }, 3), 0);
});

test('equipment selection considers fixed weights, increments and continuous ranges', () => {
  const have = [{ kind: 'dumbbell', weightsKg: [10, 12.5] }, { kind: 'dumbbell', minKg: 2, maxKg: 24, stepKg: 2 }];
  assert.equal(closestWeight(have, 'dumbbell', 12.4), 12.5);
  assert.equal(closestWeight(have, 'dumbbell', 40), 24);
  assert.equal(closestWeight(have, 'kettlebell', 12), null);
  assert.equal(closestWeight([{ kind: 'kettlebell', minKg: 4, maxKg: 32 }], 'kettlebell', 7.3), 7.3);
  assert.equal(clock(3720), '1:02:00');
  assert.equal(targetText({ sets: 3, reps: '8-12', weightKg: 12, restSeconds: 90 }, 'METRIC'), '3 × 8–12 · 12 kg · rest 1:30');
});
