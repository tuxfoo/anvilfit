<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Food diary (by meal), water, workouts and sleep for any day. Everything syncs to the phone like any other change. -->
<script lang="ts">
  import { trackForm } from '../lib/recovery.svelte';
  import Resource from '../components/Resource.svelte';
  import { latestOnly } from '../lib/latest';
  import { t } from '../lib/i18n.svelte';
  import { api, newId } from '../lib/api';
  import { distanceUnit, addDays, dateTime, duration, exerciseLabel, isoToZoned, nowZoned, num, zonedToIso, originLabel, time, todayIn, distance, workoutTitle } from '../lib/format';
  import { noFuture } from '../lib/noFuture';
  import { go, route } from '../lib/router.svelte';
  import { notSharedWithMe, tz, units } from '../lib/session.svelte';
  import { KINDS, ORIGIN_ANVILFIT, type DaySummary, type MacroTargets, type SyncRecord } from '../lib/types';
  import FoodDiary from '../components/FoodDiary.svelte';
  import FoodDialog from '../components/FoodDialog.svelte';
  import WorkoutDialog from '../components/WorkoutDialog.svelte';
  import SleepDialog from '../components/SleepDialog.svelte';
  import SleepStages from '../components/SleepStages.svelte';
  import { STAGE_ROWS, summarize } from '../lib/sleep';
  import CommentBadge from '../components/CommentBadge.svelte';
  import { commentable, type ThreadCount } from '../lib/comments';
  import { MEAL_TIMES, mealForTime, type Meal } from '../lib/nutrition';
  import { loggedName, type PlanDayView, type PlannedFood } from '../lib/mealplans';

  const date = $derived(route.params.get('date') ?? todayIn(tz()));
  let records = $state.raw<SyncRecord[]>([]);
  let error = $state('');
  let busy = $state(false);

  // The default time for new entries: now on today, otherwise noon on the chosen day.
  const defaultTime = () => (date !== todayIn(tz()) ? `${date}T12:00` : nowZoned(tz()));

  let targetKcal = $state<number | null>(null);
  let macroTargets = $state.raw<MacroTargets | null>(null);
  let foodDialog: FoodDialog;
  let workoutDialog: WorkoutDialog;
  let sleepDialog: SleepDialog;
  let importResults = $state<{ file: string; ok: boolean; text: string; record?: SyncRecord }[]>([]);
  let importing = $state('');
  let mergeImports = $state(true);

  /**
   * Workouts from route files, one at a time. Files without times (plain KML/GeoJSON) use the Start
   * and Duration above; files with times ignore them. With "add to a matching workout", a file that
   * overlaps a workout already logged (e.g. from a watch app without GPS) adds its route to it.
   * One file opens its workout; several list what happened to each.
   */
  async function importRoutes(e: Event) {
    const input = e.currentTarget as HTMLInputElement;
    const files = [...(input.files ?? [])];
    input.value = '';
    if (importing || !files.length) return;
    importResults = []; error = '';
    for (const [i, file] of files.entries()) {
      importing = files.length > 1 ? t('log.importingN', { n: i + 1, count: files.length }) : t('log.importing');
      try {
        const q = new URLSearchParams({ filename: file.name, start: zonedToIso(workout.at, tz()), durationMin: String(workout.minutes ?? 30), merge: String(mergeImports) });
        const res = await api.upload<{ workout: SyncRecord; heartRateSamples: number; merged?: boolean }>(`/import/route?${q}`, file);
        const w = res.workout;
        const name = workoutTitle((w.payload as any).title, (w.payload as any).type) || exerciseLabel((w.payload as any).type);
        const when = dateTime(w.startTime, tz());
        importResults.push({ file: file.name, ok: true, record: w,
          text: ((s: string) => res.heartRateSamples ? t('log.withHr', { text: s, count: res.heartRateSamples }) : s)(t(res.merged ? 'log.addedRoute' : 'log.imported', { name, when })) });
      } catch (err) { importResults.push({ file: file.name, ok: false, text: err instanceof Error ? err.message : t('log.couldNotImport') }); }
    }
    importing = '';
    const done = importResults.filter((r) => r.ok);
    if (files.length === 1 && done.length === 1) {
      const w = done[0].record!;
      const day = isoToZoned(w.startTime, tz()).slice(0, 10);
      if (day !== date) go('log', { date: day }); else await load();
      workoutDialog.open(w);
    } else await load();
  }

  /** New food defaults to now on today; on other days, to a typical time for the chosen meal. */
  function addFood(meal?: Meal) {
    const now = nowZoned(tz());
    const isToday = date === todayIn(tz());
    const m = meal ?? (isToday ? mealForTime(now.slice(11, 16)) : 'SNACK');
    foodDialog.add(m, isToday && (!meal || mealForTime(now.slice(11, 16)) === meal) ? now : `${date}T${MEAL_TIMES[m]}`);
  }
  let water = $state({ ml: 250 as number | null, at: '' });
  // Sleep counts for the day you woke up, like on Today (the server's rule too).
  let sleep = $state({ bed: '', wake: '' });
  let dayBounds = $state({ from: '', to: '' });
  const sleeps = $derived(records.filter((r) => r.kind === KINDS.sleep && r.endTime && r.endTime >= dayBounds.from && r.endTime < dayBounds.to));
  const sleepMinutes = $derived.by(() => {
    if (!sleep.bed || !sleep.wake) return null;
    return (Date.parse(zonedToIso(sleep.wake, tz())) - Date.parse(zonedToIso(sleep.bed, tz()))) / 60_000;
  });
  const sleepProblem = $derived(
    sleepMinutes == null ? '' : sleepMinutes <= 0 ? t('sleep.dialog.wokeAfter') : sleepMinutes > 24 * 60 ? t('sleep.dialog.over24') : '',
  );
  let workout = $state({ type: 'RUNNING', title: '', at: '', minutes: 30 as number | null, activeKcal: null as number | null, distanceKm: null as number | null });
  const types = ['RUNNING', 'WALKING', 'HIKING', 'BIKING', 'STRENGTH_TRAINING', 'HIIT', 'YOGA', 'PILATES', 'GROUP_FITNESS', 'SWIMMING', 'ROWING', 'ELLIPTICAL', 'OTHER'];

  // Update in place so the date effect doesn't reset restored times.
  const waterForm = trackForm(() => 'water:' + date, () => water, (fields) => Object.assign(water, fields));
  const workoutForm = trackForm(() => 'workout:' + date, () => workout, (fields) => Object.assign(workout, fields));
  const sleepForm = trackForm(() => 'sleep:' + date, () => sleep, (fields) => Object.assign(sleep, fields));

  const gate = latestOnly();
  async function load() {
    const run = gate.start();
    error = '';
    const from = zonedToIso(`${date}T00:00`, tz());
    const to = zonedToIso(`${addDays(date, 1)}T00:00`, tz());
    dayBounds = { from: new Date(from).toISOString(), to: new Date(to).toISOString() };
    try {
      const [recs, day] = await Promise.all([
        api.get<SyncRecord[]>(`/records?kinds=${KINDS.nutrition},${KINDS.hydration},${KINDS.session},${KINDS.sleep}&from=${from}&to=${to}&routes=0`),
        api.get<DaySummary>(`/dashboard/day?date=${date}`),
      ]);
      if (gate.stale(run)) return; // another day picked meanwhile
      records = recs;
      loadCounts();
      // ?open=<id> (from a notification or another page): show that entry.
      const want = route.params.get('open');
      if (want) {
        // Not on this day's list (sleep counts for the day you woke up): fetch it.
        const listed = recs.find((x) => x.id === want);
        const r = listed ?? await api.get<SyncRecord>(`/records/${encodeURIComponent(want)}`);
        if (gate.stale(run)) return;
        history.replaceState(null, '', location.hash.replace(/[?&]open=[^&]*/, '').replace(/#\/log&/, '#/log?'));
        if (r?.kind === KINDS.session) {
          if (listed) await workoutDialog.openById(r.id); // the list has no routes
          else workoutDialog.open(r);
          if (gate.stale(run)) return;
        } else if (r?.kind === KINDS.nutrition) foodDialog.open(r);
        else if (r?.kind === KINDS.sleep) openSleep(r);
      }
      targetKcal = day.energy?.target.targetKcal ?? null;
      macroTargets = day.energy?.macroTargets ?? null;
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : t('log.couldNotLoad'); }
  }
  $effect(() => {
    void date;
    waterForm.saved(); workoutForm.saved(); sleepForm.saved();
    water = { ml: 250, at: defaultTime() };
    workout = { type: 'RUNNING', title: '', at: defaultTime(), minutes: 30, activeKcal: null, distanceKm: null };
    sleep = { bed: `${addDays(date, -1)}T23:00`, wake: `${date}T07:00` };
    countsGate.start();
    records = []; counts = {}; targetKcal = macroTargets = null;
    load();
  });

  // What the followed meal plan has for the day (none: no plan, or before it starts).
  let plan = $state.raw<PlanDayView | null>(null);
  $effect(() => { void date; plan = null; });
  /** Logs a planned food as eaten: now, if it's today and that meal; otherwise at the meal's usual time. */
  function logPlanned(f: PlannedFood, meal: Meal) {
    const now = nowZoned(tz());
    const at = date === todayIn(tz()) && mealForTime(now.slice(11, 16)) === meal ? now : `${date}T${MEAL_TIMES[meal]}`;
    const n = (v: number | null | undefined) => v ?? undefined;
    return save(() => api.push([{
      id: newId(), kind: KINDS.nutrition, provenance: { origin: ORIGIN_ANVILFIT }, startTime: new Date(zonedToIso(at, tz())).toISOString(),
      payload: { name: loggedName(f), kcal: f.kcal ?? 0, proteinG: n(f.proteinG), carbsG: n(f.carbsG), fatG: n(f.fatG), mealType: meal },
    }]));
  }

  let counts = $state.raw<Record<string, ThreadCount>>({});
  const countsGate = latestOnly();
  async function loadCounts() {
    const run = countsGate.start();
    const ids = records.filter(commentable).map((r) => r.id);
    const c = ids.length ? await api.get<Record<string, ThreadCount>>(`/comments/counts?records=${ids.join(',')}`).catch((e) => { if (!countsGate.stale(run)) error = e.message; return counts; }) : {};
    if (!countsGate.stale(run)) counts = c;
  }

  async function save(fn: () => Promise<unknown>) {
    if (busy) return;
    busy = true; error = '';
    try { await fn(); await load(); }
    catch (e) { error = e instanceof Error ? e.message : t('common.couldNotSave'); }
    finally { busy = false; }
  }

  const own = { origin: ORIGIN_ANVILFIT };

  const addWater = (e: SubmitEvent) => { e.preventDefault(); save(async () => {
    await api.push([{ id: newId(), kind: KINDS.hydration, provenance: own, startTime: zonedToIso(water.at, tz()), payload: { volumeMl: water.ml } }]);
    waterForm.saved();
  }); };

  const addWorkout = (e: SubmitEvent) => { e.preventDefault(); save(async () => {
    const start = new Date(zonedToIso(workout.at, tz()));
    const end = new Date(start.getTime() + (workout.minutes ?? 0) * 60_000);
    const km = workout.distanceKm == null ? null : units() === 'IMPERIAL' ? workout.distanceKm * 1.609344 : workout.distanceKm;
    await api.push([{ id: newId(), kind: KINDS.session, provenance: own, startTime: start.toISOString(), endTime: end.toISOString(), payload: {
      type: workout.type, title: workout.title || undefined, activeKcal: workout.activeKcal ?? undefined, distanceM: km != null ? km * 1000 : undefined,
    } }]);
    workoutForm.saved();
    workout = { ...workout, title: '', activeKcal: null, distanceKm: null };
  }); };

  const addSleep = (e: SubmitEvent) => { e.preventDefault(); if (sleepProblem) return;
    const start = new Date(zonedToIso(sleep.bed, tz())).toISOString();
    const end = new Date(zonedToIso(sleep.wake, tz())).toISOString();
    // Two records for the same night would count it twice.
    const clash = records.find((r) => r.kind === KINDS.sleep && r.endTime && r.startTime < end && r.endTime > start);
    if (clash && !confirm(t('log.confirmOverlap', { from: time(clash.startTime, tz()), to: time(clash.endTime!, tz()), origin: originLabel(clash.provenance.origin) }))) return;
    save(async () => {
      await api.push([{ id: newId(), kind: KINDS.sleep, provenance: own, startTime: start, endTime: end, payload: {} }]);
      sleepForm.saved();
    });
  };
  const openSleep = (r: SyncRecord) => sleepDialog.open({ start: r.startTime, end: r.endTime!, id: r.id, origin: r.provenance.origin });

  const byKind = (k: string) => records.filter((r) => r.kind === k);
  const p = (r: SyncRecord) => r.payload as Record<string, any>;
</script>

<Resource read={() => api.get<PlanDayView | undefined>(`/meal-plans/day?date=${date}`)} apply={(p) => { plan = p ?? null; }} />

<div class="spread head">
  <div>
    <h1>{t('log.log')}</h1>
    <p class="muted">{t('log.foodWaterWorkoutsSleep')}</p>
  </div>
  <div class="row">
    <button onclick={() => go('log', { date: addDays(date, -1) })} aria-label={t('log.previousDay')}>‹</button>
    <input type="date" value={date} max={todayIn(tz())} onchange={(e) => go('log', { date: e.currentTarget.value })} aria-label={t('log.chooseDay')} />
    <button onclick={() => go('log', { date: addDays(date, 1) })} disabled={date === todayIn(tz())} aria-label={t('log.nextDay')}>›</button>
  </div>
</div>
{#if error}<p class="error" role="alert">{error} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.reload')}</button></p>{/if}

<div class="spread food-head">
  <h2>{t('log.food')}</h2>
  <button class="primary writes" onclick={() => addFood()}>{t('log.addFood')}</button>
</div>
{#if notSharedWithMe('food')}<p class="muted small">{t('viewing.notSharedHere')}</p>{:else}<FoodDiary entries={byKind(KINDS.nutrition)} tz={tz()} {targetKcal} {macroTargets} onopen={(r) => foodDialog.open(r)} onadd={(m) => addFood(m)} {counts} {plan} onlog={logPlanned} />{/if}
<FoodDialog bind:this={foodDialog} onsaved={load} oncomments={loadCounts} />
<SleepDialog bind:this={sleepDialog} tz={tz()} onchanged={load} />

<div class="two-col lower">
  <section class="card">
    <h2>{t('log.water')}</h2>
    {#if notSharedWithMe('food')}<p class="muted small">{t('viewing.notSharedHere')}</p>{:else}
    <form class="form-grid writes" oninput={waterForm.input} onsubmit={addWater}>
      <label>{t('log.amountMl')} <input type="number" min="1" max="5000" bind:value={water.ml} required /></label>
      <label>{t('log.when')} <input type="datetime-local" bind:value={water.at} use:noFuture={tz()} required /></label>
      <div><button class="primary" disabled={busy}>{t('log.addWater')}</button></div>
    </form>
    <ul class="entries">
      {#each byKind(KINDS.hydration) as r (r.id)}
        <li class="spread">
          <span>{t('water.ml', { ml: num(p(r).volumeMl) })} <span class="small muted">{time(r.startTime, tz())} · {originLabel(r.provenance.origin)}</span></span>
          <button class="danger small-btn writes" onclick={() => confirm(t('common.confirmDelete')) && save(() => api.remove(r))}>{t('common.delete')}</button>
        </li>
      {:else}<li class="muted small">{t('log.noWaterLoggedDay')}</li>{/each}
    </ul>
    {/if}
  </section>

  <section class="card">
    <h2>{t('log.workout')}</h2>
    {#if notSharedWithMe('workouts')}<p class="muted small">{t('viewing.notSharedHere')}</p>{:else}
    <form class="form-grid writes" oninput={workoutForm.input} onsubmit={addWorkout}>
      <label>{t('log.type')}
        <select bind:value={workout.type}>{#each types as t}<option value={t}>{exerciseLabel(t)}</option>{/each}</select>
      </label>
      <label>{t('log.title')} <input bind:value={workout.title} placeholder={t('log.optional')} /></label>
      <label>{t('log.start')} <input type="datetime-local" bind:value={workout.at} use:noFuture={tz()} required /></label>
      <label>{t('log.durationMin')} <input type="number" min="1" max="1440" bind:value={workout.minutes} required /></label>
      <label>{t('log.activeCalories')} <input type="number" min="0" bind:value={workout.activeKcal} /></label>
      <label>{t('log.distanceUnit', { unit: distanceUnit(units()) })} <input type="number" min="0" step="0.01" bind:value={workout.distanceKm} /></label>
      <div><button class="primary" disabled={busy}>{t('log.addWorkout')}</button></div>
    </form>
    <div class="import writes">
      <label class="filebtn" class:disabled={!!importing}>
        {importing || t('log.importFiles')}
        <input type="file" aria-describedby={importResults.some(r => !r.ok) ? 'import-results' : undefined} multiple accept=".gpx,.tcx,.fit,.kml,.kmz,.geojson,.json" onchange={importRoutes} disabled={!!importing} />
      </label>
      <span class="small muted">{t('log.gpxTcxFitKml')}</span>
      <label class="merge small"><input type="checkbox" bind:checked={mergeImports} /> {t('log.addRouteMatchingWorkout')}</label>
    </div>
    <span class="sr-only" role="status">{importing ? t('log.importing') : importResults.length ? t('log.importSummary', { count: importResults.length, failed: importResults.filter(r => !r.ok).length }) : ''}</span>
    {#if importResults.length}
      <ul class="results small" id="import-results">
        {#each importResults as r (r)}
          <li class:error={!r.ok}>
            {#if r.ok && r.record}<button class="entry" onclick={() => { const w = r.record!; const day = isoToZoned(w.startTime, tz()).slice(0, 10); if (day !== date) go('log', { date: day }); workoutDialog.open(w); }}>{r.text}</button>
            {:else}<strong>{r.file}:</strong> {r.text}{/if}
          </li>
        {/each}
      </ul>
    {/if}
    {/if}
    <ul class="entries">
      {#each byKind(KINDS.session) as r (r.id)}
        <li class="spread">
          <span><button class="entry" onclick={() => workoutDialog.openById(r.id).catch((e) => (error = e.message))}>{workoutTitle(p(r).title, p(r).type) || exerciseLabel(p(r).type)}</button><CommentBadge count={counts[r.id]} /> <span class="small muted">{time(r.startTime, tz())}{p(r).distanceM ? ` · ${distance(p(r).distanceM, units())}` : ''} · {originLabel(r.provenance.origin)}</span></span>
          <button class="danger small-btn writes" onclick={() => confirm(t('common.confirmDelete')) && save(() => api.remove(r))}>{t('common.delete')}</button>
        </li>
      {:else}<li class="muted small">{t('log.noWorkoutsDay')}</li>{/each}
    </ul>
  </section>
</div>

<section class="card sleep-card">
  <h2>{t('log.sleep')}</h2>
  <form class="sleep-form writes" oninput={sleepForm.input} onsubmit={addSleep}>
    <label>{t('log.wentBed')} <input type="datetime-local" bind:value={sleep.bed} aria-invalid={!!sleepProblem} aria-describedby={sleepProblem ? 'log-time' : undefined} use:noFuture={tz()} required /></label>
    <label>{t('log.wokeUp')} <input type="datetime-local" bind:value={sleep.wake} aria-invalid={!!sleepProblem} aria-describedby={sleepProblem ? 'log-time' : undefined} use:noFuture={tz()} required /></label>
    <div class="sleep-add">
      <button class="primary" disabled={busy || !!sleepProblem}>{t('log.addSleep')}</button>
      {#if sleepProblem}<span id="log-time" role="alert" class="small error">{sleepProblem}</span>{:else if sleepMinutes}<span class="small muted">{duration(sleepMinutes)}</span>{/if}
    </div>
  </form>
  <p class="small muted">{t('log.nightsNapsPhoneWatch')}</p>
  {#if notSharedWithMe('sleep')}<p class="muted small">{t('viewing.notSharedHere')}</p>{:else}
  {#each sleeps as r (r.id)}
    {@const sum = summarize(r.startTime, r.endTime!, r.payload)}
    <article class="night">
      <div class="spread">
        <button class="entry" onclick={() => openSleep(r)}>{time(r.startTime, tz())}–{time(r.endTime!, tz())}</button><CommentBadge count={counts[r.id]} />
        <div class="row">
          <button class="small-btn writes" onclick={() => openSleep(r)}>{t('common.edit')}</button>
          <button class="danger small-btn writes" onclick={() => confirm(t('sleep.dialog.confirmDelete')) && save(() => api.remove(r))}>{t('common.delete')}</button>
        </div>
      </div>
      <dl class="facts small">
        <div><dt>{t('log.bed')}</dt><dd>{duration(Math.round(sum.totalMin))}</dd></div>
        {#if sum.segments.length}<div><dt>{t('log.asleep')}</dt><dd>{duration(Math.round(sum.asleepMin))}</dd></div>{/if}
        {#each STAGE_ROWS.filter((x) => sum.minutes[x.key]) as st (st.key)}<div><dt>{st.label}</dt><dd>{duration(Math.round(sum.minutes[st.key]!))}</dd></div>{/each}
        <div><dt>{t('log.source')}</dt><dd>{originLabel(r.provenance.origin)}</dd></div>
      </dl>
      {#if sum.segments.length}<SleepStages summary={sum} start={r.startTime} end={r.endTime!} tz={tz()} />{/if}
    </article>
  {:else}<p class="muted small">{t('log.noSleepLoggedDay')}</p>{/each}
  {/if}
</section>

<WorkoutDialog bind:this={workoutDialog} onsaved={load} oncomments={loadCounts} {types} />

<style>
  .sleep-card { margin-top: 16px; }
  .sleep-form { display: flex; gap: 12px; align-items: end; flex-wrap: wrap; }
  .sleep-form label { min-width: 200px; }
  .sleep-add { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; }
  .night { border-top: 1px solid var(--border); padding: 12px 0 4px; display: grid; gap: 8px; }
  .facts { display: flex; flex-wrap: wrap; gap: 6px 20px; margin: 0; }
  .facts dt { color: var(--text-secondary); }
  .facts dd { margin: 0; font-weight: 600; font-variant-numeric: tabular-nums; }
  .head { margin-bottom: 16px; }
  .results { list-style: none; padding: 0; margin: 6px 0; display: grid; gap: 2px; }
  .food-head { margin-bottom: 8px; }
  .food-head h2 { margin: 0; }
  .lower { margin-top: 8px; }
  .entries { list-style: none; padding: 0; margin: 16px 0 0; display: grid; gap: 6px; }
  .entries li { border-top: 1px solid var(--border); padding-top: 6px; }
  .entry { border: 0; background: none; padding: 0; color: var(--text-primary); font: inherit; font-weight: 500; cursor: pointer; text-align: left; }
  .entry:hover { color: var(--accent-text); text-decoration: underline; }
  .import { display: flex; gap: 12px; align-items: center; flex-wrap: wrap; margin-top: 12px; }
  .import span { flex: 1; min-width: 200px; }
  .import .merge { flex-basis: 100%; display: flex; gap: 8px; align-items: flex-start; }
  .import .merge input { margin-top: 3px; flex: none; }
  .filebtn { display: inline-block; padding: 8px 14px; border: 1px solid var(--border); border-radius: 8px; cursor: pointer; color: var(--text-primary); background: var(--surface-1); }
  .filebtn.disabled { opacity: 0.6; cursor: progress; }
  .filebtn:focus-within { outline: 2px solid var(--focus); outline-offset: 2px; }
  .filebtn input { position: absolute; width: 1px; height: 1px; opacity: 0; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
</style>
