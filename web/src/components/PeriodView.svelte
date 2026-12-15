<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Totals and averages for a period (Last 7/30/90 days, this year, last year): the same numbers as
     Today, added up. Averages count only days that have that kind of data. -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { distance, duration, exerciseLabel, num, weight, weightUnit, weightChange } from '../lib/format';
  import { intlLocale } from '../lib/i18n.svelte';
  import { units } from '../lib/session.svelte';
  import type { PeriodDay, PeriodSummary } from '../lib/types';
  import StatTile from './StatTile.svelte';
  import DailyBars from './DailyBars.svelte';

  let { from, to }: { from: string; to: string } = $props();
  let p = $state<PeriodSummary | null>(null);
  let error = $state('');

  let attempt = $state(0);
  $effect(() => {
    void attempt;
    let live = true;
    const f = from, tt = to;
    p = null; error = '';
    api.get<PeriodSummary>(`/dashboard/period?from=${f}&to=${tt}`)
      .then((r) => { if (live) p = r; })
       .catch((e) => { if (live) error = e instanceof Error ? e.message : t('period.couldNotLoad'); });
    return () => { live = false; };
  });

  const dayFmt = $derived(new Intl.DateTimeFormat(intlLocale(), { day: 'numeric', month: 'short', timeZone: 'UTC' }));
  const label = (iso: string) => dayFmt.format(new Date(`${iso}T00:00:00Z`));

  /** One bar per day, or per week (from its first day) when the period is long. */
  function bars(days: PeriodDay[], pick: (d: PeriodDay) => number | null | undefined, target?: (d: PeriodDay) => number | null | undefined) {
    const avg = (xs: (number | null | undefined)[]) => { const v = xs.filter((x): x is number => x != null); return v.length ? v.reduce((a, b) => a + b, 0) / v.length : null; };
    if (days.length <= 92) return days.map((d) => ({ label: label(d.date), value: pick(d) ?? null, target: target?.(d) ?? null }));
    const out = [];
    for (let i = 0; i < days.length; i += 7) {
      const w = days.slice(i, i + 7);
      out.push({ label: t('period.weekOf', { date: label(w[0].date) }), value: avg(w.map(pick)), target: target ? avg(w.map(target)) : null });
    }
    return out;
  }
  const weekly = $derived((p?.daily.length ?? 0) > 92);
  const change = $derived(p?.weightStartKg != null && p?.weightEndKg != null ? weightChange(p.weightStartKg, p.weightEndKg, units()) : null);
  const signed = (v: number) => new Intl.NumberFormat(intlLocale(), { signDisplay: 'exceptZero', maximumFractionDigits: 1, minimumFractionDigits: 1 }).format(v);
</script>

