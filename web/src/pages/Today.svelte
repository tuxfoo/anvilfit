<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<script lang="ts">
  import { mealForTime } from '../lib/nutrition';
  import { api, newId } from '../lib/api';
  import { addDays, distance, duration, exerciseLabel, longDate, num, originLabel, time, todayIn, weight, zonedToIso, isoToZoned } from '../lib/format';
  import { go, route } from '../lib/router.svelte';
  import { session, tz, units } from '../lib/session.svelte';
  import StatTile from '../components/StatTile.svelte';
  import WaterCard from '../components/WaterCard.svelte';
  import WorkoutDialog from '../components/WorkoutDialog.svelte';
  import TodayTasks from '../components/TodayTasks.svelte';
  import Announcements from '../components/Announcements.svelte';
  import SleepDialog from '../components/SleepDialog.svelte';
  import CommentThread from '../components/CommentThread.svelte';
  import MoodCard from '../components/MoodCard.svelte';
  import FastingCard from '../components/FastingCard.svelte';
  import type { HrTimelineResponse, SyncRecord } from '../lib/types';
  import { nights, scoreLabel, scoreNights, type SleepScore } from '../lib/sleep';
  import { KINDS, ORIGIN_ANVILFIT, type DaySummary } from '../lib/types';

  const date = $derived(route.params.get('date') ?? todayIn(tz()));
  const isToday = $derived(date === todayIn(tz()));

  let day = $state<DaySummary | null>(null);
  let error = $state('');
  let quickKcal = $state<number | null>(null);
  let quickName = $state('');
  let workoutDialog: WorkoutDialog;
  let sleepDialog: SleepDialog;
  /** Opens last night's sleep (with heart rate while asleep, from the timeline for that window). */
  async function openSleep(s: { start: string; end: string }) {
    try {
      const from = new Date(Date.parse(s.start) - 60_000).toISOString(), to = new Date(Date.parse(s.end) + 60_000).toISOString();
      const tl = await api.get<HrTimelineResponse>(`/hr/timeline?from=${from}&to=${to}`);
      sleepDialog.open(tl.sleeps.find((x) => x.start === s.start) ?? s, sleepScore);
    } catch { sleepDialog.open(s, sleepScore); }
  }
  const openWorkout = (id: string) => workoutDialog.openById(id).catch((e) => (error = e instanceof Error ? e.message : 'Could not open the workout'));

  async function load() {
    error = '';
    try { day = await api.get<DaySummary>(`/dashboard/day?date=${date}`); }
    catch (e) { error = e instanceof Error ? e.message : 'Could not load the day'; }
  }
  $effect(() => { void date; load(); });

  // The night's sleep score: judged against the week before, so that week's sleep is needed too.
  let sleepScore = $state<SleepScore | null>(null);
  async function loadScore(d: string) {
    const from = new Date(zonedToIso(`${addDays(d, -8)}T12:00`, tz())).toISOString();
    const to = new Date(zonedToIso(`${addDays(d, 1)}T00:00`, tz())).toISOString();
    const recs = await api.get<SyncRecord[]>(`/records?kinds=${KINDS.sleep}&from=${from}&to=${to}`).catch(() => []);
    if (d === date) sleepScore = scoreNights(nights(recs, tz()), tz()).get(d) ?? null;
  }
  $effect(() => { sleepScore = null; loadScore(date); });

  // The comment thread on this whole day (food, activity, check-ins): for a coach's notes on the day.
  // Only when there's a coach to talk to: a member on their own has no use for it.
  let dayThread = $state<string | null>(null);
  let dayCard = $state<HTMLElement>();
  let hasCoach = $state(!!session.viewing);
  if (!session.viewing) api.get<unknown[]>('/me/coaches').then((c) => (hasCoach = c.length > 0)).catch(() => {});
  $effect(() => {
    const d = date;
    dayThread = null;
    if (!hasCoach) return;
    api.get<{ id: string }>(`/days/thread?date=${d}`).then((t) => {
      if (d !== date) return;
      dayThread = t.id;
      // ?thread=1 (from a notification): scroll to it once it's there.
      if (route.params.get('thread')) setTimeout(() => dayCard?.scrollIntoView({ behavior: 'smooth', block: 'start' }), 300);
    }).catch(() => {});
  });

  /** An instant on the viewed day: now if it's today, otherwise midday. */
  const entryTime = () => (isToday ? new Date().toISOString() : zonedToIso(`${date}T12:00`, tz()));

  async function addFood(e: SubmitEvent) {
    e.preventDefault();
    if (!quickKcal) return;
    const startTime = entryTime();
    const mealType = mealForTime(isoToZoned(startTime, tz()).slice(11, 16));
    await api.push([{ id: newId(), kind: KINDS.nutrition, provenance: { origin: ORIGIN_ANVILFIT }, startTime, payload: { kcal: quickKcal, name: quickName || undefined, mealType } }]);
    quickKcal = null; quickName = '';
    await load();
  }
  /** "P 114/170 g · C 261/217 g · F 73/72 g" when targets are set, otherwise just the grams. */
  function macroNote(d: DaySummary): string {
    const mt = d.energy?.macroTargets;
    const part = (l: string, v: number, goal?: number) => `${l} ${num(v)}${goal != null ? `/${num(goal)}` : ''} g`;
    return [part('P', d.macros.proteinG, mt?.proteinG), part('C', d.macros.carbsG, mt?.carbsG), part('F', d.macros.fatG, mt?.fatG)].join(' · ');
  }
  /** Which workouts the day's distance came from, and any ride (not counted on foot). */
  function distanceNote(d: DaySummary): string {
    const parts: string[] = [];
    if (d.runM) parts.push(`${distance(d.runM, units())} run`);
    if (d.walkM) parts.push(`${distance(d.walkM, units())} walk`);
    const note = parts.length ? `Workouts: ${parts.join(' + ')}` : '';
    return [note, d.rideM ? `plus ${distance(d.rideM, units())} cycling` : ''].filter(Boolean).join(' · ');
  }
