<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Mood over the last weeks: the daily average, energy and stress, the symptoms that come up most,
     and how mood compares after short and long nights and on workout and rest days. -->
<script lang="ts">
  import { latestOnly } from '../lib/latest';
  import { intlLocale, t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { addDays, num, time, todayIn, zonedToIso } from '../lib/format';
  import { go } from '../lib/router.svelte';
  import { session, tz } from '../lib/session.svelte';
  import { compare, levels, moodDays, moodOf, moodStats, sleepGroup, sleepGroups, symptomLabel, type Comparison, type MoodDay } from '../lib/mood';
  import { nights } from '../lib/sleep';
  import { KINDS, type SyncRecord } from '../lib/types';
  import { commentable, type ThreadCount } from '../lib/comments';
  import StatTile from '../components/StatTile.svelte';
  import MoodTrends from '../components/MoodTrends.svelte';
  import MoodDialog from '../components/MoodDialog.svelte';
  import CommentBadge from '../components/CommentBadge.svelte';

  const RANGES = [7, 30, 90];
  let range = $state(30);
  let days = $state<MoodDay[] | null>(null);
  let records = $state<SyncRecord[]>([]);
  let bySleep = $state<Comparison[] | null>(null);
  let byWorkout = $state<Comparison[] | null>(null);
  let counts = $state<Record<string, ThreadCount>>({});
  let selected = $state<string | null>(null);
  let error = $state('');
  let dialog: MoodDialog;

  const last = $derived(todayIn(tz()));
  const first = $derived(addDays(last, -range + 1));

  const gate = latestOnly();
  async function load() {
    const run = gate.start();
    error = '';
    const zone = tz();
    const dayOf = (iso: string) => new Intl.DateTimeFormat('en-CA', { timeZone: zone }).format(new Date(iso));
    // Sleep from noon the day before, so the first day's night counts.
    const from = new Date(zonedToIso(`${addDays(first, -1)}T12:00`, zone)).toISOString();
    const to = new Date(zonedToIso(`${addDays(last, 1)}T00:00`, zone)).toISOString();
    try {
      const recs = await api.get<SyncRecord[]>(`/records?kinds=${KINDS.mood},${KINDS.sleep},${KINDS.session}&from=${from}&to=${to}&routes=0`);
      if (gate.stale(run)) return;
      records = recs.filter((r) => r.kind === KINDS.mood && dayOf(r.startTime) >= first);
      const ds = moodDays(records, zone);
      const slept = new Map(nights(recs.filter((r) => r.kind === KINDS.sleep), zone).map((n) => [n.date, n.asleepMin]));
      const trained = new Set(recs.filter((r) => r.kind === KINDS.session).map((r) => dayOf(r.startTime)));
      bySleep = compare(ds, (d) => (slept.has(d) ? sleepGroup(slept.get(d)!) : null), sleepGroups());
      byWorkout = compare(ds, (d) => (trained.has(d) ? t('mood.page.workoutDays') : t('mood.page.restDays')), [t('mood.page.workoutDays'), t('mood.page.restDays')], 3);
      days = ds;
      if (!selected || !ds.some((d) => d.date === selected)) selected = ds.at(-1)?.date ?? null;
      const ids = records.filter(commentable).map((r) => r.id);
      const c = ids.length ? await api.get<Record<string, ThreadCount>>(`/comments/counts?records=${ids.slice(-300).join(',')}`) : {};
      if (!gate.stale(run)) counts = c;
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : t('mood.page.couldNotLoad'); }
  }
  $effect(() => { void range; load(); });

  const stats = $derived(days ? moodStats(days) : null);
  const day = $derived(days?.find((d) => d.date === selected) ?? null);
  const level = (v: number | null) => (v == null ? '—' : levels()[Math.round(v) - 1]);
  const fmtLong = (d: string) => new Date(`${d}T12:00:00Z`).toLocaleDateString(intlLocale(), { weekday: 'long', month: 'long', day: 'numeric', timeZone: 'UTC' });
  const pct = (avg: number) => `${((avg - 1) / 4) * 100}%`;
  const open = (id: string) => { const r = records.find((x) => x.id === id); if (r) dialog.open(r); };
  const maxSym = $derived(stats?.symptoms[0]?.count ?? 1);
</script>

<div class="spread head">
  <div>
    <h1>{t('mood.mood')}</h1>
    <p class="muted">{session.viewing ? t('mood.page.introThey') : t('mood.page.introYou')}</p>
  </div>
  <div class="segmented" role="group" aria-label={t('mood.period')}>
    {#each RANGES as r (r)}<button aria-pressed={range === r} onclick={() => (range = r)}>{t('common.days', { count: r })}</button>{/each}
  </div>
</div>

{#if error}<p class="error" role="alert">{error} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.retry')}</button></p>{/if}

{#if days == null}
  {#if !error}<p class="muted">{t('common.loading')}</p>{/if}
{:else if !days.length || !stats}
  <section class="card">
    <p>{t('mood.page.none', { count: range })}</p>
    {#if !session.viewing}
      <p class="small muted">{t('mood.tapFaceUnderHow')}</p>
      <button class="primary" onclick={() => go('today')}>{t('mood.checkToday')}</button>
    {/if}
  </section>
{:else}
  <div class="tiles">
    <StatTile label={t('mood.page.avgMood')} value={t('mood.page.moodValue', { face: moodOf(Math.round(stats.avgMood!)).face, label: moodOf(Math.round(stats.avgMood!)).label })}
      note={t('mood.page.moodNote', { avg: num(stats.avgMood!, 1), count: stats.days, range })} />
    <StatTile label={t('mood.page.energy')} value={level(stats.avgEnergy)} note={stats.avgEnergy != null ? t('mood.page.ofFive', { avg: num(stats.avgEnergy, 1) }) : t('mood.page.notRecorded')} />
    <StatTile label={t('mood.page.stress')} value={level(stats.avgStress)} note={stats.avgStress != null ? t('mood.page.ofFive', { avg: num(stats.avgStress, 1) }) : t('mood.page.notRecorded')} />
    <StatTile label={t('mood.page.checkIns')} value={num(stats.checkIns)} note={t('mood.page.perDay', { avg: num(stats.checkIns / stats.days, 1) })} />
  </div>

  <section class="card block">
    <MoodTrends {days} {first} {last} tz={tz()} {selected} onpick={(d) => (selected = d)} />
    {#if day}
      <div class="day">
        <h3>{fmtLong(day.date)}</h3>
        <ul>
          {#each day.records as x (x.id)}
            {@const p = x.payload}
            <li>
              <button class="entry" onclick={() => open(x.id)}><span aria-hidden="true">{moodOf(p.mood).face}</span> {moodOf(p.mood).label}</button><CommentBadge count={counts[x.id]} />
              <span class="small muted">{time(x.startTime, tz())}{p.energy ? t('mood.page.energyLevel', { level: levels()[p.energy - 1].toLocaleLowerCase(intlLocale()) }) : ''}{p.stress ? t('mood.page.stressLevel', { level: levels()[p.stress - 1].toLocaleLowerCase(intlLocale()) }) : ''}{p.symptoms?.length ? t('mood.page.symptomsList', { list: p.symptoms.map(symptomLabel).join(', ') }) : ''}{p.note ? t('mood.page.hasNote') : ''}</span>
            </li>
          {/each}
        </ul>
      </div>
    {/if}
  </section>

  {#if bySleep || byWorkout}
    <section class="card block">
      <h2>{t('mood.whatGoesBetterDay')}</h2>
      <p class="small muted">{t('mood.averageMoodDaysEach')}</p>
      {#if bySleep}<h3>{t('mood.afterNight')}</h3>{@render cmp(bySleep)}{/if}
      {#if byWorkout}<h3>{t('mood.workouts')}</h3>{@render cmp(byWorkout)}{/if}
      <div class="scale small muted" aria-hidden="true"><span>{t('mood.awful')}</span><span>{t('mood.okay')}</span><span>{t('mood.great')}</span></div>
    </section>
  {/if}

  {#if stats.symptoms.length}
    <section class="card block">
      <h2>{t('mood.symptoms')}</h2>
      <p class="small muted">{t('mood.howManyCheckIns')}</p>
      <ul class="syms">
        {#each stats.symptoms.slice(0, 10) as s (s.name)}
          <li>
            <span class="cl">{s.name}</span>
            <span class="bar-wrap" aria-hidden="true"><i class="bar" style:width={`${(s.count / maxSym) * 100}%`}></i></span>
            <span class="cv">{num(s.count)}</span>
          </li>
        {/each}
      </ul>
    </section>
  {/if}
{/if}

{#snippet cmp(rows: Comparison[])}
  <ul class="cmp">
    {#each rows as c (c.label)}
      <li>
        <span class="cl">{c.label}</span>
        <span class="track" aria-hidden="true"><i class="dot" style:left={pct(c.avg)}></i></span>
        <span class="cv">{moodOf(Math.round(c.avg)).face} {num(c.avg, 1)}</span>
        <span class="small muted cn">{t('common.days', { count: c.days })}</span>
      </li>
    {/each}
  </ul>
{/snippet}

<MoodDialog bind:this={dialog} tz={tz()} onchanged={load} />

<style>
  .head { margin-bottom: 16px; gap: 12px; flex-wrap: wrap; }
  .block { margin-top: 16px; }
  h2 { margin: 0 0 4px; }
  h3 { font-size: 0.85rem; margin: 16px 0 6px; color: var(--text-secondary); font-weight: 600; text-transform: uppercase; letter-spacing: 0.04em; }
  .day { border-top: 1px solid var(--border); margin-top: 8px; }
  .day ul, .cmp, .syms { list-style: none; padding: 0; margin: 0; display: grid; gap: 6px; }
  .day li { display: flex; flex-wrap: wrap; gap: 6px; align-items: baseline; }
  .entry { border: 0; background: none; padding: 0; color: var(--accent-text); font: inherit; cursor: pointer; }
  .entry:hover { text-decoration: underline; }
  .cmp li, .syms li { display: grid; grid-template-columns: minmax(90px, 140px) 1fr 64px 60px; gap: 10px; align-items: center; }
  .syms li { grid-template-columns: minmax(90px, 160px) 1fr 40px; }
  .cl { font-size: 0.9rem; }
  .cv { font-variant-numeric: tabular-nums; font-weight: 600; }
  .track { position: relative; height: 4px; border-radius: 2px; background: var(--grid, var(--border)); margin: 0 6px; }
  .dot { position: absolute; top: 50%; width: 12px; height: 12px; margin: -6px 0 0 -6px; border-radius: 50%; background: var(--mood-dot); border: 2px solid var(--surface-1); }
  .scale { display: grid; grid-template-columns: minmax(90px, 140px) 1fr 64px 60px; gap: 10px; margin-top: 2px; }
  .scale span { grid-column: 2; grid-row: 1; }
  .scale span:nth-child(1) { justify-self: start; }
  .scale span:nth-child(2) { justify-self: center; }
  .scale span:nth-child(3) { justify-self: end; }
  @media (max-width: 560px) {
    .cmp li { grid-template-columns: 1fr auto auto; row-gap: 4px; }
    .cmp .track { grid-column: 1 / -1; grid-row: 2; margin: 0 6px 6px; }
    .scale { grid-template-columns: 1fr; }
    .scale span { grid-column: 1; }
  }
  .bar-wrap { height: 10px; }
  .bar { display: block; height: 100%; min-width: 4px; border-radius: 0 4px 4px 0; background: var(--mood-dot); }
  section { --mood-dot: #2370cd; }
  @media (prefers-color-scheme: dark) { section { --mood-dot: #519ced; } }
</style>
