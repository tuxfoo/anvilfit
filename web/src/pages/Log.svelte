<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Food diary (by meal), water and workouts for any day. Everything syncs to the phone like any other change. -->
<script lang="ts">
  import { api, newId } from '../lib/api';
  import { addDays, exerciseLabel, nowZoned, num, zonedToIso, originLabel, time, todayIn, distance } from '../lib/format';
  import { go, route } from '../lib/router.svelte';
  import { tz, units } from '../lib/session.svelte';
  import { KINDS, ORIGIN_ANVILFIT, type DaySummary, type MacroTargets, type SyncRecord } from '../lib/types';
  import FoodDiary from '../components/FoodDiary.svelte';
  import FoodDialog from '../components/FoodDialog.svelte';
  import { mealForTime, type Meal } from '../lib/nutrition';

  const date = $derived(route.params.get('date') ?? todayIn(tz()));
  let records = $state<SyncRecord[]>([]);
  let error = $state('');
  let busy = $state(false);

  // The default time for new entries: now on today, otherwise noon on the chosen day.
  const defaultTime = () => (date !== todayIn(tz()) ? `${date}T12:00` : nowZoned(tz()));

  let targetKcal = $state<number | null>(null);
  let macroTargets = $state<MacroTargets | null>(null);
  let foodDialog: FoodDialog;

  /** New food defaults to now on today; on other days, to a typical time for the chosen meal. */
  const mealTimes: Record<Meal, string> = { BREAKFAST: '08:00', LUNCH: '12:30', DINNER: '19:00', SNACK: '15:30' };
  function addFood(meal?: Meal) {
    const now = nowZoned(tz());
    const isToday = date === todayIn(tz());
    const m = meal ?? (isToday ? mealForTime(now.slice(11, 16)) : 'SNACK');
    foodDialog.add(m, isToday && (!meal || mealForTime(now.slice(11, 16)) === meal) ? now : `${date}T${mealTimes[m]}`);
  }
  let water = $state({ ml: 250 as number | null, at: '' });
  let workout = $state({ type: 'RUNNING', title: '', at: '', minutes: 30 as number | null, activeKcal: null as number | null, distanceKm: null as number | null });
  const types = ['RUNNING', 'WALKING', 'HIKING', 'BIKING', 'STRENGTH_TRAINING', 'HIIT', 'YOGA', 'PILATES', 'GROUP_FITNESS', 'SWIMMING', 'ROWING', 'ELLIPTICAL', 'OTHER'];

  async function load() {
    error = '';
    water.at = workout.at = defaultTime();
    const from = zonedToIso(`${date}T00:00`, tz());
    const to = zonedToIso(`${addDays(date, 1)}T00:00`, tz());
    try {
      const [recs, day] = await Promise.all([
        api.get<SyncRecord[]>(`/records?kinds=${KINDS.nutrition},${KINDS.hydration},${KINDS.session}&from=${from}&to=${to}`),
        api.get<DaySummary>(`/dashboard/day?date=${date}`),
      ]);
      records = recs;
      targetKcal = day.energy?.target.targetKcal ?? null;
      macroTargets = day.energy?.macroTargets ?? null;
    } catch (e) { error = e instanceof Error ? e.message : 'Could not load entries'; }
  }
  $effect(() => { void date; load(); });

  async function save(fn: () => Promise<unknown>) {
    busy = true; error = '';
    try { await fn(); await load(); }
    catch (e) { error = e instanceof Error ? e.message : 'Could not save'; }
    finally { busy = false; }
  }

  const own = { origin: ORIGIN_ANVILFIT };

  const addWater = (e: SubmitEvent) => { e.preventDefault(); save(() =>
    api.push([{ id: newId(), kind: KINDS.hydration, provenance: own, startTime: zonedToIso(water.at, tz()), payload: { volumeMl: water.ml } }])); };

  const addWorkout = (e: SubmitEvent) => { e.preventDefault(); save(async () => {
    const start = new Date(zonedToIso(workout.at, tz()));
    const end = new Date(start.getTime() + (workout.minutes ?? 0) * 60_000);
    const km = workout.distanceKm == null ? null : units() === 'IMPERIAL' ? workout.distanceKm * 1.609344 : workout.distanceKm;
    await api.push([{ id: newId(), kind: KINDS.session, provenance: own, startTime: start.toISOString(), endTime: end.toISOString(), payload: {
      type: workout.type, title: workout.title || undefined, activeKcal: workout.activeKcal ?? undefined, distanceM: km != null ? km * 1000 : undefined,
    } }]);
    workout = { ...workout, title: '', activeKcal: null, distanceKm: null };
  }); };

  const byKind = (k: string) => records.filter((r) => r.kind === k);
  const p = (r: SyncRecord) => r.payload as Record<string, any>;
