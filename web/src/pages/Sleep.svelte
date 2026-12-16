<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Sleep over the last weeks: how long, which stages, how regular bed and wake times are, and each
     night to open. A night counts for the day you woke up; naps that day are added to it. -->
<script lang="ts">
  import { latestOnly } from '../lib/latest';
  import Trans from '../components/Trans.svelte';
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
  let list = $state.raw<Night[] | null>(null);
  let scores = $state.raw<Map<string, SleepScore>>(new Map());
  let error = $state('');
  let sleepDialog: SleepDialog;

  const gate = latestOnly();
  async function load() {
    const run = gate.start();
    error = '';
    const today = todayIn(tz());
    // From noon the day before the first night, so a bedtime the evening before counts; 7 more
    // nights before that, for the first nights' usual bedtime (the score's regularity).
    const from = new Date(zonedToIso(`${addDays(today, -days - 7)}T12:00`, tz())).toISOString();
    const to = new Date(zonedToIso(`${addDays(today, 1)}T00:00`, tz())).toISOString();
    try {
      const recs = await api.get<SyncRecord[]>(`/records?kinds=${KINDS.sleep}&from=${from}&to=${to}`);
      if (gate.stale(run)) return;
      const first = addDays(today, -days + 1);
      const all = toNights(recs, tz());
      scores = scoreNights(all, tz());
      list = all.filter((n) => n.date >= first && n.date <= today);
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : t('sleep.page.couldNotLoad'); }
  }
  $effect(() => { void days; load(); });

  const stats = $derived(list ? sleepStats(list, tz()) : null);
  const avgScore = $derived.by(() => {
    const xs = (list ?? []).map((n) => scores.get(n.date)?.score).filter((x): x is number => x != null);
    return xs.length ? Math.round(xs.reduce((a, b) => a + b, 0) / xs.length) : null;
  });
  const lastScore = $derived(list?.length ? scores.get(list[list.length - 1].date) ?? null : null);
  const spreadNote = (min: number | null) => min == null ? '' : min <= 30 ? t('sleep.page.veryRegular') : min <= 60 ? t('sleep.page.fairlyRegular') : t('sleep.page.irregular');

  /** Opens a night's longest piece, with heart rate while asleep from the timeline. */
  const openGate = latestOnly();
  async function open(n: Night) {
    const run = openGate.start();
    const len = (p: { start: string; end: string }) => Date.parse(p.end) - Date.parse(p.start);
    const main = n.periods.reduce((a, b) => (len(b) > len(a) ? b : a));
    const s = { start: main.start, end: main.end, id: main.id, origin: main.origin };
    try {
      const from = new Date(Date.parse(s.start) - 60_000).toISOString(), to = new Date(Date.parse(s.end) + 60_000).toISOString();
      const tl = await api.get<HrTimelineResponse>(`/hr/timeline?from=${from}&to=${to}`);
      if (!openGate.stale(run)) sleepDialog.open({ ...s, ...(tl.sleeps.find((x) => x.start === s.start) ?? {}) }, scores.get(n.date) ?? null);
    } catch { if (!openGate.stale(run)) sleepDialog.open(s, scores.get(n.date) ?? null); }
  }
</script>

<div class="spread head">
  <div>
    <h1>{t('sleep.sleep')}</h1>
    <p class="muted">{t('sleep.nightCountsDayWoke')}</p>
  </div>
  <div class="segmented" role="group" aria-label={t('sleep.period')}>
    {#each RANGES as r (r)}<button aria-pressed={days === r} onclick={() => (days = r)}>{t('common.nights', { count: r })}</button>{/each}
  </div>
</div>

{#if error}<p class="error" role="alert">{error} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.reload')}</button></p>{/if}

{#if list == null}
  {#if !error}<p class="muted">{t('common.loading')}</p>{/if}
{:else if !list.length}
  <section class="card">
    <p>{t('sleep.page.none', { count: days })}</p>
    <p class="small muted">{session.viewing ? t('sleep.page.arrives') : t('sleep.page.arrivesOwn')}</p>
    {#if !session.viewing}<button class="primary" onclick={() => go('log')}>{t('sleep.addSleepLogPage')}</button>{/if}
  </section>
{:else if stats}
  <div class="tiles">
    {#if avgScore != null}
      <StatTile label={t('sleep.page.score')} value={t('sleep.page.scoreValue', { score: avgScore, rating: scoreLabel(avgScore) })}
        note={lastScore ? t('sleep.page.latest', { score: lastScore.score }) : t('sleep.page.average')} />
    {/if}
    <StatTile label={t('sleep.page.avgAsleep')} value={duration(Math.round(stats.avgAsleepMin))} note={t('sleep.page.nightsRecorded', { count: stats.nights, days })} />
    <StatTile label={t('sleep.page.avgBed')} value={stats.avgBed != null ? clockFromNoon(stats.avgBed, stats.pivot) : '—'} note={stats.bedSpreadMin != null ? t('sleep.page.spread', { min: Math.round(stats.bedSpreadMin), note: spreadNote(stats.bedSpreadMin) }) : ''} />
    <StatTile label={t('sleep.page.avgWake')} value={stats.avgWake != null ? clockFromNoon(stats.avgWake, stats.pivot) : '—'} />
    {#if stats.stagedNights}
      <StatTile label={t('sleep.page.deepRem')} value={duration(Math.round((stats.avgStage.deep ?? 0) + (stats.avgStage.rem ?? 0)))}
        note={t('sleep.page.deepRemNote', { deep: duration(Math.round(stats.avgStage.deep ?? 0)), rem: duration(Math.round(stats.avgStage.rem ?? 0)) })} />
    {/if}
  </div>
  <section class="card chart-card">
    <SleepTrends nights={list} pivot={stats.pivot} tz={tz()} onopen={open} {scores} />
    {#if stats.stagedNights < stats.nights}
      <p class="small muted">{t('sleep.page.noStages', { count: stats.nights - stats.stagedNights, nights: stats.nights })}</p>
    {/if}
    <details class="how small">
      <summary>{t('sleep.howSleepScoreWorks')}</summary>
      <p><Trans key="sleep.page.how">{#snippet strong(s: string)}<strong>{s}</strong>{/snippet}</Trans></p>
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
