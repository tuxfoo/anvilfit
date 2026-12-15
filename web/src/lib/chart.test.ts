// SPDX-License-Identifier: AGPL-3.0-or-later
import { assert, test } from './testSupport';
import { sampleLine, linePath, workoutGap, linear, nearestIndex, niceTicks, tzOffsetMs } from './chart';

test('chart scales handle flat ranges, inverted axes and decimal ticks', () => {
  assert.equal(linear(2, 2, 0, 100)(2), 50);
  assert.equal(linear(0, 4, 100, 0)(1), 75);
  assert.deepEqual(niceTicks(-0.21, 0.21), [-0.2, -0.1, 0, 0.1, 0.2]);
});

test('nearest sample handles empty series and points outside the chart', () => {
  const nearest = (v: number) => nearestIndex([10, 15, 30], x => x, v);
  assert.deepEqual([-10, 14, 15, 28, 40].map(nearest), [0, 1, 1, 2, 2]);
  assert.equal(nearestIndex([], () => 0, 0), -1);
});

test('offsets exclude fractional seconds even before the epoch', () => {
  assert.equal(tzOffsetMs('UTC', -1), 0);
  assert.equal(tzOffsetMs('Asia/Kathmandu', Date.parse('2026-01-01T00:00:00.456Z')), 345 * 60000);
});

test('pixel columns keep endpoints and both extrema in their original order', () => {
  const sample = (vs: number[]) => sampleLine(vs, () => 1, v => v);
  assert.deepEqual(sample([]), []);
  assert.deepEqual(sample([5, 9, 8, 1, 4, 6]), [5, 9, 1, 6]);
  assert.deepEqual(sample([5, 1, 8, 9, 4, 6]), [5, 1, 9, 6]);
  assert.deepEqual(sample([5, 5, 5]), [5, 5]);
  assert.deepEqual(sampleLine([0, 1, 2, 3, 4, 5], v => v / 3, v => v), [0, 2, 3, 5]);
});

test('a single pixel can contain isolated readings and several workout zones', () => {
  const gap = (a: number, b: number) => b - a > 15;
  const pts = sampleLine([0, 1, 2, 3, 4, 5, 30, 60, 65], () => 0, () => 1,
    (a, b) => gap(a, b) || (a < 3 && b >= 3));
  assert.deepEqual(pts, [0, 2, 3, 5, 30, 60, 65]);
  assert.equal(linePath(pts, x => x, () => 1, gap).match(/M/g)?.length, 3);
});

test('workout hover preserves the first reading on ties and handles sparse watches', () => {
  const pts = [0, 1, 1, 3, 3];
  assert.deepEqual([1, 2, 4].map(t => nearestIndex(pts, x => x, t, true)), [1, 1, 3]);
  assert.equal(workoutGap([0, 2, 4, 900].map(s => ({ s }))), 120);
  assert.equal(workoutGap([0, 100, 160].map(s => ({ s }))), 300);
});