{#if error}<p class="error" role="alert">{error} <button onclick={() => attempt++}>{t('common.retry')}</button></p>{/if}
{#if !p}
  {#if !error}<p class="muted">{t('common.loading')}</p>{/if}
{:else}
  <div class="tiles">
    <StatTile label={t('period.eaten')} value={p.avgIntakeKcal != null ? t('period.kcalPerDay', { v: num(p.avgIntakeKcal) }) : '—'}
      note={[p.avgTargetKcal != null ? t('period.target', { v: num(p.avgTargetKcal) }) : '', t('period.loggedDays', { count: p.foodDays, days: p.days })].filter(Boolean).join(' · ')} />
    <StatTile label={t('period.steps')} value={p.avgSteps != null ? num(p.avgSteps) : '—'} note={t('period.total', { v: num(p.totalSteps) })} />
    <StatTile label={t('period.onFoot')} value={p.distanceOnFootM ? distance(p.distanceOnFootM, units()) : '—'}
      note={[p.runM ? t('period.run', { d: distance(p.runM, units()) }) : '', p.walkM ? t('period.walk', { d: distance(p.walkM, units()) }) : '', p.rideM ? t('period.ride', { d: distance(p.rideM, units()) }) : ''].filter(Boolean).join(' · ')} />
    <StatTile label={t('period.workouts')} value={num(p.workoutCount)} note={p.workoutCount ? t('period.workoutNote', { time: duration(p.workoutMin), kcal: num(p.workoutKcal) }) : ''} />
    <StatTile label={t('period.sleep')} value={p.avgAsleepMin != null ? duration(Math.round(p.avgAsleepMin)) : '—'} note={t('period.nights', { count: p.nights })} />
    <StatTile label={t('period.restingHr')} value={p.avgRestingHr != null ? t('today.bpm', { v: Math.round(p.avgRestingHr) }) : '—'} note={p.lowestRestingHr != null ? t('period.lowest', { v: p.lowestRestingHr }) : ''} />
    <StatTile label={t('period.weight')} value={change != null ? `${signed(change)} ${weightUnit(units())}` : '—'}
      note={p.weightStartKg != null && p.weightEndKg != null ? t('period.weightTrend', { from: weight(p.weightStartKg, units()), to: weight(p.weightEndKg, units()) }) : ''} />
    <StatTile label={t('period.water')} value={p.avgWaterMl != null ? t('period.mlPerDay', { v: num(p.avgWaterMl) }) : '—'} note={t('period.loggedDays', { count: p.waterDays, days: p.days })} />
    {#if p.mindfulMin}<StatTile label={t('period.mindfulness')} value={duration(p.mindfulMin)} />{/if}
    {#if p.floors}<StatTile label={t('period.floors')} value={num(p.floors)} />{/if}
  </div>

  <section class="card charts">
    <h2>{weekly ? t('period.byWeek') : t('period.byDay')}</h2>
    <div class="chart-grid">
      <DailyBars title={t('period.chartEaten')} bars={bars(p.daily, (d) => d.intakeKcal, (d) => d.targetKcal)} format={(v) => t('today.kcal', { v: num(v) })} />
      <DailyBars title={t('period.chartSteps')} bars={bars(p.daily, (d) => d.steps || null)} format={(v) => num(v)} />
      <DailyBars title={t('period.chartSleep')} bars={bars(p.daily, (d) => d.asleepMin)} format={(v) => duration(Math.round(v))} />
      <DailyBars title={t('period.chartWorkouts')} bars={bars(p.daily, (d) => d.workoutMin || null)} format={(v) => duration(Math.round(v))} />
    </div>
  </section>

  {#if p.workouts.length}
    <section class="card">
      <h2>{t('period.workoutsByType')}</h2>
      <div class="table-scroll"><table class="types">
        <thead><tr><th>{t('period.type')}</th><th class="num">{t('period.count')}</th><th class="num">{t('period.time')}</th><th class="num">{t('period.distance')}</th><th class="num">{t('period.activeKcal')}</th></tr></thead>
        <tbody>
          {#each p.workouts as w (w.type)}
            <tr><td>{exerciseLabel(w.type)}</td><td class="num">{num(w.count)}</td><td class="num">{duration(w.minutes)}</td><td class="num">{w.distanceM ? distance(w.distanceM, units()) : '—'}</td><td class="num">{num(w.activeKcal)}</td></tr>
          {/each}
        </tbody>
      </table></div>
    </section>
  {/if}
  {#if p.avgMacros}
    <p class="small muted">{t('period.macros', { p: num(p.avgMacros.proteinG), c: num(p.avgMacros.carbsG), f: num(p.avgMacros.fatG) })}</p>
  {/if}
{/if}

<style>
  .tiles { display: grid; grid-template-columns: repeat(auto-fill, minmax(min(100%, 170px), 1fr)); gap: 12px; margin-bottom: 16px; }
  .charts { margin-bottom: 16px; }
  .chart-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(min(100%, 320px), 1fr)); gap: 16px; }
  h2 { font-size: 1.05rem; margin: 0 0 8px; }
  .types { width: 100%; border-collapse: collapse; }
  .types th, .types td { padding: 6px 4px; border-bottom: 1px solid var(--border); text-align: left; }
  .num { text-align: right !important; font-variant-numeric: tabular-nums; }
</style>
