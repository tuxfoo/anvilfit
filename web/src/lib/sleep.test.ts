// SPDX-License-Identifier: AGPL-3.0-or-later
import { assert, test } from './testSupport';
import { clockMean, nights, scoreNights, sleepScore, sleepStats, summarize } from './sleep';

// Auckland in December, as in SleepTrendsTest.
const tz = 'Pacific/Auckland';
const at = (day: number, time: string) => new Date(`2026-12-${String(day).padStart(2, '0')}T${time}:00+13:00`).toISOString();
const sleep = (startTime: string, endTime: string, stages: unknown = []) =>
  ({ id: startTime, startTime, endTime, payload: { stages }, provenance: { origin: 'test' } });

test('split nights and naps count towards the local wake date without moving the main sleep', () => {
  const list = nights([sleep(at(2, '02:30'), at(2, '07:00')), sleep(at(1, '23:00'), at(2, '02:00')),
    sleep(at(2, '14:00'), at(2, '14:30')), sleep(at(2, '15:00'), at(2, '15:00'))], tz);
  assert.equal(list.length, 1);
  const [n] = list;
  assert.deepEqual([n.date, n.start, n.end, n.asleepMin, n.periods.length],
    ['2026-12-02', at(1, '23:00'), at(2, '07:00'), 480, 3]);
  assert.deepEqual(n.minutes, {});
});

test('a staged copy wins, with deep and REM measured against sleep and awake against time in bed', () => {
  const start = at(1, '23:00'), end = at(2, '07:00');
  const minute = (m: number) => new Date(Date.parse(start) + m * 60000).toISOString();
  const stages = [
    { startTime: minute(124), endTime: minute(224), stage: 6 },
    { start, end: minute(24), stage: 'awake' },
    { start: minute(24), end: minute(124), stage: 'DEEP' },
    { start: minute(224), end, stage: 4 },
  ];
  const [n] = nights([sleep(start, end), { ...sleep(start, end, stages), id: 'watch' }], tz);
  assert.deepEqual([n.inBedMin, n.asleepMin], [480, 456]);
  assert.deepEqual(n.minutes, { awake: 24, deep: 100, rem: 100, light: 256 });
  const result = sleepScore(n, [], tz);
  assert.equal(result.score, 100);
  assert.deepEqual(result.parts.map(p => p.key), ['duration', 'restorative', 'awake']);
  assert.match(result.parts[1].detail, /44 %/);
  assert.match(result.parts[2].detail, /5 %/);
});

test('partial overlap apportions only the uncovered share of stages', () => {
  const start = at(2, '02:00'), end = at(2, '06:00');
  const [n] = nights([sleep(at(2, '00:00'), at(2, '04:00')), sleep(start, end, [{ start, end, stage: 5 }])], tz);
  assert.deepEqual([n.inBedMin, n.asleepMin, n.minutes.deep], [360, 360, 120]);
});

test('ignore malformed stage data as in core', () => {
  const start = at(1, '23:00'), end = at(2, '07:00');
  for (const stages of [{}, [null, { start, end, stage: 99 }, { start: end, end: start, stage: 1 }]]) {
    assert.deepEqual(summarize(start, end, { stages }), { segments: [], minutes: {}, totalMin: 480, asleepMin: 480 });
  }
});

test('bedtimes straddling midnight average to midnight, opposite times have no mean', () => {
  assert.equal(clockMean([0, 720]), null);
  assert.equal(sleepStats([], tz), null);
  const list = nights([sleep(at(1, '23:00'), at(2, '07:00')), sleep(at(3, '01:00'), at(3, '09:00'))], tz);
  const s = sleepStats(list, tz)!;
  assert.deepEqual([s.pivot, Math.round(s.avgBed!), Math.round(s.avgWake!), s.avgAsleepMin, s.stagedNights], [960, 480, 960, 480, 0]);
  assert.ok(Math.abs(s.bedSpreadMin! - 60) < 1e-9);
});

test('regularity needs three earlier bedtimes in the last week, missing stages are excluded', () => {
  const list = nights([...[1, 2, 3].map(d => sleep(at(d, '22:00'), at(d + 1, '05:30'))),
    sleep(at(4, '23:00'), at(5, '04:30')), sleep(at(12, '23:00'), at(13, '04:30'))], tz);
  const scores = scoreNights(list, tz);
  assert.deepEqual([...scores.values()].map(s => s.score), [100, 100, 100, 55, 50]);
  assert.deepEqual(scores.get('2026-12-05')!.parts.map(p => p.key), ['duration', 'regularity']);
});

test('score details carry rounded minutes into the next hour', () => {
  const [n] = nights([sleep(at(1, '23:00'), '2026-12-02T06:59:36+13:00')], tz);
  assert.match(sleepScore(n, [], tz).parts[0].detail, /^8 h 0 min asleep/);
});
