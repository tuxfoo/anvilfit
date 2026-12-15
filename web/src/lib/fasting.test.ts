// SPDX-License-Identifier: AGPL-3.0-or-later
import { assert, record, test } from './testSupport';
import { fastStats, hm, hoursBetween, hoursOf, progress, reached } from './fasting';

const start = '2026-12-08T19:00:00Z';
const fast = (end?: string) => record('FAST', start, { goalHours: 16 }, end);

test('elapsed hours accept ISO strings and epoch milliseconds', () => {
  const end = '2026-12-09T03:00:00Z';
  assert.equal(hoursBetween(start, end), 8);
  assert.equal(hoursBetween(Date.parse(start), Date.parse(end)), 8);
  assert.equal(hoursBetween(start, Date.parse(end)), 8);
});

test('progress stays between zero and one, even with a future start', () => {
  const ongoing = fast();
  assert.equal(progress(ongoing, Date.parse('2026-12-08T18:00Z')), 0);
  assert.equal(progress(ongoing, Date.parse('2026-12-09T03:00Z')), 0.5);
  assert.equal(progress(ongoing, Date.parse('2026-12-10T03:00Z')), 1);
  assert.equal(reached(ongoing), false);
});

test('completed fasts allow a minute of tolerance and keep their end time', () => {
  const done = [fast('2026-12-09T10:59Z'), fast('2026-12-09T07:01Z')];
  assert.equal(hoursOf(done[0], 0), 16 - 1 / 60);
  assert.equal(reached(fast('2026-12-09T10:58:59Z')), false);
  assert.deepEqual(fastStats(done), { count: 2, reachedCount: 1, avgHours: 14, longest: 16 - 1 / 60 });
  assert.equal(fastStats([]), null);
  assert.equal(hm(15.999), '16 h');
  assert.equal(hm(15.7, true), '15h 42m');
});
