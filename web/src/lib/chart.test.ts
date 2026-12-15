// SPDX-License-Identifier: AGPL-3.0-or-later
import { assert, test } from './testSupport';
import { linear, nearestIndex, niceTicks, tzOffsetMs } from './chart';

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
