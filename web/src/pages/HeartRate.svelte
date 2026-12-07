<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { tz } from '../lib/session.svelte';
  import HrChart from '../components/HrChart.svelte';
  import StatTile from '../components/StatTile.svelte';
  import WorkoutDialog from '../components/WorkoutDialog.svelte';
  import SleepDialog from '../components/SleepDialog.svelte';
  import HrInsights from '../components/HrInsights.svelte';
  import { duration } from '../lib/format';
  import { exerciseLabel, dateTime } from '../lib/format';
  import type { HrTimelineResponse } from '../lib/types';

  const ranges = [
    { key: '24H', hours: 24 },
    { key: '3D', hours: 72 },
    { key: '7D', hours: 168 },
    { key: '30D', hours: 720 },
  ];
  let range = $state('3D');
  let data = $state<HrTimelineResponse | null>(null);
  let error = $state('');
  let workoutDialog: WorkoutDialog;
  let sleepDialog: SleepDialog;
  const openWorkout = (id: string) => workoutDialog.openById(id).catch((e) => (error = e instanceof Error ? e.message : 'Could not open the workout'));

  async function load() {
    error = '';
    const hours = ranges.find((r) => r.key === range)!.hours;
    const to = new Date();
    const from = new Date(to.getTime() - hours * 3_600_000);
    try {
      data = await api.get<HrTimelineResponse>(`/hr/timeline?from=${from.toISOString()}&to=${to.toISOString()}`);
    } catch (e) {
      error = e instanceof Error ? e.message : 'Could not load heart rate';
    }
  }
  $effect(() => { void range; load(); });
</script>

<div class="spread head">
  <div>
    <h1>{t('heart.heartRate')}</h1>
    <p class="muted">{t('heart.continuousHeartRateWorkouts')}</p>
  </div>
  <div class="segmented" role="group" aria-label={t('heart.timeRange')}>
    {#each ranges as r}
      <button aria-pressed={range === r.key} onclick={() => (range = r.key)}>{r.key}</button>
    {/each}
  </div>
</div>

{#if error}<p class="error" role="alert">{error}</p>{/if}

{#if data}
  <div class="tiles">
    <StatTile label="Resting HR" value={data.stats.restingAvg ? `${data.stats.restingAvg} bpm` : '—'} note="Period average" />
    <StatTile label="Peak HR" value={data.stats.peak ? `${data.stats.peak} bpm` : '—'} note="Highest reading" />
    <StatTile label="Average HR" value={data.stats.average ? `${data.stats.average} bpm` : '—'} note="Across the period" />
    <StatTile label="Recorded workouts" value={`${data.stats.workoutsWithHr}`} note="With heart rate" />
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
      <table>
        <thead><tr><th>{t('heart.when')}</th><th>{t('heart.type')}</th><th class="num">{t('heart.minutes')}</th></tr></thead>
        <tbody>
          {#each [...data.sessions].reverse() as s}
            <tr>
              <td>{dateTime(s.start, tz())}</td>
              <td><button class="entry" onclick={() => openWorkout(s.id)}>{s.title ?? exerciseLabel(s.type)}</button></td>
              <td class="num">{Math.round((Date.parse(s.end) - Date.parse(s.start)) / 60000)}</td>
            </tr>
          {/each}
        </tbody>
      </table>
    </div>
  {/if}
  {#if data.sleeps.length}
    <div class="card">
      <h2>{t('heart.sleepPeriod')}</h2>
      <table>
        <thead><tr><th>{t('heart.night')}</th><th class="num">{t('heart.duration')}</th><th class="num">{t('heart.avgHr')}</th></tr></thead>
        <tbody>
          {#each [...data.sleeps].reverse() as s}
            <tr>
              <td><button class="entry" onclick={() => sleepDialog.open(s)}>{dateTime(s.start, tz())}</button></td>
              <td class="num">{duration((Date.parse(s.end) - Date.parse(s.start)) / 60000)}</td>
              <td class="num">{s.avgHr ?? '—'}</td>
            </tr>
          {/each}
        </tbody>
      </table>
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
  .head { margin-bottom: 16px; }
  .chart-card { margin: 16px 0; }
  .card + .card { margin-top: 16px; }
</style>
