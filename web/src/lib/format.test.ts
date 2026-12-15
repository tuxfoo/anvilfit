// SPDX-License-Identifier: AGPL-3.0-or-later
import { assert, test } from './testSupport';
import { addDays, distance, duration, fromKg, isoToZoned, toKg, weight, weightChange, workoutTitle, zonedToIso } from './format';

test('weight changes subtract the displayed tenths in the selected units', () => {
  assert.equal(toKg(100, 'IMPERIAL'), 45.359237);
  assert.equal(fromKg(45.359237, 'IMPERIAL'), 100);
  assert.equal(toKg(70, 'METRIC'), 70);
  assert.equal(weight(null, 'METRIC'), '—');
  assert.equal(weight(45.359237, 'IMPERIAL'), '100.0 lb');
  assert.equal(weightChange(86.14, 85.86, 'METRIC'), -0.2);
  assert.equal(weightChange(70.04, 70.01, 'METRIC'), 0);
  assert.equal(weightChange(toKg(120.06, 'IMPERIAL'), toKg(120.34, 'IMPERIAL'), 'IMPERIAL'), 0.2);
  assert.equal(distance(1609.344, 'IMPERIAL'), '1.00 mi');
  assert.equal(distance(1609.344, 'METRIC'), '1.61 km');
});

test('fractional minutes carry into hours', () => {
  assert.equal(duration(119.6), '2 h 0 min');
});

for (const [zone, local, utc] of [
  ['Pacific/Auckland', '2026-09-27T01:59', '2026-09-26T13:59'],
  ['Pacific/Auckland', '2026-09-27T03:00', '2026-09-26T14:00'],
  ['Pacific/Auckland', '2026-04-05T01:59', '2026-04-04T12:59'],
  ['Pacific/Auckland', '2026-04-05T03:00', '2026-04-04T15:00'],
  ['Asia/Kathmandu', '2026-01-01T00:00', '2025-12-31T18:15'],
  ['America/St_Johns', '2026-03-08T01:59', '2026-03-08T05:29'],
  ['America/St_Johns', '2026-03-08T03:00', '2026-03-08T05:30'],
]) {
  test(`${zone} wall time ${local} round trips across date and offset changes`, () => {
    assert.equal(zonedToIso(local, zone), utc + ':00.000Z');
    assert.equal(isoToZoned(utc + ':59.999Z', zone), local);
  });
}

test('both occurrences of a repeated hour share one wall time', () => {
  for (const h of [4, 5]) assert.equal(isoToZoned(Date.UTC(2026, 10, 1, h), 'America/St_Johns'), '2026-11-01T01:30');
  assert.equal(addDays('2024-03-01', -1), '2024-02-29');
});

test('workout titles hide timestamps and repeated exercise labels (WorkoutTitleTest)', () => {
  for (const title of ['20261206-1054', '2026-12-06 10:54', '2026-12-06T10:54:00', '06/12/2026, 10:54', ' 20261206_105400 ', 'running', '  ', null]) {
    assert.equal(workoutTitle(title, 'RUNNING'), '');
  }
  for (const title of [' Fake evening run ', '5x1000', '10 km', '2026']) assert.equal(workoutTitle(title), title.trim());
});