</script>

<div class="spread head">
  <div>
    <h1>Log</h1>
    <p class="muted">Food, water and workouts for any day. Entries from other apps (via Health Connect) are read-only here.</p>
  </div>
  <div class="row">
    <button onclick={() => go('log', { date: addDays(date, -1) })} aria-label="Previous day">‹</button>
    <input type="date" value={date} max={todayIn(tz())} onchange={(e) => go('log', { date: e.currentTarget.value })} aria-label="Choose day" />
    <button onclick={() => go('log', { date: addDays(date, 1) })} disabled={date === todayIn(tz())} aria-label="Next day">›</button>
  </div>
</div>
{#if error}<p class="error" role="alert">{error}</p>{/if}

<div class="spread food-head">
  <h2>Food</h2>
  <button class="primary" onclick={() => addFood()}>Add food</button>
</div>
<FoodDiary entries={byKind(KINDS.nutrition)} tz={tz()} {targetKcal} {macroTargets} onopen={(r) => foodDialog.open(r)} onadd={(m) => addFood(m)} />
<FoodDialog bind:this={foodDialog} onsaved={load} />

<div class="two-col lower">
  <section class="card">
    <h2>Water</h2>
    <form class="form-grid" onsubmit={addWater}>
      <label>Amount (ml) <input type="number" min="1" max="5000" bind:value={water.ml} required /></label>
      <label>When <input type="datetime-local" bind:value={water.at} required /></label>
      <div><button class="primary" disabled={busy}>Add water</button></div>
    </form>
    <ul class="entries">
      {#each byKind(KINDS.hydration) as r}
        <li class="spread">
          <span>{num(p(r).volumeMl)} ml <span class="small muted">{time(r.startTime, tz())} · {originLabel(r.provenance.origin)}</span></span>
          {#if r.provenance.origin === ORIGIN_ANVILFIT}<button class="danger small-btn" onclick={() => save(() => api.remove(r))}>Delete</button>{/if}
        </li>
      {:else}<li class="muted small">No water logged this day.</li>{/each}
    </ul>
  </section>

  <section class="card">
    <h2>Workout</h2>
    <form class="form-grid" onsubmit={addWorkout}>
      <label>Type
        <select bind:value={workout.type}>{#each types as t}<option value={t}>{exerciseLabel(t)}</option>{/each}</select>
      </label>
      <label>Title <input bind:value={workout.title} placeholder="optional" /></label>
      <label>Start <input type="datetime-local" bind:value={workout.at} required /></label>
      <label>Duration (min) <input type="number" min="1" max="1440" bind:value={workout.minutes} required /></label>
      <label>Active calories <input type="number" min="0" bind:value={workout.activeKcal} /></label>
      <label>Distance ({units() === 'IMPERIAL' ? 'mi' : 'km'}) <input type="number" min="0" step="0.01" bind:value={workout.distanceKm} /></label>
      <div><button class="primary" disabled={busy}>Add workout</button></div>
    </form>
    <p class="small muted">GPS route files (GPX, TCX, FIT…) will be importable here soon.</p>
    <ul class="entries">
      {#each byKind(KINDS.session) as r}
        <li class="spread">
          <span>{p(r).title ?? exerciseLabel(p(r).type)} <span class="small muted">{time(r.startTime, tz())}{p(r).distanceM ? ` · ${distance(p(r).distanceM, units())}` : ''} · {originLabel(r.provenance.origin)}</span></span>
          {#if r.provenance.origin === ORIGIN_ANVILFIT}<button class="danger small-btn" onclick={() => save(() => api.remove(r))}>Delete</button>{/if}
        </li>
      {:else}<li class="muted small">No workouts this day.</li>{/each}
    </ul>
  </section>
</div>

<style>
  .head { margin-bottom: 16px; }
  .food-head { margin-bottom: 8px; }
  .food-head h2 { margin: 0; }
  .lower { margin-top: 8px; }
  .entries { list-style: none; padding: 0; margin: 16px 0 0; display: grid; gap: 6px; }
  .entries li { border-top: 1px solid var(--border); padding-top: 6px; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
</style>