</script>

<div class="spread head">
  <div>
    <h1>{isToday ? 'Today' : longDate(date)}</h1>
    {#if isToday}<p class="muted">{longDate(date)}</p>{/if}
  </div>
  <div class="row">
    <button onclick={() => go('today', { date: addDays(date, -1) })} aria-label="Previous day">‹</button>
    <input type="date" value={date} max={todayIn(tz())} onchange={(e) => go('today', { date: e.currentTarget.value })} aria-label="Choose day" />
    <button onclick={() => go('today', { date: addDays(date, 1) })} disabled={isToday} aria-label="Next day">›</button>
    {#if !isToday}<button onclick={() => go('today')}>Today</button>{/if}
  </div>
</div>

{#if error}<p class="error" role="alert">{error}</p>{/if}

{#if day}
  {#if !day.profileComplete}
    <div class="banner">Add your sex, birth date and height in <a href="#/settings">Settings</a> to get a calorie target.</div>
  {/if}

  <section class="grid">
    {#if day.energy}
      <div class="card hero">
        {#if day.energy.remainingKcal >= 0}
          <div class="small muted">Calories left {isToday ? 'today' : 'that day'}</div>
          <div class="big">{num(day.energy.remainingKcal)}</div>
        {:else}
          <div class="small muted">Over target by</div>
          <div class="big over">{num(-day.energy.remainingKcal)}</div>
        {/if}
        <div class="muted">{num(day.intakeKcal)} eaten of a {num(day.energy.target.targetKcal)} kcal target</div>
        <div class="meter" role="meter" aria-valuemin="0" aria-valuemax={day.energy.target.targetKcal} aria-valuenow={day.intakeKcal} aria-label="Calories eaten">
          <div style:width={`${Math.min(100, (day.intakeKcal / day.energy.target.targetKcal) * 100)}%`} class:over={day.intakeKcal > day.energy.target.targetKcal}></div>
        </div>
        <details>
          <summary class="small">How this target was worked out</summary>
          <table>
            <tbody>
              {#each day.energy.target.steps as s}
                <tr><td>{s.label}</td><td class="num">{s.kcal >= 0 && s !== day.energy.target.steps[0] ? '+' : ''}{num(s.kcal)}</td></tr>
              {/each}
              <tr><th>Target</th><th class="num">{num(day.energy.target.targetKcal)}</th></tr>
            </tbody>
          </table>
          <p class="small muted">
            BMR {num(day.energy.bmr)} kcal ({day.energy.bmrMethod.replaceAll('_', ' ').toLowerCase()}).
            TDEE {day.energy.tdee.source === 'ADAPTIVE'
              ? `learned from ${day.energy.tdee.completeDaysInWindow} logged days and your weight trend`
              : 'is an estimate (BMR × activity level) until there are enough logged days'}.
          </p>
        </details>
      </div>
    {/if}

    {#if isToday}<Announcements />{/if}
    <TodayTasks {date} />
    <MoodCard {date} tz={tz()} {entryTime} />
    {#if session.settings?.fasting?.enabled}
      <FastingCard {date} tz={tz()} {isToday} defaultGoal={session.settings.fasting.goalHours} />
    {/if}

    <div class="tiles">
      <StatTile label="Eaten" value={`${num(day.intakeKcal)} kcal`} note={macroNote(day)} />
      <StatTile label="Active calories" value={`${num(day.energy?.activeKcal ?? day.sessions.reduce((a, s) => a + (s.activeKcal ?? 0), 0))} kcal`} note={`${day.sessions.length} workout${day.sessions.length === 1 ? '' : 's'}`} />
      <StatTile label="Steps" value={num(day.steps)} />
      <StatTile label="Walked & ran" value={day.distanceOnFootM ? distance(day.distanceOnFootM, units()) : '—'} note={distanceNote(day)} />
      <StatTile label="Resting HR" value={day.restingHr ? `${day.restingHr} bpm` : '—'} />
      <StatTile label="Sleep" value={day.sleep ? duration(day.sleep.minutes) : '—'} note={day.sleep ? `${time(day.sleep.start, tz())}–${time(day.sleep.end, tz())}${sleepScore ? ` · score ${sleepScore.score} (${scoreLabel(sleepScore.score).toLowerCase()})` : ''}` : 'Not recorded: add it'}
        onclick={day.sleep ? () => openSleep(day!.sleep!) : () => go('log', { date })} />
      <StatTile label="Weight" value={weight(day.latestWeightKg, units())} note={day.weightTrendKg ? `trend ${weight(day.weightTrendKg, units())}` : ''} />
      <StatTile label="Body fat" value={day.latestBodyFatPct ? `${num(day.latestBodyFatPct, 1)} %` : '—'} />
      {#if day.floors}<StatTile label="Floors climbed" value={num(day.floors)} />{/if}
      {#if day.wheelchairPushes}<StatTile label="Wheelchair pushes" value={num(day.wheelchairPushes)} />{/if}
      {#if day.mindfulSessions}<StatTile label="Mindfulness" value={`${day.mindfulMinutes} min`} note={`${day.mindfulSessions} session${day.mindfulSessions === 1 ? '' : 's'}`} />{/if}
    </div>

    <div class="three-col">
      <WaterCard {date} tz={tz()} totalMl={day.hydrationMl} goalMl={day.waterGoalMl} {entryTime} onchange={load} />
      <div class="card writes">
        <h2>Quick add food</h2>
        <div class="grid">
          <form class="row" onsubmit={addFood}>
            <input placeholder="Food (optional)" bind:value={quickName} aria-label="Food name" />
            <input type="number" min="1" max="10000" placeholder="kcal" bind:value={quickKcal} aria-label="Calories" style="width: 90px" />
            <button class="primary">Add food</button>
          </form>
          <p class="small muted">More options (macros, workouts, other days) on the <a href="#/log">Log</a> page. Check-ins and measurements are on <a href="#/checkins">Check-ins</a>.</p>
        </div>
      </div>

      <div class="card">
        <h2>Workouts</h2>
        {#if !day.sessions.length}
          <p class="muted small">No workouts{isToday ? ' yet today' : ''}.</p>
        {:else}
          <ul class="sessions">
            {#each day.sessions as s}
              <li>
                <div class="spread">
                  <button class="entry" onclick={() => openWorkout(s.id)}>{s.title ?? exerciseLabel(s.type)}</button>
                  <span class="small muted">{time(s.start, tz())} · {duration(s.durationMin)}</span>
                </div>
                <div class="small row stats">
                  {#if s.activeKcal}<span>{num(s.activeKcal)} kcal active</span>{/if}
                  {#if s.avgHr}<span>HR avg {s.avgHr} / max {s.maxHr}</span>{/if}
                  {#if s.distanceM}<span>{distance(s.distanceM, units())}</span>{/if}
                  {#if s.elevationGainM}<span>↑ {num(s.elevationGainM)} m</span>{/if}
                  {#if s.steps}<span>{num(s.steps)} steps</span>{/if}
                </div>
                <div class="small muted">From {originLabel(s.origin)}{s.hasRoute ? ' · has route' : ''}</div>
              </li>
            {/each}
          </ul>
        {/if}
        <a class="small" href={`#/heart`}>See heart rate</a>
      </div>
    </div>
  </section>
{:else if !error}
  <p class="muted">Loading…</p>
{/if}

{#if day && dayThread}
  <section class="card day-thread" bind:this={dayCard}>
    <CommentThread recordId={dayThread} title={isToday ? 'Comments on today' : 'Comments on this day'}
      empty={session.viewing ? `Comment on ${session.viewing.displayName || session.viewing.email}'s day as a whole: their food, activity, how it went. They'll see it here.` : 'Your coaches can comment on your day as a whole here, and you can reply.'} />
  </section>
{/if}

<WorkoutDialog bind:this={workoutDialog} onsaved={load} />
<SleepDialog bind:this={sleepDialog} tz={tz()} onchanged={load} />

<style>
  .day-thread { margin-top: 16px; }
  .day-thread :global(.thread) { border-top: 0; padding-top: 0; }
  .head { margin-bottom: 16px; }
  .three-col { display: grid; gap: 16px; grid-template-columns: repeat(auto-fit, minmax(280px, 1fr)); margin-top: 16px; }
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
