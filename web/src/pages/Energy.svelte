<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<script lang="ts">
  import { latestOnly } from '../lib/latest';
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { addDays, num, todayIn, toKg, weight, weightChange } from '../lib/format';
  import { notSharedWithMe, session, tz, units } from '../lib/session.svelte';
  import EnergyChart from '../components/EnergyChart.svelte';
  import WeightChart from '../components/WeightChart.svelte';
  import StatTile from '../components/StatTile.svelte';
  import NutritionTrends from '../components/NutritionTrends.svelte';
  import type { EnergyDay } from '../lib/types';

  let range = $state(30);
  let days = $state.raw<EnergyDay[]>([]);
  let error = $state('');

  const gate = latestOnly();
  async function load() {
    const run = gate.start();
    error = '';
    const to = todayIn(tz());
    try {
      const got = await api.get<EnergyDay[]>(`/energy/days?from=${addDays(to, -(range - 1))}&to=${to}`);
      if (!gate.stale(run)) days = got;
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : t('energy.page.couldNotLoad'); }
  }
  $effect(() => { void range; load(); });

  const logged = $derived(days.filter((d) => d.intakeKcal != null));
  const avgIntake = $derived(logged.length ? logged.reduce((a, d) => a + d.intakeKcal!, 0) / logged.length : null);
  const latestTdee = $derived([...days].reverse().find((d) => d.tdeeKcal != null)?.tdeeKcal ?? null);
  const trends = $derived(days.filter((d) => d.trendKg != null));
  const change = $derived(trends.length > 1 ? weightChange(trends[0].trendKg!, trends.at(-1)!.trendKg!, units()) : null);
</script>

<div class="spread head">
  <div>
    <h1>{t('energy.caloriesWeight')}</h1>
    <p class="muted">{t('energy.whatAteAgainstTarget')}</p>
  </div>
  <div class="segmented" role="group" aria-label={t('energy.timeRange')}>
    {#each [30, 90, 180] as r}
      <button aria-pressed={range === r} onclick={() => (range = r)}>{t('common.days', { count: r })}</button>
    {/each}
  </div>
</div>

{#if error}<p class="error" role="alert">{error} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.retry')}</button></p>{/if}
{#if notSharedWithMe('food')}<p class="banner">{t('viewing.foodNotShared')}</p>{/if}

<div class="tiles">
  <StatTile label={t('energy.page.avgEaten')} value={avgIntake != null ? t('energy.page.kcal', { value: num(avgIntake) }) : '—'} note={t('energy.page.loggedDays', { count: logged.length })} />
  <StatTile label={t('energy.page.tdee')} value={latestTdee != null ? t('energy.page.kcal', { value: num(latestTdee) }) : '—'} note={t('energy.page.latest')} />
  <StatTile label={t('energy.page.trend')} value={change != null ? `${change > 0 ? '+' : ''}${weight(toKg(change, units()), units())}` : '—'} note={t('energy.page.overDays', { count: range })} />
</div>

<div class="card section">
  <h2>{t('energy.calories')}</h2>
  <EnergyChart {days} />
</div>
<div class="card section">
  <h2>{t('energy.nutritionLast14Days')}</h2>
  <NutritionTrends tz={tz()} />
</div>
<div class="card section">
  <h2>{t('energy.weight')}</h2>
  <WeightChart {days} units={units()} goalKg={session.viewing ? null : session.settings?.goalWeightKg ?? null} />
</div>

<style>
  .head { margin-bottom: 16px; }
  .section { margin-top: 16px; }
</style>
