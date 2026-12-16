// SPDX-License-Identifier: AGPL-3.0-or-later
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
