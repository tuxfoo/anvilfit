<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Sleep over the last weeks: how long, which stages, how regular bed and wake times are, and each
     night to open. A night counts for the day you woke up; naps that day are added to it. -->
<script lang="ts">
  import { api } from '../lib/api';
  import { addDays, duration, todayIn, zonedToIso } from '../lib/format';
  import { go } from '../lib/router.svelte';
  import { session, tz } from '../lib/session.svelte';
  import { clockFromNoon, nights as toNights, sleepStats, type Night } from '../lib/sleep';
  import { KINDS, type HrTimelineResponse, type SyncRecord } from '../lib/types';
  import StatTile from '../components/StatTile.svelte';
  import SleepDialog from '../components/SleepDialog.svelte';
  import SleepTrends from '../components/SleepTrends.svelte';

  const RANGES = [7, 30, 90];
  let days = $state(30);
  let list = $state<Night[] | null>(null);
  let error = $state('');
  let sleepDialog: SleepDialog;

  async function load() {
    error = '';
    const today = todayIn(tz());
    // From noon the day before the first night, so a bedtime the evening before counts.
    const from = new Date(zonedToIso(`${addDays(today, -days)}T12:00`, tz())).toISOString();
    const to = new Date(zonedToIso(`${addDays(today, 1)}T00:00`, tz())).toISOString();
    try {
      const recs = await api.get<SyncRecord[]>(`/records?kinds=${KINDS.sleep}&from=${from}&to=${to}`);
      const first = addDays(today, -days + 1);
      list = toNights(recs, tz()).filter((n) => n.date >= first && n.date <= today);
    } catch (e) { error = e instanceof Error ? e.message : 'Could not load sleep'; }
  }
  $effect(() => { void days; load(); });

  const stats = $derived(list ? sleepStats(list, tz()) : null);
  const spreadNote = (min: number | null) => min == null ? '' : min <= 30 ? 'Very regular' : min <= 60 ? 'Fairly regular' : 'Irregular';

  /** Opens a night's main period, with heart rate while asleep from the timeline. */
  async function open(n: Night) {
    const main = n.periods.find((p) => p.start === n.start) ?? n.periods[0];
    const s = { start: main.start, end: main.end, id: main.id, origin: main.origin };
    try {
      const from = new Date(Date.parse(s.start) - 60_000).toISOString(), to = new Date(Date.parse(s.end) + 60_000).toISOString();
      const tl = await api.get<HrTimelineResponse>(`/hr/timeline?from=${from}&to=${to}`);
      sleepDialog.open({ ...s, ...(tl.sleeps.find((x) => x.start === s.start) ?? {}) });
    } catch { sleepDialog.open(s); }
  }
</script>

<div class="spread head">
  <div>
    <h1>Sleep</h1>
    <p class="muted">A night counts for the day you woke up; naps that day are added to it.</p>
  </div>
  <div class="segmented" role="group" aria-label="Period">
    {#each RANGES as r (r)}<button aria-pressed={days === r} onclick={() => (days = r)}>{r} nights</button>{/each}
  </div>
</div>

{#if error}<p class="error" role="alert">{error}</p>{/if}

{#if list == null}
  {#if !error}<p class="muted">Loading…</p>{/if}
{:else if !list.length}
  <section class="card">
    <p>No sleep recorded in the last {days} nights.</p>
    <p class="small muted">Sleep arrives from Health Connect through the Android app (or an import){session.viewing ? '' : ', or add a night by hand'}.</p>
    {#if !session.viewing}<button class="primary" onclick={() => go('log')}>Add sleep on the Log page</button>{/if}
  </section>
{:else if stats}
  <div class="tiles">
    <StatTile label="Average asleep" value={duration(Math.round(stats.avgAsleepMin))} note={`${stats.nights} of ${days} nights recorded`} />
    <StatTile label="Average bedtime" value={stats.avgBed != null ? clockFromNoon(stats.avgBed) : '—'} note={stats.bedSpreadMin != null ? `± ${Math.round(stats.bedSpreadMin)} min · ${spreadNote(stats.bedSpreadMin)}` : ''} />
    <StatTile label="Average wake-up" value={stats.avgWake != null ? clockFromNoon(stats.avgWake) : '—'} />
    {#if stats.stagedNights}
      <StatTile label="Deep and REM" value={duration(Math.round((stats.avgStage.deep ?? 0) + (stats.avgStage.rem ?? 0)))}
        note={`Deep ${duration(Math.round(stats.avgStage.deep ?? 0))} · REM ${duration(Math.round(stats.avgStage.rem ?? 0))} a night`} />
    {/if}
  </div>
  <section class="card chart-card">
    <SleepTrends nights={list} tz={tz()} onopen={open} />
    {#if stats.stagedNights < stats.nights}
      <p class="small muted">{stats.nights - stats.stagedNights} of {stats.nights} nights have no stages: the app that recorded them only sent when sleep started and ended.</p>
    {/if}
  </section>
{/if}

<SleepDialog bind:this={sleepDialog} tz={tz()} onchanged={load} />

<style>
  .head { margin-bottom: 16px; gap: 12px; flex-wrap: wrap; }
  .chart-card { margin-top: 16px; }
</style>
