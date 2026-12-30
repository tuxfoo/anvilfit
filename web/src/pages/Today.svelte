<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<script lang="ts">
  import { hasDraft, keepDraft } from '../lib/recovery.svelte';
  import Resource from '../components/Resource.svelte';
  import { latestOnly } from '../lib/latest';
  import Trans from '../components/Trans.svelte';
  import { intlLocale, t, tx } from '../lib/i18n.svelte';
  import { mealForTime } from '../lib/nutrition';
  import { api, newId } from '../lib/api';
  import { addDays, distance, duration, exerciseLabel, longDate, num, originLabel, stepLabel, time, todayIn, weight, zonedToIso, isoToZoned, workoutTitle } from '../lib/format';
  import { go, route } from '../lib/router.svelte';
  import { notSharedWithMe, session, tz, units } from '../lib/session.svelte';
  import StatTile from '../components/StatTile.svelte';
  import WaterCard from '../components/WaterCard.svelte';
  import { tick } from 'svelte';
  import type Workout from '../components/WorkoutDialog.svelte';
  import TodayTasks from '../components/TodayTasks.svelte';
  import MealPlanCard from '../components/MealPlanCard.svelte';
  import Announcements from '../components/Announcements.svelte';
  import type Sleep from '../components/SleepDialog.svelte';
  import CommentThread from '../components/CommentThread.svelte';
  import MoodCard from '../components/MoodCard.svelte';
  import FastingCard from '../components/FastingCard.svelte';
  import PeriodView from '../components/PeriodView.svelte';
  import type { HrTimelineResponse, SyncRecord } from '../lib/types';
  import { nights, scoreLabel, scoreNights, type SleepScore } from '../lib/sleep';
  import { KINDS, ORIGIN_ANVILFIT, type DaySummary } from '../lib/types';

  const date = $derived(route.params.get('date') ?? todayIn(tz()));
  const isToday = $derived(date === todayIn(tz()));

  /** Day (no ?period) or a period: last 7/30/90 days, this year, last year. */
  const PERIODS = ['7', '30', '90', 'year', 'lastyear'] as const;
  type Period = (typeof PERIODS)[number];
  const period = $derived<Period | null>(PERIODS.find((p) => p === route.params.get('period')) ?? null);
  const range = $derived.by(() => {
    const today = todayIn(tz()), y = Number(today.slice(0, 4));
    switch (period) {
      case '7': case '30': case '90': return { from: addDays(today, 1 - Number(period)), to: today, title: t(`period.title${period}`) };
      case 'year': return { from: `${y}-01-01`, to: today, title: t('period.thisYear') };
      case 'lastyear': return { from: `${y - 1}-01-01`, to: `${y - 1}-12-31`, title: t('period.lastYear') };
      default: return null;
    }
  });
  const periodLabels = $derived<Record<Period, string>>({ '7': t('period.last7'), '30': t('period.last30'), '90': t('period.last90'), year: t('period.thisYear'), lastyear: t('period.lastYear') });

  let day = $state.raw<DaySummary | null>(null);
  let error = $state('');
  let quickKcal = $state<number | null>(null);
  let quickName = $state('');
  $effect(() => { void date; quickName = ''; quickKcal = null; });
  keepDraft(() => 'quickFood:' + date, () => quickName || quickKcal != null ? { quickName, quickKcal } : undefined, (fields) => {
    ({ quickName, quickKcal } = fields);
  });
  let WorkoutDialog = $state<typeof Workout>();
  let workoutDialog = $state.raw<Workout>();
  let SleepDialog = $state<typeof Sleep>();
  let sleepDialog = $state.raw<Sleep>();
  // Restored dialogs need their components even before the first click.
  if (hasDraft('workoutDialog')) import('../components/WorkoutDialog.svelte')
    .then((m) => { WorkoutDialog = m.default; }).catch(() => { error = t('common.updated'); });
  if (hasDraft('sleepDialog')) import('../components/SleepDialog.svelte')
    .then((m) => { SleepDialog = m.default; }).catch(() => { error = t('common.updated'); });

  async function sleepWithHeartRate(s: { start: string; end: string }) {
    try {
      const from = new Date(Date.parse(s.start) - 60_000).toISOString(), to = new Date(Date.parse(s.end) + 60_000).toISOString();
      const tl = await api.get<HrTimelineResponse>(`/hr/timeline?from=${from}&to=${to}`);
      return tl.sleeps.find((x) => x.start === s.start) ?? s;
    } catch { return s; }
  }

  const openGate = latestOnly();
  async function openSleep(s: { start: string; end: string }) {
    // Fetch the optional heart rate data while the dialog loads.
    const run = openGate.start();
    const sleep = sleepWithHeartRate(s);
    if (!SleepDialog) {
      try {
        SleepDialog = (await import('../components/SleepDialog.svelte')).default;
        await tick();
      } catch { error = t('common.updated'); return; }
    }
    const entry = await sleep;
    if (!openGate.stale(run)) sleepDialog?.open(entry, sleepScore);
  }

  async function openWorkout(id: string) {
    // Keep the route map and charts off Today until a workout is opened.
    if (!WorkoutDialog) {
      try {
        WorkoutDialog = (await import('../components/WorkoutDialog.svelte')).default;
        await tick();
      } catch { error = t('common.updated'); return; }
    }
    try { await workoutDialog?.openById(id); }
    catch (e) { error = e instanceof Error ? e.message : t('today.openWorkoutFailed'); }
  }

  const dayLoad = latestOnly();
  async function load() {
    const run = dayLoad.start();
    error = '';
    try {
      const d = await api.get<DaySummary>(`/dashboard/day?date=${date}`);
      if (!dayLoad.stale(run)) day = d;
    } catch (e) { if (!dayLoad.stale(run)) error = e instanceof Error ? e.message : t('today.loadFailed'); }
  }
  $effect(() => { void date; openGate.start(); day = null; if (!period) load(); else dayLoad.start(); });

  // The night's sleep score: judged against the week before, so that week's sleep is needed too.
  let attempt = $state(0);
  let sleepScore = $state<SleepScore | null>(null);
  async function loadScore(d: string, zone: string): Promise<SleepScore | null> {
    const from = new Date(zonedToIso(`${addDays(d, -8)}T12:00`, zone)).toISOString();
    const to = new Date(zonedToIso(`${addDays(d, 1)}T00:00`, zone)).toISOString();
    const recs = await api.get<SyncRecord[]>(`/records?kinds=${KINDS.sleep}&from=${from}&to=${to}`);
    return scoreNights(nights(recs, zone), zone).get(d) ?? null;
  }
  // A late answer for another day, or for a page already gone (switching member), is dropped.
  $effect(() => {
    void attempt;
    let live = true;
    sleepScore = null;
    if (period) return;
    loadScore(date, tz()).then((s) => { if (live) sleepScore = s; }).catch((e) => { if (live) error = e.message; });
    return () => { live = false; };
  });

  // The comment thread on this whole day (food, activity, check-ins): for a coach's notes on the day.
  // Only when there's a coach to talk to: a member on their own has no use for it.
  let dayThread = $state<string | null>(null);
  let dayCard = $state<HTMLElement>();
  let hasCoach = $state<boolean | null>(session.viewing ? true : null);
  $effect(() => {
    dayThread = null;
    if (period || !hasCoach) return;
    void attempt;
    let live = true;
    let timer: ReturnType<typeof setTimeout> | undefined;
    api.get<{ id: string }>(`/days/thread?date=${date}`).then((t) => {
      if (!live) return;
      dayThread = t.id;
      // ?thread=1 (from a notification): scroll to it once it's there.
      if (route.params.get('thread')) timer = setTimeout(() => dayCard?.scrollIntoView({ behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth', block: 'start' }), 300);
    }).catch((e) => { if (live) error = e.message; });
    return () => { live = false; clearTimeout(timer); };
  });

  /** An instant on the viewed day: now if it's today, otherwise midday. */
  const entryTime = () => (isToday ? new Date().toISOString() : zonedToIso(`${date}T12:00`, tz()));

  let saving = $state(false);
  async function addFood(e: SubmitEvent) {
    e.preventDefault();
    if (!quickKcal) return;
    const startTime = entryTime();
    const mealType = mealForTime(isoToZoned(startTime, tz()).slice(11, 16));
    error = '';
    if (saving) return;
    saving = true;
    try {
      await api.push([{ id: newId(), kind: KINDS.nutrition, provenance: { origin: ORIGIN_ANVILFIT }, startTime, payload: { kcal: quickKcal, name: quickName || undefined, mealType } }]);
      quickKcal = null; quickName = '';
      await load();
    } catch (err) { error = err instanceof Error ? err.message : t('common.couldNotSave'); }
    finally { saving = false; }
  }
  /** "P 114/170 g · C 261/217 g · F 73/72 g" when targets are set, otherwise just the grams. */
  function macroNote(d: DaySummary): string {
    const mt = d.energy?.macroTargets;
    const part = (l: string, v: number, goal?: number) => goal != null ? t('today.macro.partGoal', { l, v: num(v), goal: num(goal) }) : t('today.macro.part', { l, v: num(v) });
    return [part(t('today.macro.p'), d.macros.proteinG, mt?.proteinG), part(t('today.macro.c'), d.macros.carbsG, mt?.carbsG), part(t('today.macro.f'), d.macros.fatG, mt?.fatG)].join(' · ');
  }
  /** Which workouts the day's distance came from, and any ride (not counted on foot). */
  function distanceNote(d: DaySummary): string {
    const parts: string[] = [];
    if (d.runM) parts.push(t('today.run', { d: distance(d.runM, units()) }));
    if (d.walkM) parts.push(t('today.walk', { d: distance(d.walkM, units()) }));
    const note = parts.length ? t('today.workoutsFrom', { list: parts.join(' + ') }) : '';
    return [note, d.rideM ? t('today.plusCycling', { d: distance(d.rideM, units()) }) : ''].filter(Boolean).join(' · ');
  }
</script>

{#if !period && hasCoach == null}<Resource read={() => api.get<unknown[]>('/me/coaches')} apply={(c) => { hasCoach = c.length > 0; }} />{/if}

<div class="segmented periods" role="group" aria-label={t('period.choose')}>
  <button aria-pressed={!period} onclick={() => go('today', isToday ? {} : { date })}>{t('period.day')}</button>
  {#each PERIODS as p (p)}<button aria-pressed={period === p} onclick={() => go('today', { period: p })}>{periodLabels[p]}</button>{/each}
</div>

{#if range}
<div class="head">
  <h1>{range.title}</h1>
  <p class="muted">{t('period.range', { from: longDate(range.from), to: longDate(range.to) })}</p>
</div>
<PeriodView from={range.from} to={range.to} />
{:else}
<div class="spread head">
  <div>
    <h1>{isToday ? t('today.title') : longDate(date)}</h1>
    {#if isToday}<p class="muted">{longDate(date)}</p>{/if}
  </div>
  <div class="row">
    <button onclick={() => go('today', { date: addDays(date, -1) })} aria-label={t('today.prevDay')}>‹</button>
    <input type="date" value={date} max={todayIn(tz())} onchange={(e) => go('today', { date: e.currentTarget.value })} aria-label={t('today.chooseDay')} />
    <button onclick={() => go('today', { date: addDays(date, 1) })} disabled={isToday} aria-label={t('today.nextDay')}>›</button>
    {#if !isToday}<button onclick={() => go('today')}>{t('today.title')}</button>{/if}
  </div>
</div>

{#if error}<p class="error" role="alert">{error} <button type="button" onclick={() => { error = ''; attempt++; load(); }}>{t('common.reload')}</button></p>{/if}

{#if day}
  {#if !day.profileComplete && session.viewing}
    <div class="banner">{t('today.noProfileCoach', { name: session.viewing.displayName || session.viewing.email })}</div>
  {:else if !day.profileComplete}
    <div class="banner"><Trans key="today.noProfileWizard">{#snippet link(text: string)}<a href="#/goals">{text}</a>{/snippet}</Trans></div>
  {/if}

  <section class="grid day">
    {#if day.energy}
      <div class="card hero">
        {#if day.energy.remainingKcal >= 0}
          <div class="small muted">{isToday ? t('today.leftToday') : t('today.leftThatDay')}</div>
          <div class="big">{num(day.energy.remainingKcal)}</div>
        {:else}
          <div class="small muted">{t('today.over')}</div>
          <div class="big over">{num(-day.energy.remainingKcal)}</div>
        {/if}
        <div class="muted">{t('today.eatenOf', { eaten: num(day.intakeKcal), target: num(day.energy.target.targetKcal) })}</div>
        <div class="meter" role="meter" aria-valuemin="0" aria-valuemax={day.energy.target.targetKcal} aria-valuenow={Math.min(day.intakeKcal, day.energy.target.targetKcal)} aria-valuetext={t('today.eatenOf', { eaten: num(day.intakeKcal), target: num(day.energy.target.targetKcal) })} aria-label={t('today.eatenLabel')}>
          <div style:width={`${Math.min(100, (day.intakeKcal / day.energy.target.targetKcal) * 100)}%`} class:over={day.intakeKcal > day.energy.target.targetKcal}></div>
        </div>
        <details>
          <summary class="small">{t('today.how')}</summary>
          <table>
            <tbody>
              {#each day.energy.target.steps as s}
                <tr><td>{stepLabel(s, day.energy.tdee.source === 'FALLBACK')}</td><td class="num">{s.kcal >= 0 && s !== day.energy.target.steps[0] ? '+' : ''}{num(s.kcal)}</td></tr>
              {/each}
              <tr><th>{t('today.target')}</th><th class="num">{num(day.energy.target.targetKcal)}</th></tr>
            </tbody>
          </table>
          <p class="small muted">
            {t('today.bmr', { kcal: num(day.energy.bmr), method: tx(`bmrMethod.${day.energy.bmrMethod}`, day.energy.bmrMethod.replaceAll('_', ' ').toLowerCase()) })}
            {day.energy.tdee.source === 'ADAPTIVE' ? t('today.tdeeAdaptive', { days: day.energy.tdee.completeDaysInWindow }) : t('today.tdeeEstimate')}
          </p>
        </details>
      </div>
    {/if}

    {#if isToday}<Announcements />{/if}
    <TodayTasks {date} />
    <MealPlanCard {date} eatenKcal={day.intakeKcal} />
    {#if !notSharedWithMe('mood')}<MoodCard {date} tz={tz()} {entryTime} />{/if}
    {#if session.viewing ? session.memberSettings?.fasting.enabled : session.settings?.fasting?.enabled}
      <FastingCard {date} tz={tz()} {isToday} defaultGoal={session.viewing ? undefined : session.settings?.fasting?.goalHours} />
    {/if}

    <div class="tiles">
      {#if notSharedWithMe('food')}<StatTile label={t('today.tiles.eaten')} value="—" note={t('viewing.tileNotShared')} />{:else}<StatTile label={t('today.tiles.eaten')} value={t('today.kcal', { v: num(day.intakeKcal) })} note={macroNote(day)} />{/if}
      {#if notSharedWithMe('activity')}<StatTile label={t('today.tiles.active')} value="—" note={t('viewing.tileNotShared')} />{:else}<StatTile label={t('today.tiles.active')} value={day.sessions.some((s) => s.activeKcal != null) ? t('today.kcal', { v: num(day.energy?.activeKcal ?? day.sessions.reduce((a, s) => a + (s.activeKcal ?? 0), 0)) }) : '—'} note={t('today.workouts', { count: day.sessions.length })} />{/if}
      {#if notSharedWithMe('activity')}<StatTile label={t('today.tiles.steps')} value="—" note={t('viewing.tileNotShared')} />{:else}<StatTile label={t('today.tiles.steps')} value={num(day.steps)} />{/if}
      {#if notSharedWithMe('activity')}<StatTile label={t('today.tiles.onFoot')} value="—" note={t('viewing.tileNotShared')} />{:else}<StatTile label={t('today.tiles.onFoot')} value={day.distanceOnFootM ? distance(day.distanceOnFootM, units()) : '—'} note={distanceNote(day)} />{/if}
      {#if notSharedWithMe('heart')}<StatTile label={t('today.tiles.restingHr')} value="—" note={t('viewing.tileNotShared')} />{:else}<StatTile label={t('today.tiles.restingHr')} value={day.restingHr ? t('today.bpm', { v: day.restingHr }) : '—'} />{/if}
      {#if notSharedWithMe('sleep')}<StatTile label={t('today.tiles.sleep')} value="—" note={t('viewing.tileNotShared')} />{:else}<StatTile label={t('today.tiles.sleep')} value={day.sleep ? duration(day.sleep.minutes) : '—'} note={day.sleep ? `${time(day.sleep.start, tz())}–${time(day.sleep.end, tz())}${sleepScore ? t('today.sleepScore', { score: sleepScore.score, label: scoreLabel(sleepScore.score).toLocaleLowerCase(intlLocale()) }) : ''}` : t('today.sleepNone')}
        onclick={day.sleep ? () => openSleep(day!.sleep!) : () => go('log', { date })} />{/if}
      {#if notSharedWithMe('body')}<StatTile label={t('today.tiles.weight')} value="—" note={t('viewing.tileNotShared')} />{:else}<StatTile label={t('today.tiles.weight')} value={weight(day.latestWeightKg, units())} note={day.weightTrendKg ? t('today.trend', { w: weight(day.weightTrendKg, units()) }) : ''} />{/if}
      {#if notSharedWithMe('body')}<StatTile label={t('today.tiles.bodyFat')} value="—" note={t('viewing.tileNotShared')} />{:else}<StatTile label={t('today.tiles.bodyFat')} value={day.latestBodyFatPct ? t('today.pct', { v: num(day.latestBodyFatPct, 1) }) : '—'} />{/if}
      {#if day.floors}<StatTile label={t('today.tiles.floors')} value={num(day.floors)} />{/if}
      {#if day.wheelchairPushes}<StatTile label={t('today.tiles.pushes')} value={num(day.wheelchairPushes)} />{/if}
      {#if day.mindfulSessions}<StatTile label={t('today.tiles.mindfulness')} value={t('today.min', { v: day.mindfulMinutes ?? 0 })} note={t('today.sessions', { count: day.mindfulSessions })} />{/if}
    </div>

    <div class="three-col">
      {#if !notSharedWithMe('food')}<WaterCard {date} tz={tz()} totalMl={day.hydrationMl} goalMl={day.waterGoalMl} {entryTime} onchange={load} />{/if}
      <div class="card writes">
        <h2>{t('today.quickAdd')}</h2>
        <div class="grid">
          <form class="row" onsubmit={addFood}>
            <input placeholder={t('today.foodPlaceholder')} bind:value={quickName} aria-label={t('today.foodName')} />
            <input type="number" min="1" max="10000" placeholder={t('food.kcal')} required bind:value={quickKcal} aria-label={t('today.calories')} style="width: 90px" />
            <button class="primary">{t('today.addFood')}</button>
          </form>
          <p class="small muted"><Trans key="today.more">{#snippet log(text: string)}<a href="#/log">{text}</a>{/snippet}{#snippet checkins(text: string)}<a href="#/checkins">{text}</a>{/snippet}</Trans></p>
        </div>
      </div>

      <div class="card">
        <h2>{t('today.workoutsTitle')}</h2>
        {#if !day.sessions.length}
          <p class="muted small">{isToday ? t('today.noWorkoutsToday') : t('today.noWorkouts')}</p>
        {:else}
          <ul class="sessions">
            {#each day.sessions as s (s.id)}
              <li>
                <div class="spread">
                  <span><button class="entry" onclick={() => openWorkout(s.id)}>{exerciseLabel(s.type)}</button>{#if workoutTitle(s.title, s.type)}{' '}<span class="small muted">{workoutTitle(s.title, s.type)}</span>{/if}</span>
                  <span class="small muted">{time(s.start, tz())} · {duration(s.durationMin)}</span>
                </div>
                <div class="small row stats">
                  {#if s.activeKcal}<span>{t('today.activeKcal', { v: num(s.activeKcal) })}</span>{/if}
                  {#if s.avgHr}<span>{t('today.hr', { avg: s.avgHr, max: s.maxHr ?? '—' })}</span>{/if}
                  {#if s.distanceM}<span>{distance(s.distanceM, units())}</span>{/if}
                  {#if s.elevationGainM}<span>{t('today.climb', { v: num(s.elevationGainM) })}</span>{/if}
                  {#if s.steps}<span>{t('today.stepsN', { v: num(s.steps) })}</span>{/if}
                </div>
                <div class="small muted">{t(s.hasRoute ? 'today.fromRoute' : 'today.from', { origin: originLabel(s.origin) })}</div>
              </li>
            {/each}
          </ul>
        {/if}
        <a class="small standalone" href={date === todayIn(tz()) ? '#/heart' : `#/heart?date=${date}`}>{t('today.seeHeart')}</a>
      </div>
    </div>
  </section>
{:else if !error}
  <p class="muted">{t('common.loading')}</p>
{/if}

{#if day && dayThread && !range}
  <section class="card day-thread" bind:this={dayCard}>
    <CommentThread recordId={dayThread} title={isToday ? t('today.commentsToday') : t('today.commentsDay')}
      empty={session.viewing ? t('today.threadCoach', { name: session.viewing.displayName || session.viewing.email }) : t('today.threadMember')} />
  </section>
{/if}

{/if}

{#if WorkoutDialog}<WorkoutDialog bind:this={workoutDialog} onsaved={load} />{/if}
{#if SleepDialog}<SleepDialog bind:this={sleepDialog} tz={tz()} onchanged={load} />{/if}

<style>
  .day-thread { margin-top: 16px; }
  .day-thread :global(.thread) { border-top: 0; padding-top: 0; }
  .head { margin-bottom: 16px; }
  /* One row: on a phone it scrolls sideways rather than wrapping into a ragged second line. */
  .periods { margin-bottom: 12px; max-width: 100%; overflow-x: auto; scrollbar-width: none; }
  .periods button { white-space: nowrap; flex-shrink: 0; }
  /* Phones: all six periods in an even 3 × 2 grid, none hidden off the edge. */
  @media (max-width: 480px) {
    .periods { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); width: 100%; overflow: visible; }
    .periods button { white-space: normal; }
    .periods button:nth-child(-n + 3) { border-bottom: 1px solid var(--border); }
    .periods button:not(:nth-child(3n)) { border-right: 1px solid var(--border); }
  }
  .day { gap: 16px; }
  .banner { margin-bottom: 16px; }
  .three-col { display: grid; gap: 16px; grid-template-columns: repeat(auto-fit, minmax(min(100%, 280px), 1fr)); }
  .hero .big { font-size: 2.6rem; font-weight: 700; line-height: 1.1; }
  .hero .big.over { color: var(--danger); }
  .meter { height: 10px; background: var(--surface-2); border-radius: 999px; overflow: hidden; margin: 10px 0; }
  .meter div { height: 100%; background: var(--series-1); border-radius: 999px; }
  .meter div.over { background: var(--danger); }
  details table { margin-top: 8px; }
  .entry { border: 0; background: none; padding: 0; color: var(--text-primary); font: inherit; font-weight: 600; cursor: pointer; text-align: left; }
  .entry:hover { color: var(--accent-text); text-decoration: underline; }
  .sessions { list-style: none; margin: 0 0 8px; padding: 0; display: grid; gap: 12px; }
  .sessions li { border-bottom: 1px solid var(--border); padding-bottom: 10px; }
  .stats { gap: 4px 14px; }
</style>
