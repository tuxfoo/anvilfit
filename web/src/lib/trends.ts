// SPDX-License-Identifier: AGPL-3.0-or-later
import { linePath, sampleLine } from './chart';
import { intlLocale, t } from './i18n.svelte';
import type { PeriodDay } from './types';

/** Reuse one formatter for all ticks, table rows and tooltips in the current locale. */
export function chartDate() {
  const fmt = new Intl.DateTimeFormat(intlLocale(), { month: 'short', day: 'numeric', timeZone: 'UTC' });
  return (date: string) => fmt.format(new Date(`${date}T12:00:00Z`));
}

/** All four charts share the same day or week boundaries and labels. */
export function periodBars(days: PeriodDay[]) {
  const label = chartDate();
  const size = days.length > 92 ? 7 : 1;
  const groups: { label: string; days: PeriodDay[] }[] = [];
  for (let i = 0; i < days.length; i += size) {
    const date = label(days[i].date);
    groups.push({ label: size === 1 ? date : t('period.weekOf', { date }), days: days.slice(i, i + size) });
  }
  type PickValue = (day: PeriodDay) => number | null | undefined;
  function average(group: PeriodDay[], pick: PickValue) {
    let sum = 0, count = 0;
    for (const day of group) {
      const value = pick(day);
      if (value != null) { sum += value; count++; }
    }
    return count ? sum / count : null;
  }
  const bars = (pick: PickValue, target?: PickValue) => groups.map(({ label, days }) => ({
    label, value: average(days, pick), target: target ? average(days, target) : null,
  }));
  return {
    eaten: bars(d => d.intakeKcal, d => d.targetKcal),
    steps: bars(d => d.steps || null),
    sleep: bars(d => d.asleepMin),
    workouts: bars(d => d.workoutMin || null),
  };
}

/** Sample each continuous run separately so a missing day always lifts the pen. */
export function weightTrendPath(days: { trendKg: number | null }[], slot: number,
  x: (index: number) => number, y: (kg: number) => number) {
  const kg = (i: number) => days[i].trendKg!;
  let path = '';
  for (let i = 0; i < days.length;) {
    if (days[i].trendKg == null) { i++; continue; }
    const run = [];
    while (i < days.length && days[i].trendKg != null) run.push(i++);
    path += linePath(slot < 0.5 ? sampleLine(run, x, kg) : run, x, i => y(kg(i)));
  }
  return path;
}

export interface VitalPoint { t: number; v: number; v2?: number | null; label?: string }

export function vitalPath(points: VitalPoint[], key: 'v' | 'v2', x: (t: number) => number, y: (v: number) => number) {
  const series = key === 'v' ? points : points.filter(p => p.v2 != null);
  const px = (p: VitalPoint) => x(p.t);
  const value = (p: VitalPoint) => p[key]!;
  return linePath(sampleLine(series, px, value), px, p => y(value(p)));
}

/** Line extrema alone can lose visible dots between them. Only combine markers
 * that overlap in both dimensions, keeping paired readings together. */
export function vitalDots(points: VitalPoint[], x: (t: number) => number, y: (v: number) => number) {
  const separate = (a: VitalPoint, b: VitalPoint) =>
    Math.abs(y(a.v) - y(b.v)) >= 1 || (a.v2 == null || b.v2 == null
      ? a.v2 !== b.v2 : Math.abs(y(a.v2) - y(b.v2)) >= 1);
  return sampleLine(points, p => x(p.t), p => p.v, separate);
}
