<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<script lang="ts">
  import { api } from '../lib/api';
  import { addDays, num, todayIn, weight } from '../lib/format';
  import { session, tz, units } from '../lib/session.svelte';
  import EnergyChart from '../components/EnergyChart.svelte';
  import WeightChart from '../components/WeightChart.svelte';
  import StatTile from '../components/StatTile.svelte';
  import NutritionTrends from '../components/NutritionTrends.svelte';
  import type { EnergyDay } from '../lib/types';

  let range = $state(30);
  let days = $state<EnergyDay[]>([]);
  let error = $state('');

  async function load() {
    error = '';
    const to = todayIn(tz());
    try { days = await api.get<EnergyDay[]>(`/energy/days?from=${addDays(to, -(range - 1))}&to=${to}`); }
    catch (e) { error = e instanceof Error ? e.message : 'Could not load'; }
  }
  $effect(() => { void range; load(); });

  const logged = $derived(days.filter((d) => d.intakeKcal != null));
  const avgIntake = $derived(logged.length ? logged.reduce((a, d) => a + d.intakeKcal!, 0) / logged.length : null);
  const latestTdee = $derived([...days].reverse().find((d) => d.tdeeKcal != null)?.tdeeKcal ?? null);
  const trends = $derived(days.filter((d) => d.trendKg != null));
  const change = $derived(trends.length > 1 ? trends.at(-1)!.trendKg! - trends[0].trendKg! : null);
</script>

<div class="spread head">
  <div>
    <h1>Calories & weight</h1>
    <p class="muted">What you ate against your target, and how your weight trend is moving.</p>
  </div>
  <div class="segmented" role="group" aria-label="Time range">
    {#each [30, 90, 180] as r}
      <button aria-pressed={range === r} onclick={() => (range = r)}>{r} days</button>
    {/each}
  </div>
</div>

{#if error}<p class="error" role="alert">{error}</p>{/if}

<div class="tiles">
  <StatTile label="Average eaten" value={avgIntake != null ? `${num(avgIntake)} kcal` : '—'} note={`${logged.length} logged days`} />
  <StatTile label="Estimated TDEE" value={latestTdee != null ? `${num(latestTdee)} kcal` : '—'} note="Latest estimate" />
  <StatTile label="Trend change" value={change != null ? `${change > 0 ? '+' : ''}${weight(change, units())}` : '—'} note={`over ${range} days`} />
</div>

<div class="card section">
  <h2>Calories</h2>
  <EnergyChart {days} />
</div>
<div class="card section">
  <h2>Nutrition, last 14 days</h2>
  <NutritionTrends tz={tz()} />
</div>
<div class="card section">
  <h2>Weight</h2>
  <WeightChart {days} units={units()} goalKg={session.settings?.goalWeightKg ?? null} />
</div>

<style>
  .head { margin-bottom: 16px; }
  .section { margin-top: 16px; }
</style>
