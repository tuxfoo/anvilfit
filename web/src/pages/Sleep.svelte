<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Sleep over the last weeks: how long, which stages, how regular bed and wake times are, and each
     night to open. A night counts for the day you woke up; naps that day are added to it. -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { addDays, duration, todayIn, zonedToIso } from '../lib/format';
  import { go } from '../lib/router.svelte';
  import { session, tz } from '../lib/session.svelte';
  import { clockFromNoon, nights as toNights, scoreLabel, scoreNights, sleepStats, type Night, type SleepScore } from '../lib/sleep';
  import { KINDS, type HrTimelineResponse, type SyncRecord } from '../lib/types';
  import StatTile from '../components/StatTile.svelte';
  import SleepDialog from '../components/SleepDialog.svelte';
  import SleepTrends from '../components/SleepTrends.svelte';

  const RANGES = [7, 30, 90];
  let days = $state(30);
  let list = $state<Night[] | null>(null);
  let scores = $state<Map<string, SleepScore>>(new Map());
  let error = $state('');
  let sleepDialog: SleepDialog;

  async function load() {
    error = '';
    const today = todayIn(tz());
    // From noon the day before the first night, so a bedtime the evening before counts; 7 more
    // nights before that, for the first nights' usual bedtime (the score's regularity).
    const from = new Date(zonedToIso(`${addDays(today, -days - 7)}T12:00`, tz())).toISOString();
    const to = new Date(zonedToIso(`${addDays(today, 1)}T00:00`, tz())).toISOString();
    try {
      const recs = await api.get<SyncRecord[]>(`/records?kinds=${KINDS.sleep}&from=${from}&to=${to}`);
      const first = addDays(today, -days + 1);
      const all = toNights(recs, tz());
      scores = scoreNights(all, tz());
      list = all.filter((n) => n.date >= first && n.date <= today);
    } catch (e) { error = e instanceof Error ? e.message : 'Could not load sleep'; }
  }
  $effect(() => { void days; load(); });

  const stats = $derived(list ? sleepStats(list, tz()) : null);
  const avgScore = $derived.by(() => {
    const xs = (list ?? []).map((n) => scores.get(n.date)?.score).filter((x): x is number => x != null);
    return xs.length ? Math.round(xs.reduce((a, b) => a + b, 0) / xs.length) : null;
  });
  const lastScore = $derived(list?.length ? scores.get(list[list.length - 1].date) ?? null : null);
  const spreadNote = (min: number | null) => min == null ? '' : min <= 30 ? 'Very regular' : min <= 60 ? 'Fairly regular' : 'Irregular';

  /** Opens a night's longest piece, with heart rate while asleep from the timeline. */
  async function open(n: Night) {
    const len = (p: { start: string; end: string }) => Date.parse(p.end) - Date.parse(p.start);
    const main = n.periods.reduce((a, b) => (len(b) > len(a) ? b : a));
    const s = { start: main.start, end: main.end, id: main.id, origin: main.origin };
    try {
      const from = new Date(Date.parse(s.start) - 60_000).toISOString(), to = new Date(Date.parse(s.end) + 60_000).toISOString();
      const tl = await api.get<HrTimelineResponse>(`/hr/timeline?from=${from}&to=${to}`);
      sleepDialog.open({ ...s, ...(tl.sleeps.find((x) => x.start === s.start) ?? {}) }, scores.get(n.date) ?? null);
    } catch { sleepDialog.open(s, scores.get(n.date) ?? null); }
  }
</script>

<div class="spread head">
  <div>
    <h1>{t('sleep.sleep')}</h1>
    <p class="muted">{t('sleep.nightCountsDayWoke')}</p>
  </div>
  <div class="segmented" role="group" aria-label={t('sleep.period')}>
    {#each RANGES as r (r)}<button aria-pressed={days === r} onclick={() => (days = r)}>{r} nights</button>{/each}
  </div>
</div>

{#if error}<p class="error" role="alert">{error}</p>{/if}

{#if list == null}
  {#if !error}<p class="muted">{t('common.loading')}</p>{/if}
{:else if !list.length}
  <section class="card">
    <p>No sleep recorded in the last {days} nights.</p>
    <p class="small muted">Sleep arrives from Health Connect through the Android app (or an import){session.viewing ? '' : ', or add a night by hand'}.</p>
    {#if !session.viewing}<button class="primary" onclick={() => go('log')}>{t('sleep.addSleepLogPage')}</button>{/if}
  </section>
{:else if stats}
  <div class="tiles">
    {#if avgScore != null}
      <StatTile label="Sleep score" value={`${avgScore} · ${scoreLabel(avgScore)}`}
        note={lastScore ? `Latest night ${lastScore.score} · open a night to see why` : 'Average of the nights shown'} />
    {/if}
    <StatTile label="Average asleep" value={duration(Math.round(stats.avgAsleepMin))} note={`${stats.nights} of ${days} nights recorded`} />
    <StatTile label="Average bedtime" value={stats.avgBed != null ? clockFromNoon(stats.avgBed) : '—'} note={stats.bedSpreadMin != null ? `± ${Math.round(stats.bedSpreadMin)} min · ${spreadNote(stats.bedSpreadMin)}` : ''} />
    <StatTile label="Average wake-up" value={stats.avgWake != null ? clockFromNoon(stats.avgWake) : '—'} />
    {#if stats.stagedNights}
      <StatTile label="Deep and REM" value={duration(Math.round((stats.avgStage.deep ?? 0) + (stats.avgStage.rem ?? 0)))}
        note={`Deep ${duration(Math.round(stats.avgStage.deep ?? 0))} · REM ${duration(Math.round(stats.avgStage.rem ?? 0))} a night`} />
    {/if}
  </div>
  <section class="card chart-card">
    <SleepTrends nights={list} tz={tz()} onopen={open} {scores} />
    {#if stats.stagedNights < stats.nights}
      <p class="small muted">{stats.nights - stats.stagedNights} of {stats.nights} nights have no stages: the app that recorded them only sent when sleep started and ended.</p>
    {/if}
    <details class="how small">
      <summary>{t('sleep.howSleepScoreWorks')}</summary>
      <p>Out of 100, from four parts: <strong>duration</strong> (50: full marks for 7–9 h asleep, none at 4 h or less),
        <strong>regularity</strong> (20: bed within 30 min of your usual time over the week before, none at 2 h off),
        <strong>deep and REM</strong> (20: full marks when they're 40 % of your sleep, none at 15 %) and
        <strong>time awake in bed</strong> (10: full marks at 5 % or less, none at 20 %).
        If your device doesn't record stages, those parts are left out and the rest is scaled to 100.
        Open a night to see its parts.</p>
    </details>
  </section>
{/if}

<SleepDialog bind:this={sleepDialog} tz={tz()} onchanged={load} />

<style>
  .head { margin-bottom: 16px; gap: 12px; flex-wrap: wrap; }
  .chart-card { margin-top: 16px; }
  .how { margin-top: 12px; color: var(--text-secondary); }
  .how summary { cursor: pointer; color: var(--accent-text); }
  .how p { margin: 6px 0 0; max-width: 72ch; }
</style>
