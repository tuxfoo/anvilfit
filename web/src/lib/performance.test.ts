// SPDX-License-Identifier: AGPL-3.0-or-later
import { diaryMeals, loggedFoodSearch } from './diary';
import { memberSearch } from './members';
import { chartDate, periodBars, vitalDots, vitalPath, weightTrendPath } from './trends';
import { assert, record, test } from './testSupport';
import { linear, linePath, sampleLine, nearestIndex, workoutGap } from './chart';
import { groupVitals, vitalPoints } from './vitals';
import { fitZoom } from './map';
import { addDays, dateTime, num } from './format';
import { minutesFromNoon, nights, scoreNights, sleepStats } from './sleep';

function timed<T>(name: string, run: () => T, budget = 500): T {
  const start = performance.now();
  const result = run();
  const ms = performance.now() - start;
  console.log(`${name}: ${ms.toFixed(2)} ms`);
  assert.ok(ms < budget, `${name} exceeded ${budget} ms`);
  return result;
}

test('30 days of five-second heart readings on a phone', () => {
  const count = 30 * 86400 / 5;
  const points = Array.from({ length: count }, (_, i) => ({ t: i * 5000, bpm: 80 + Math.round(20 * Math.sin(i / 50)) }));
  const x = linear(0, count * 5000, 0, 360);
  const y = linear(35, 170, 246, 0);
  const path = timed('heart path', () => {
    const px = (p: typeof points[number]) => x(p.t);
    const gap = (a: typeof points[number], b: typeof points[number]) => b.t - a.t > 900000;
    return linePath(sampleLine(points, px, p => p.bpm, gap), px, p => y(p.bpm), gap);
  });
  assert.ok(path.startsWith('M'));
  assert.equal(path.match(/M/g)?.length, 1);
  // Keep enough points within each column to avoid introducing 15-minute gaps.
  assert.ok(path.length < (360 + 30 * 96) * 4 * 16);
});

test('100 pointer moves across a long workout', () => {
  const pts = Array.from({ length: 10000 }, (_, i) => ({ s: i * 2, v: i % 100 }));
  const found = timed('workout hover', () => {
    const gap = workoutGap(pts);
    return Array.from({ length: 100 }, (_, i) => {
      const s = i * 199;
      const best = pts[nearestIndex(pts, p => p.s, s, true)];
      return Math.abs(best.s - s) <= gap ? best : null;
    });
  });
  assert.equal(found[1]?.s, 198);
});

test('fit a 10,000-point GPS route', () => {
  const route = Array.from({ length: 10000 }, (_, i) => ({ lat: -36 + Math.sin(i / 500) / 100, lon: 174 + i / 50000 }));
  const z = timed('fit route', () => fitZoom(route, 360, 320, 18));
  assert.equal(z, 11);
});

test('group a month of five-minute glucose readings', () => {
  const rows = Array.from({ length: 30 * 288 }, (_, i) => record('vital', new Date(i * 300000).toISOString(), { type: 'BLOOD_GLUCOSE', value: 5 }));
  const groups = timed('group vitals', () => groupVitals(rows.reverse()));
  const glucose = groups.get('BLOOD_GLUCOSE')!;
  assert.equal(glucose.length, rows.length);
  assert.equal(glucose[0].startTime, new Date(0).toISOString());
});

test('score 90 nights including the previous week', () => {
  const nights = Array.from({ length: 97 }, (_, i) => ({
    date: addDays('2026-01-01', i), start: addDays('2026-01-01', i) + 'T10:00:00Z',
    end: addDays('2026-01-01', i) + 'T18:00:00Z', inBedMin: 480, asleepMin: 460, minutes: { awake: 20 }, periods: [],
  }));
  assert.equal(timed('score nights', () => scoreNights(nights, 'Pacific/Auckland')).size, nights.length);
});

test('format a year of daily labels and values', () => {
  const days = Array.from({ length: 365 }, (_, i) => addDays('2026-01-01', i) + 'T00:00:00Z');
  const labels = timed('format days', () => days.map((d, i) => [dateTime(d, 'Pacific/Auckland'), num(i * 10), num(i / 3, 1)]));
  assert.equal(labels.length, 365);
});

test('prepare four charts for a year of daily values', () => {
  const days = Array.from({ length: 365 }, (_, i) => ({
    date: addDays('2026-01-01', i), steps: i * 50, workoutMin: i % 7, waterMl: 0,
    intakeKcal: 1800 + i, targetKcal: 2000, asleepMin: 420 + i % 60,
  }));
  const bars = timed('weekly bars', () => periodBars(days));
  assert.equal(bars.eaten.length, 53);
  assert.equal(bars.eaten[0].value, 1803);
  assert.equal(bars.eaten[52].target, 2000);
  assert.equal(bars.steps[0].value, 175);
  assert.equal(bars.workouts[52].value, null);
  assert.equal(periodBars(days.slice(0, 92)).sleep.length, 92);
});

test('format 180 dates for the energy table', () => {
  const dates = Array.from({ length: 180 }, (_, i) => addDays('2026-01-01', i));
  const labels = timed('energy dates', () => dates.map(chartDate()));
  assert.equal(labels[0], 'Jan 1');
  assert.equal(labels.at(-1), 'Jun 29');
});

test('draw ten years of daily weight trends with missing days', () => {
  const days = Array.from({ length: 3650 }, (_, i) => ({ trendKg: i % 100 === 0 ? null : 75 + Math.sin(i / 50) }));
  const slot = 300 / days.length;
  const path = timed('weight path', () => weightTrendPath(days, slot, i => (i + 0.5) * slot, linear(70, 80, 194, 12)));
  assert.equal(path.match(/M/g)?.length, 37);
  assert.ok(path.match(/[ML]/g)!.length <= 4 * (300 + 37));
  assert.equal(weightTrendPath([{ trendKg: 72 }, { trendKg: null }, { trendKg: 74 }], 0.1,
    i => i * 0.1, kg => kg), 'M0.0,72.0M0.2,74.0');
});

