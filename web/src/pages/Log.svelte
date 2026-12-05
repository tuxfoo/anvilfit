<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Manual logging for any day: food, water and workouts. Everything syncs to the phone like any other change. -->
<script lang="ts">
  import { api, newId } from '../lib/api';
  import { addDays, exerciseLabel, nowZoned, num, zonedToIso, originLabel, time, todayIn, distance } from '../lib/format';
  import { go, route } from '../lib/router.svelte';
  import { tz, units } from '../lib/session.svelte';
  import { KINDS, ORIGIN_ANVILFIT, type SyncRecord } from '../lib/types';

  const date = $derived(route.params.get('date') ?? todayIn(tz()));
  let records = $state<SyncRecord[]>([]);
  let error = $state('');
  let busy = $state(false);

  // The default time for new entries: now on today, otherwise noon on the chosen day.
  const defaultTime = () => (date !== todayIn(tz()) ? `${date}T12:00` : nowZoned(tz()));

  let food = $state({ name: '', kcal: null as number | null, proteinG: null as number | null, carbsG: null as number | null, fatG: null as number | null, at: '' });
  let water = $state({ ml: 250 as number | null, at: '' });
  let workout = $state({ type: 'RUNNING', title: '', at: '', minutes: 30 as number | null, activeKcal: null as number | null, distanceKm: null as number | null });
  const types = ['RUNNING', 'WALKING', 'HIKING', 'BIKING', 'STRENGTH_TRAINING', 'HIIT', 'YOGA', 'PILATES', 'GROUP_FITNESS', 'SWIMMING', 'ROWING', 'ELLIPTICAL', 'OTHER'];

  async function load() {
    error = '';
    food.at = water.at = workout.at = defaultTime();
    const from = zonedToIso(`${date}T00:00`, tz());
    const to = zonedToIso(`${addDays(date, 1)}T00:00`, tz());
    try {
      records = await api.get<SyncRecord[]>(`/records?kinds=${KINDS.nutrition},${KINDS.hydration},${KINDS.session}&from=${from}&to=${to}`);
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

  const addFood = (e: SubmitEvent) => { e.preventDefault(); save(async () => {
    await api.push([{ id: newId(), kind: KINDS.nutrition, provenance: own, startTime: zonedToIso(food.at, tz()), payload: {
      kcal: food.kcal, name: food.name || undefined, proteinG: food.proteinG ?? undefined, carbsG: food.carbsG ?? undefined, fatG: food.fatG ?? undefined,
    } }]);
    food = { name: '', kcal: null, proteinG: null, carbsG: null, fatG: null, at: food.at };
  }); };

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
    <p class="muted">Add food, water and workouts for any day. Entries from other apps are shown read-only.</p>
  </div>
  <div class="row">
    <button onclick={() => go('log', { date: addDays(date, -1) })} aria-label="Previous day">‹</button>
    <input type="date" value={date} max={todayIn(tz())} onchange={(e) => go('log', { date: e.currentTarget.value })} aria-label="Choose day" />
    <button onclick={() => go('log', { date: addDays(date, 1) })} disabled={date === todayIn(tz())} aria-label="Next day">›</button>
  </div>
</div>
{#if error}<p class="error" role="alert">{error}</p>{/if}

<div class="two-col">
  <section class="card">
    <h2>Food</h2>
    <form class="form-grid" onsubmit={addFood}>
      <label>Name <input bind:value={food.name} placeholder="e.g. Porridge" /></label>
      <label>Calories (kcal) <input type="number" min="0" max="10000" bind:value={food.kcal} required /></label>
      <label>Protein (g) <input type="number" min="0" step="0.1" bind:value={food.proteinG} /></label>
      <label>Carbs (g) <input type="number" min="0" step="0.1" bind:value={food.carbsG} /></label>
      <label>Fat (g) <input type="number" min="0" step="0.1" bind:value={food.fatG} /></label>
      <label>When <input type="datetime-local" bind:value={food.at} required /></label>
      <div><button class="primary" disabled={busy}>Add food</button></div>
    </form>
    <ul class="entries">
      {#each byKind(KINDS.nutrition) as r}
        <li class="spread">
          <span>{p(r).name ?? 'Food'} · <strong>{num(p(r).kcal)} kcal</strong> <span class="small muted">{time(r.startTime, tz())} · {originLabel(r.provenance.origin)}</span></span>
          {#if r.provenance.origin === ORIGIN_ANVILFIT}<button class="danger small-btn" onclick={() => save(() => api.remove(r))}>Delete</button>{/if}
        </li>
      {:else}<li class="muted small">No food logged this day.</li>{/each}
    </ul>
  </section>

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
  .entries { list-style: none; padding: 0; margin: 16px 0 0; display: grid; gap: 6px; }
  .entries li { border-top: 1px solid var(--border); padding-top: 6px; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
</style>
