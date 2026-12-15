// SPDX-License-Identifier: AGPL-3.0-or-later
import { assert, test } from './testSupport';
import { compare, moodDays, moodStats, sleepGroup, sleepGroups } from './mood';

const mood = (startTime: string, value: number, extra = {}) => ({ id: startTime, startTime, payload: { mood: value, ...extra } });

test('local days have equal weight, optional values count per check-in (MoodTrendsTest)', () => {
  const days = moodDays([
    mood('2026-12-02T22:00:00Z', 5),
    mood('2026-12-01T20:00:00Z', 2, { energy: 2, symptoms: ['Tired'] }),
    mood('2026-12-02T01:00:00Z', 4, { energy: 4, stress: 3, symptoms: ['tired ', 'Headache'] }),
    mood('2026-12-02T02:00:00Z', 6),
  ], 'Pacific/Auckland');
  assert.deepEqual(days.map(d => [d.date, d.avg]), [['2026-12-02', 3], ['2026-12-03', 5]]);
  assert.deepEqual(moodStats(days), { avgMood: 4, avgEnergy: 3, avgStress: 3, checkIns: 3, days: 2,
    symptoms: [{ name: 'Tired', count: 2 }, { name: 'Headache', count: 1 }] });
  assert.deepEqual(moodStats([]), { avgMood: null, avgEnergy: null, avgStress: null, checkIns: 0, days: 0, symptoms: [] });
});

test('comparisons keep the requested order and need two qualifying groups', () => {
  const days = moodDays([1, 2, 3, 4, 5, 6].map(d => mood(`2026-12-0${d}T00:00Z`, d % 2 ? 2 : 5)), 'UTC');
  const kind = (date: string) => Number(date.slice(-2)) % 2 ? 'rest' : 'workout';
  const order = ['workout', 'rest'];
  assert.deepEqual(compare(days, kind, order, 3), [{ label: 'workout', avg: 5, days: 3 }, { label: 'rest', avg: 2, days: 3 }]);
  assert.equal(compare(days.slice(0, 5), kind, order, 3), null);
  const groups = sleepGroups();
  assert.deepEqual([359, 360, 420, 480].map(sleepGroup), groups);
  const slept = new Map([300, 490, 300, 540].map((m, i) => [days[i].date, sleepGroup(m)]));
  assert.deepEqual(compare(days, d => slept.get(d) ?? null, groups),
    [{ label: groups[0], avg: 2, days: 2 }, { label: groups[3], avg: 5, days: 2 }]);
});
