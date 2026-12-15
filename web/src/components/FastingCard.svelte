<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Today: fasting. A fast in progress shows how long it's been against the goal, and ends with a tap;
     otherwise start one now or from an earlier time (like your last meal). Recent fasts below. -->
<script lang="ts">
  import { latestOnly } from '../lib/latest';
  import { t } from '../lib/i18n.svelte';
  import { untrack } from 'svelte';
  import { api, newId } from '../lib/api';
  import { addDays, dateTime, isoToZoned, time, zonedToIso } from '../lib/format';
  import { goalOf, hm, hoursOf, progress as fastProgress, PRESETS, reached, fastStats, type FastPayload } from '../lib/fasting';
  import { route } from '../lib/router.svelte';
  import { session } from '../lib/session.svelte';
  import { commentable, type ThreadCount } from '../lib/comments';
  import { KINDS, ORIGIN_ANVILFIT, type SyncRecord } from '../lib/types';
  import CommentBadge from './CommentBadge.svelte';
  import FastDialog from './FastDialog.svelte';

  let { date, tz, isToday, defaultGoal = 16 }: { date: string; tz: string; isToday: boolean; defaultGoal?: number } = $props();

  let fasts = $state<SyncRecord[]>([]);
  let counts = $state<Record<string, ThreadCount>>({});
  let goal = $state(untrack(() => defaultGoal));
  let earlier = $state(false);
  let startAt = $state('');
  let busy = $state(false);
  let error = $state('');
  let now = $state(Date.now());
  let dialog: FastDialog;
  const readOnly = $derived(!!session.viewing);

  const dayEnd = $derived(Date.parse(zonedToIso(`${addDays(date, 1)}T00:00`, tz)));
  const ongoing = $derived(isToday ? fasts.find((f) => !f.endTime) ?? null : null);
  /** Finished fasts up to the end of the day being looked at, newest first. */
  const done = $derived(fasts.filter((f) => f.endTime && Date.parse(f.endTime) <= dayEnd).sort((a, b) => b.endTime!.localeCompare(a.endTime!)));
  const recent = $derived(done.slice(0, 5));
  const week = $derived(fastStats(done.filter((f) => Date.parse(f.endTime!) > dayEnd - 7 * 86_400_000)));

  const gate = latestOnly();
  async function load() {
    const run = gate.start();
    const from = new Date(zonedToIso(`${addDays(date, -45)}T00:00`, tz)).toISOString();
    error = '';
    try {
      const got = await api.get<SyncRecord[]>(`/records?kinds=${KINDS.fast}&from=${from}&to=${new Date(dayEnd).toISOString()}`);
      if (gate.stale(run)) return;
      fasts = got;
      const ids = fasts.filter(commentable).slice(-100).map((f) => f.id);
      const c = ids.length ? await api.get<Record<string, ThreadCount>>(`/comments/counts?records=${ids.join(',')}`) : {};
      if (gate.stale(run)) return;
      counts = c;
      // ?fast=<id> (from a notification): open it.
      const want = route.params.get('fast');
      if (want) {
        const r = fasts.find((f) => f.id === want) ?? await api.get<SyncRecord>(`/records/${encodeURIComponent(want)}`);
        if (gate.stale(run)) return;
        history.replaceState(null, '', location.hash.replace(/[?&]fast=[^&]*/, '').replace(/#\/today&/, '#/today?'));
        if (r) dialog.open(r);
      }
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : t('common.somethingWrong'); }
  }
  $effect(() => { void date; untrack(load); });
  $effect(() => { const t = setInterval(() => (now = Date.now()), 30_000); return () => clearInterval(t); });

  /** The last thing eaten in the past day: a good guess for when a fast began. */
  async function lastMeal(): Promise<string | null> {
    const from = new Date(Date.now() - 86_400_000).toISOString(), to = new Date().toISOString();
    const food = await api.get<SyncRecord[]>(`/records?kinds=${KINDS.nutrition}&from=${from}&to=${to}`).catch((e) => { error = e.message; return []; });
    return food.map((f) => f.startTime).sort().at(-1) ?? null;
  }
  async function chooseEarlier() {
    earlier = true;
    const original = startAt;
    const meal = await lastMeal();
    if (!earlier || startAt !== original) return;
    startAt = isoToZoned(meal ?? new Date(Date.now() - 2 * 3_600_000).toISOString(), tz);
  }
  async function start() {
    if (busy) return;
    busy = true; error = '';
    try {
      const startTime = earlier && startAt ? new Date(zonedToIso(startAt, tz)).toISOString() : new Date().toISOString();
      if (Date.parse(startTime) > Date.now() + 60_000) { error = t('fasting.futureStart'); return; }
      const payload: FastPayload = { goalHours: goal };
      await api.push([{ id: newId(), kind: KINDS.fast, provenance: { origin: ORIGIN_ANVILFIT }, startTime, endTime: null, payload: payload as unknown as Record<string, unknown> }]);
      earlier = false;
      await load();
    } catch (err) { error = err instanceof Error ? err.message : t('fasting.couldNotStart'); }
    finally { busy = false; }
  }
  async function end(f: SyncRecord) {
    const h = hoursOf(f);
    if (h < goalOf(f) && !confirm(t('fasting.endEarly', { time: hm(h), goal: goalOf(f) }))) return;
    if (busy) return;
    busy = true; error = '';
    try { await api.push([{ ...f, endTime: new Date().toISOString(), baseVersion: f.version }]); await load(); }
    catch (err) { error = err instanceof Error ? err.message : t('fasting.couldNotEnd'); }
    finally { busy = false; }
  }

  // The ring: how far through the goal (full once it's reached).
  const R = 52, C = 2 * Math.PI * R;
  const progress = $derived(ongoing ? fastProgress(ongoing, now) : 0);
  const goalAt = (f: SyncRecord) => new Date(Date.parse(f.startTime) + goalOf(f) * 3_600_000).toISOString();
</script>

<section class="card fasting" aria-labelledby="fast-h">
  <div class="spread">
    <h2 id="fast-h">{t('fasting.title')}</h2>
    {#if week && week.count}
      <span class="small muted">{t('fasting.week', { reached: week.reachedCount, count: week.count })}</span>
    {/if}
  </div>
  {#if error}<p class="error small" id="fastingcard-error" role="alert">{error} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.reload')}</button></p>{/if}

  {#if ongoing}
    {@const h = hoursOf(ongoing, now)}
    {@const big = hm(h, true)}
    {@const sub = t('fasting.ofGoal', { goal: goalOf(ongoing) })}
    <div class="now">
      <svg width="132" height="132" viewBox="0 0 132 132" role="img" aria-label={t('fasting.ringLabel', { time: hm(h), goal: goalOf(ongoing) })}>
        <circle cx="66" cy="66" r={R} class="track" />
        <circle cx="66" cy="66" r={R} class="fill" class:done={progress >= 1} stroke-dasharray={C} stroke-dashoffset={C * (1 - progress)} transform="rotate(-90 66 66)" />
        <!-- Smaller type for longer text, so a translation stays inside the ring. -->
        <text x="66" y="62" text-anchor="middle" class="big" style:font-size={`${Math.min(20, 150 / big.length)}px`}>{big}</text>
        <text x="66" y="82" text-anchor="middle" class="sub" style:font-size={`${Math.min(12, 120 / sub.length)}px`}>{sub}</text>
      </svg>
      <div class="info">
        <p>{progress >= 1 ? t('fasting.goalReached', { time: hm(h - goalOf(ongoing)) }) : t('fasting.toGo', { time: hm(goalOf(ongoing) - h) })}</p>
        <p class="small muted">{t('fasting.started', { start: dateTime(ongoing.startTime, tz), goal: time(goalAt(ongoing), tz) })}</p>
        <div class="row">
          {#if !readOnly}
            <button class="primary" disabled={busy} onclick={() => end(ongoing!)}>{t('fasting.end')}</button>
            <button onclick={() => dialog.open(ongoing!, true)}>{t('fasting.change')}</button>
          {:else}
            <button onclick={() => dialog.open(ongoing!)}>{t('fasting.open')}</button>
          {/if}
          <CommentBadge count={counts[ongoing.id]} />
        </div>
      </div>
    </div>
  {:else if isToday && !readOnly}
    <div class="start writes">
      <label class="small">{t('fasting.goal')}
        <select bind:value={goal}>{#each [...new Set([...PRESETS, defaultGoal])].sort((a, b) => a - b) as g (g)}<option value={g}>{t('time.hoursCount', { count: g })}</option>{/each}</select>
      </label>
      {#if earlier}
        <label class="small">{t('fasting.startedAt')} <input type="datetime-local" bind:value={startAt} aria-invalid={error === t('fasting.futureStart')} aria-describedby={error ? 'fastingcard-error' : undefined} /></label>
        <button class="primary" disabled={busy} onclick={start}>{t('fasting.start')}</button>
        <button onclick={() => (earlier = false)}>{t('common.cancel')}</button>
      {:else}
        <button class="primary" disabled={busy} onclick={start}>{t('fasting.startNow')}</button>
        <button onclick={chooseEarlier}>{t('fasting.startedEarlier')}</button>
      {/if}
    </div>
    {#if earlier}<p class="small muted">{t('fasting.lastMealHint')}</p>{/if}
  {:else if !recent.length}
    <p class="small muted">{t('fasting.none')}</p>
  {/if}

  {#if recent.length}
    <h3>{t('fasting.recent')}</h3>
    <ul>
      {#each recent as f (f.id)}
        <li>
          <button class="entry" onclick={() => dialog.open(f)}>{hm(hoursOf(f))}</button><CommentBadge count={counts[f.id]} />
          <span class="small muted">{t('fasting.recentLine', { goal: goalOf(f), end: dateTime(f.endTime!, tz) })}</span>
          {#if reached(f)}<span class="ok small">✓</span>{/if}
        </li>
      {/each}
    </ul>
  {/if}
</section>

<FastDialog bind:this={dialog} {tz} onchanged={load} />

<style>
  .fasting { display: grid; gap: 10px; --ring: #2370cd; --ring-done: #2e7d32; }
  @media (prefers-color-scheme: dark) { .fasting { --ring: #519ced; --ring-done: #5fb865; } }
  h2 { margin: 0; }
  h3 { font-size: 0.8rem; margin: 4px 0 0; color: var(--text-secondary); font-weight: 600; text-transform: uppercase; letter-spacing: 0.04em; }
  .now { display: flex; gap: 20px; align-items: center; flex-wrap: wrap; }
  .track { fill: none; stroke: var(--surface-2); stroke-width: 10; }
  .fill { fill: none; stroke: var(--ring); stroke-width: 10; stroke-linecap: round; transition: stroke-dashoffset 0.4s; }
  .fill.done { stroke: var(--ring-done); }
  .big { font-size: 20px; font-weight: 700; fill: var(--text-primary); font-variant-numeric: tabular-nums; }
  .sub { font-size: 12px; fill: var(--text-secondary); }
  .info p { margin: 0 0 6px; }
  .row { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
  .start { display: flex; gap: 8px; align-items: end; flex-wrap: wrap; }
  .start label { display: grid; gap: 2px; }
  ul { list-style: none; padding: 0; margin: 0; display: grid; gap: 4px; }
  li { display: flex; flex-wrap: wrap; gap: 6px; align-items: baseline; }
  .entry { border: 0; background: none; padding: 0; color: var(--accent-text); font: inherit; font-weight: 600; cursor: pointer; }
  .entry:hover { text-decoration: underline; }
  .ok { color: var(--ring-done); font-weight: 600; }
</style>