test('prepare 90 staged nights for the sleep charts', () => {
  const tz = 'Pacific/Auckland';
  const records = Array.from({ length: 90 }, (_, i) => {
    const at = (j: number) => new Date(Date.UTC(2026, 2, 1 + i, 10, 5 * j)).toISOString();
    const stages = Array.from({ length: 96 }, (_, j) => ({
      start: at(j), end: at(j + 1), stage: ['deep', 'light', 'rem', 'awake'][j % 4],
    }));
    return record('sleep', at(0), { stages }, at(96));
  });
  const result = timed('sleep trends', () => {
    const list = nights(records, tz);
    const stats = sleepStats(list, tz)!;
    const pivot = stats.pivot;
    const beds = list.map(n => minutesFromNoon(n.start, tz, pivot));
    const wakes = list.map(n => minutesFromNoon(n.end, tz, pivot));
    return { stats, beds, wakes, pivot };
  });
  assert.equal(result.stats.stagedNights, 90);
  assert.equal(result.stats.avgStage.deep, 120);
  assert.equal(result.stats.avgAsleepMin, 360);
  assert.equal(result.wakes[0] - result.beds[0], 480);
  assert.equal(result.beds[0] - result.beds[89], 60);
});

test('convert 90 days of glucose readings without formatting unused tooltips', () => {
  const rows = Array.from({ length: 90 * 288 }, (_, i) =>
    record('vital', new Date(i * 300000).toISOString(), { type: 'BLOOD_GLUCOSE', value: 5 + Math.sin(i / 50) }));
  const points = timed('vital points', () => vitalPoints(rows, 'IMPERIAL'));
  assert.equal(points.length, rows.length);
  assert.equal(points[0].v, 5 * 18.016);
  assert.equal(points[0].v2, null);
});

test('draw and hover 90 days of five-minute glucose readings on a phone', () => {
  const points = Array.from({ length: 90 * 288 }, (_, i) => ({ t: i * 300000, v: 5 + Math.sin(i / 50) }));
  const x = linear(0, points.length * 300000, 0, 300);
  const y = linear(3, 7, 146, 10);
  const path = timed('vital path', () => vitalPath(points, 'v', x, y));
  assert.ok(path.match(/[ML]/g)!.length <= 4 * 300);
  const dots = timed('vital markers', () => vitalDots(points, x, y));
  assert.ok(dots.length < points.length);
  assert.equal(dots[0], points[0]);
  assert.equal(dots.at(-1), points.at(-1));
  const found = timed('vital hover', () =>
    Array.from({ length: 100 }, (_, i) => nearestIndex(points, p => x(p.t), i * 3, true)));
  assert.equal(found[1], 259);
  assert.equal(found[50], 12960);
});

test('keep distinct dots and sample each blood pressure line independently', () => {
  const points = Array.from({ length: 100 }, (_, i) => ({
    t: i / 100, v: i === 10 ? 130 : 120, v2: i === 20 ? 70 : i === 50 ? null : 80,
  }));
  const identity = (v: number) => v;
  const dots = vitalDots(points, identity, identity);
  assert.ok(dots.length < 20);
  for (const i of [0, 10, 20, 50, 99]) assert.ok(dots.includes(points[i]));
  assert.match(vitalPath(points, 'v', identity, identity), /130\.0/);
  assert.match(vitalPath(points, 'v2', identity, identity), /70\.0/);
});

test('search 10,000 coach members as a name is typed', () => {
  const members = Array.from({ length: 10000 }, (_, i) => ({
    id: String(i), displayName: `Member ${i}`, email: `test${i}@example.invalid`, notify: i % 2 === 0,
  }));
  const query = 'Member 9999';
  const { search, matches } = timed('member search', () => {
    const search = memberSearch(members);
    return { search, matches: Array.from(query, (_, i) => search(query.slice(0, i + 1), false)) };
  });
  assert.deepEqual(matches.at(-1), [members[9999]]);
  assert.deepEqual(search(' TEST9999@ ', true), []);
  assert.deepEqual(search(' TEST9998@ ', true), [members[9998]]);
});

test('group a busy food diary and match planned foods', () => {
  const entries = Array.from({ length: 80 }, (_, i) =>
    record('nutrition', new Date(Date.UTC(2025, 0, 1, 8, i)).toISOString(), { name: `Food ${i} (50 g)`, kcal: 100 })).reverse();
  const meals = timed('20 busy diary days', () => Array.from({ length: 20 }, () => diaryMeals(entries, 'UTC')));
  const breakfast = meals[0].find(m => m.meal === 'BREAKFAST')!;
  assert.equal(breakfast.total.kcal, 8000);
  assert.equal(breakfast.items[0], entries.at(-1));
  const planned = Array.from({ length: 80 }, (_, i) => `Food ${i + 40}`);
  const matched = timed('100 meal plans', () => Array.from({ length: 100 }, () => planned.map(loggedFoodSearch(breakfast.items))));
  assert.equal(matched[0].filter(Boolean).length, 40);
  const logged = loggedFoodSearch(breakfast.items);
  assert.equal(logged('FOOD 7'), true);
  assert.equal(logged('food 80'), false);
  assert.equal(logged('50 g'), false);
  assert.equal(loggedFoodSearch([])(''), false);
});
