<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Heart rate over a period: the last 24 h / 3 / 7 / 30 days, moved back and forth with the arrows.
     ?date=YYYY-MM-DD starts on that day (from Today's "See heart rate"). -->
<script lang="ts">
  import { focusOverflow } from '../lib/focus';
  import { latestOnly } from '../lib/latest';
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { tz } from '../lib/session.svelte';
  import HrChart from '../components/HrChart.svelte';
  import StatTile from '../components/StatTile.svelte';
  import WorkoutDialog from '../components/WorkoutDialog.svelte';
  import SleepDialog from '../components/SleepDialog.svelte';
  import HrInsights from '../components/HrInsights.svelte';
  import { duration, num, workoutTitle } from '../lib/format';
  import { exerciseLabel, dateTime, addDays, todayIn, zonedToIso } from '../lib/format';
  import { route } from '../lib/router.svelte';
  import type { HrTimelineResponse } from '../lib/types';

  const ranges = [
    { key: '24H', hours: 24 },
    { key: '3D', hours: 72 },
    { key: '7D', hours: 168 },
    { key: '30D', hours: 720 },
  ];
  const startDay = route.params.get('date');
  let range = $state(startDay ? '24H' : '3D');
  /** The end of the period, or null for now. A day from Today: the whole of that day. */
  let endMs = $state<number | null>(startDay && startDay < todayIn(tz()) ? Date.parse(zonedToIso(`${addDays(startDay, 1)}T00:00`, tz())) : null);
  const hoursOf = (k: string) => ranges.find((r) => r.key === k)!.hours;
  function shift(dir: -1 | 1) {
    const next = (endMs ?? Date.now()) + dir * hoursOf(range) * 3_600_000;
    endMs = next >= Date.now() ? null : next;
  }
  let data = $state.raw<HrTimelineResponse | null>(null);
  let error = $state('');
  let workoutDialog: WorkoutDialog;
  let sleepDialog: SleepDialog;
  const openWorkout = (id: string) => workoutDialog.openById(id).catch((e) => (error = e instanceof Error ? e.message : t('heart.page.couldNotOpenWorkout')));

  const gate = latestOnly();
  async function load() {
    const run = gate.start();
    error = '';
    const hours = hoursOf(range);
    const to = new Date(endMs ?? Date.now());
    const from = new Date(to.getTime() - hours * 3_600_000);
    try {
      const got = await api.get<HrTimelineResponse>(`/hr/timeline?from=${from.toISOString()}&to=${to.toISOString()}`);
      if (!gate.stale(run)) data = got;
    } catch (e) {
      if (!gate.stale(run)) error = e instanceof Error ? e.message : t('heart.page.couldNotLoad');
    }
  }
  $effect(() => { void range; void endMs; load(); });
  const periodLabel = $derived(endMs == null ? '' : `${dateTime(new Date(endMs - hoursOf(range) * 3_600_000).toISOString(), tz())} – ${dateTime(new Date(endMs).toISOString(), tz())}`);
</script>

<div class="spread head">
  <div>
    <h1>{t('heart.heartRate')}</h1>
    <p class="muted">{t('heart.continuousHeartRateWorkouts')}</p>
  </div>
  <div class="controls">
    <div class="segmented" role="group" aria-label={t('heart.timeRange')}>
      {#each ranges as r}
        <button aria-pressed={range === r.key} onclick={() => (range = r.key)}>{r.hours === 24 ? t('heart.rangeHours', { n: r.hours }) : t('heart.rangeDays', { n: r.hours / 24 })}</button>
      {/each}
    </div>
    <div class="row">
      <button aria-label={t('heart.earlier')} onclick={() => shift(-1)}>‹</button>
      <button aria-label={t('heart.later')} disabled={endMs == null} onclick={() => shift(1)}>›</button>
      <button disabled={endMs == null} onclick={() => (endMs = null)}>{t('heart.now')}</button>
    </div>
  </div>
</div>
{#if periodLabel}<p class="small muted period">{periodLabel}</p>{/if}

{#if error}<p class="error" role="alert">{error} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.reload')}</button></p>{/if}

{#if data}
  <div class="tiles">
    <StatTile label={t('heart.page.resting')} value={data.stats.restingAvg ? t('heart.page.bpm', { value: data.stats.restingAvg }) : '—'} note={t('heart.page.restingNote')} />
    <StatTile label={t('heart.page.peak')} value={data.stats.peak ? t('heart.page.bpm', { value: data.stats.peak }) : '—'} note={t('heart.page.peakNote')} />
    <StatTile label={t('heart.page.average')} value={data.stats.average ? t('heart.page.bpm', { value: data.stats.average }) : '—'} note={t('heart.page.averageNote')} />
    <StatTile label={t('heart.page.workouts')} value={num(data.stats.workoutsWithHr)} note={t('heart.page.workoutsNote')} />
  </div>
  <HrInsights />
  <div class="card chart-card">
    {#if data.points.length || data.buckets?.length}
      <HrChart {data} tz={tz()} onworkout={openWorkout} onsleep={(s) => sleepDialog.open(s)} />
    {:else}
      <p class="muted">{t('heart.noHeartRateData')}</p>
    {/if}
  </div>
  {#if data.sessions.length}
    <div class="card">
      <h2>{t('heart.workoutsPeriod')}</h2>
      <div use:focusOverflow class="table-scroll"><table>
        <thead><tr><th>{t('heart.when')}</th><th>{t('heart.type')}</th><th class="num">{t('heart.minutes')}</th></tr></thead>
        <tbody>
          {#each [...data.sessions].reverse() as s}
            <tr>
              <td>{dateTime(s.start, tz())}</td>
              <td><button class="entry" onclick={() => openWorkout(s.id)}>{exerciseLabel(s.type)}</button>{#if workoutTitle(s.title, s.type)}{' '}<span class="small muted">{workoutTitle(s.title, s.type)}</span>{/if}</td>
              <td class="num">{num(Math.round((Date.parse(s.end) - Date.parse(s.start)) / 60000))}</td>
            </tr>
          {/each}
        </tbody>
      </table></div>
    </div>
  {/if}
  {#if data.sleeps.length}
    <div class="card">
      <h2>{t('heart.sleepPeriod')}</h2>
      <div use:focusOverflow class="table-scroll"><table>
        <thead><tr><th>{t('heart.night')}</th><th class="num">{t('heart.duration')}</th><th class="num">{t('heart.avgHr')}</th></tr></thead>
        <tbody>
          {#each [...data.sleeps].reverse() as s}
            <tr>
              <td><button class="entry" onclick={() => sleepDialog.open(s)}>{dateTime(s.start, tz())}</button></td>
              <td class="num">{duration((Date.parse(s.end) - Date.parse(s.start)) / 60000)}</td>
              <td class="num">{num(s.avgHr)}</td>
            </tr>
          {/each}
        </tbody>
      </table></div>
    </div>
  {/if}
{:else if !error}
  <p class="muted">{t('common.loading')}</p>
{/if}

<WorkoutDialog bind:this={workoutDialog} onsaved={load} />
<SleepDialog bind:this={sleepDialog} tz={tz()} />

<style>
  .entry { border: 0; background: none; padding: 0; color: var(--accent-text); font: inherit; cursor: pointer; text-align: left; }
  .entry:hover { text-decoration: underline; }
  .head { margin-bottom: 16px; gap: 12px; flex-wrap: wrap; }
  .controls { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
  .controls .row { display: flex; gap: 4px; }
  .period { margin: -8px 0 12px; }
  .chart-card { margin: 16px 0; }
  .card + .card { margin-top: 16px; }
</style>
