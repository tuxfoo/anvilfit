<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<script lang="ts">
  import { api } from '../lib/api';
  import { fromKg, toKg, weightUnit } from '../lib/format';
  import { session } from '../lib/session.svelte';
  import type { UserSettings } from '../lib/types';

  const current = session.settings!;
  let s = $state<UserSettings>(structuredClone($state.snapshot(current)));
  let hasProfile = $state(s.profile != null);
  let profile = $state(s.profile ?? { sex: 'MALE' as const, birthDate: '1985-01-01', heightCm: 175, measuredBmr: null });
  let mode = $state(s.goals.activityMode.type);
  let earnBack = $state(s.goals.activityMode.type === 'earn_back' ? s.goals.activityMode.percent : 50);
  let floorType = $state(s.goals.floor.type);
  let floorKcal = $state(s.goals.floor.type === 'custom' ? s.goals.floor.kcal : 1500);
  // Protein per body weight is stored as g/kg; imperial users enter g/lb.
  const LB_PER_KG = 2.20462;
  let proteinBasis = $state<'percent' | 'weight'>(s.macros.proteinGPerKg != null ? 'weight' : 'percent');
  let proteinPerWeight = $state(s.macros.proteinGPerKg != null
    ? Number((s.units === 'IMPERIAL' ? s.macros.proteinGPerKg / LB_PER_KG : s.macros.proteinGPerKg).toFixed(2))
    : s.units === 'IMPERIAL' ? 0.8 : 1.8);
  const pctSum = $derived((s.macros.proteinPct ?? 0) + (s.macros.carbsPct ?? 0) + (s.macros.fatPct ?? 0));
  let goalWeight = $state(s.goalWeightKg != null ? Number(fromKg(s.goalWeightKg, s.units).toFixed(1)) : null);
  let message = $state('');
  let error = $state('');

  // Chromium's list omits plain "UTC"; always offer it and whatever zone is saved.
  const zones = [...new Set(['UTC', s.timeZone, ...(Intl.supportedValuesOf?.('timeZone') ?? [])])].sort();
  const activity = [
    [1.2, 'Sedentary (little exercise)'], [1.375, 'Lightly active (1–3 workouts a week)'],
    [1.55, 'Moderately active (3–5 a week)'], [1.725, 'Very active (6–7 a week)'], [1.9, 'Extremely active'],
  ] as const;

  async function save(e: SubmitEvent) {
    e.preventDefault();
    message = error = '';
    const next: UserSettings = {
      ...$state.snapshot(s),
      profile: hasProfile ? { ...$state.snapshot(profile), measuredBmr: profile.measuredBmr || null } : null,
      goals: {
        ...s.goals,
        activityMode: mode === 'earn_back' ? { type: 'earn_back', percent: earnBack } : { type: mode } as UserSettings['goals']['activityMode'],
        floor: floorType === 'custom' ? { type: 'custom', kcal: floorKcal } : { type: floorType } as UserSettings['goals']['floor'],
      },
      goalWeightKg: goalWeight != null ? toKg(goalWeight, s.units) : null,
      macros: {
        ...$state.snapshot(s.macros),
        proteinGPerKg: proteinBasis === 'weight' ? Number((s.units === 'IMPERIAL' ? proteinPerWeight * LB_PER_KG : proteinPerWeight).toFixed(3)) : null,
        fiberG: s.macros.fiberG || null,
        sugarMaxG: s.macros.sugarMaxG || null,
        saturatedFatMaxG: s.macros.saturatedFatMaxG || null,
        sodiumMaxMg: s.macros.sodiumMaxMg || null,
        cholesterolMaxMg: s.macros.cholesterolMaxMg || null,
        caffeineMaxMg: s.macros.caffeineMaxMg || null,
        alcoholMaxG: s.macros.alcoholMaxG || null,
      },
      maxHrOverride: s.maxHrOverride || null,
    };
    try {
      session.settings = await api.put<UserSettings>('/settings', next);
      message = 'Settings saved.';
    } catch (err) { error = err instanceof Error ? err.message : 'Could not save'; }
  }
</script>

<h1>Settings</h1>
<form class="grid" onsubmit={save}>
  <fieldset class="card">
    <legend>Profile</legend>
    <label class="check"><input type="checkbox" bind:checked={hasProfile} /> Use my profile for calorie targets</label>
    {#if hasProfile}
      <div class="form-grid">
        <label>Sex (for BMR formulas)
          <select bind:value={profile.sex}><option value="MALE">Male</option><option value="FEMALE">Female</option></select>
        </label>
        <label>Birth date <input type="date" bind:value={profile.birthDate} required /></label>
        <label>Height (cm) <input type="number" min="50" max="260" step="0.5" bind:value={profile.heightCm} required /></label>
        <label>Measured BMR (optional) <input type="number" min="500" max="5000" bind:value={profile.measuredBmr} /></label>
      </div>
    {/if}
  </fieldset>

  <fieldset class="card">
    <legend>Goals</legend>
    <div class="form-grid">
      <label>Weekly weight change (kg)
        <input type="number" min="-1.5" max="1" step="0.05" bind:value={s.goals.weeklyChangeKg} />
      </label>
      <label>Goal weight ({weightUnit(s.units)}) <input type="number" step="0.1" bind:value={goalWeight} /></label>
      <label>Activity level (used until TDEE is learned)
        <select bind:value={s.activityFactor}>{#each activity as [v, l]}<option value={v}>{l}</option>{/each}</select>
      </label>
      <label>How workouts affect the target
        <select bind:value={mode}>
          <option value="adaptive">Adaptive: already included in TDEE</option>
          <option value="dynamic">Dynamic: add all active calories</option>
          <option value="earn_back">Earn back a percentage</option>
        </select>
      </label>
      {#if mode === 'earn_back'}
        <label>Earn back (%) <input type="number" min="0" max="100" bind:value={earnBack} /></label>
      {/if}
      <label>Safety floor
        <select bind:value={floorType}>
          <option value="standard">Standard (BMR or clinical minimum)</option>
          <option value="custom">Custom minimum</option>
          <option value="disabled">Off</option>
        </select>
      </label>
      {#if floorType === 'custom'}
        <label>Minimum (kcal) <input type="number" min="800" max="5000" bind:value={floorKcal} /></label>
      {/if}
    </div>
    <p class="small muted">Negative weekly change means losing weight. Very low targets can be unsafe without medical supervision.</p>
  </fieldset>

  <fieldset class="card">
    <legend>Nutrition targets</legend>
    <label class="check"><input type="checkbox" bind:checked={s.macros.enabled} /> Set macro targets and nutrient limits</label>
    {#if s.macros.enabled}
      <div class="form-grid">
        <label>Protein target
          <select bind:value={proteinBasis}>
            <option value="percent">% of calories</option>
            <option value="weight">By body weight</option>
          </select>
        </label>
        {#if proteinBasis === 'weight'}
          <label>Protein (g per {s.units === 'IMPERIAL' ? 'lb' : 'kg'} of trend weight)
            <input type="number" min={s.units === 'IMPERIAL' ? 0.23 : 0.5} max={s.units === 'IMPERIAL' ? 1.8 : 4} step="0.05" bind:value={proteinPerWeight} required />
          </label>
        {/if}
        <label>Protein (% of calories) <input type="number" min="0" max="100" bind:value={s.macros.proteinPct} required /></label>
        <label>Carbs (% of calories) <input type="number" min="0" max="100" bind:value={s.macros.carbsPct} required /></label>
        <label>Fat (% of calories) <input type="number" min="0" max="100" bind:value={s.macros.fatPct} required /></label>
        <label>Fibre goal (g, optional) <input type="number" min="0" max="150" bind:value={s.macros.fiberG} /></label>
      </div>
      <h3>Daily limits <span class="small muted">(optional, leave blank for none)</span></h3>
      <div class="form-grid">
        <label>Sugar (g) <input type="number" min="0" max="500" bind:value={s.macros.sugarMaxG} /></label>
        <label>Saturated fat (g) <input type="number" min="0" max="300" bind:value={s.macros.saturatedFatMaxG} /></label>
        <label>Sodium (mg) <input type="number" min="0" max="20000" bind:value={s.macros.sodiumMaxMg} /></label>
        <label>Cholesterol (mg) <input type="number" min="0" max="5000" bind:value={s.macros.cholesterolMaxMg} /></label>
        <label>Caffeine (mg) <input type="number" min="0" max="2000" bind:value={s.macros.caffeineMaxMg} /></label>
        <label>Alcohol (g) <input type="number" min="0" max="500" bind:value={s.macros.alcoholMaxG} /></label>
      </div>
      <p class="small" class:error={pctSum !== 100} class:muted={pctSum === 100}>
        Percentages add up to {pctSum}%{pctSum !== 100 ? ' (must be 100%)' : ''}.
        {#if proteinBasis === 'weight'}Protein uses your trend weight; the calories left over are split between carbs and fat in the ratio of their percentages (the protein % is used only until there's a weigh-in).{/if}
      </p>
    {/if}
  </fieldset>

  <fieldset class="card">
    <legend>Water</legend>
    <label class="check"><input type="checkbox" bind:checked={s.water.enabled} /> Daily water goal</label>
    {#if s.water.enabled}
      <div class="form-grid">
        <label>Goal
          <select bind:value={s.water.mode}>
            <option value="FIXED">A fixed amount</option>
            <option value="BY_WEIGHT">By body weight</option>
          </select>
        </label>
        <label>{s.water.mode === 'BY_WEIGHT' ? 'Amount until there is a weigh-in (ml)' : 'Amount (ml)'}
          <input type="number" min="250" max="10000" step="50" bind:value={s.water.fixedMl} required />
        </label>
        {#if s.water.mode === 'BY_WEIGHT'}
          <label>ml per kg of trend weight <input type="number" min="10" max="80" step="1" bind:value={s.water.mlPerKg} required /></label>
        {/if}
      </div>
      <p class="small muted">Counts drinks logged as water (from AnvilFit or other apps via Health Connect). Water inside food isn't counted.</p>
    {/if}
  </fieldset>

  <fieldset class="card">
    <legend>Heart-rate zones</legend>
    <div class="form-grid">
      <label>Max heart rate (blank = estimate from age)
        <input type="number" min="100" max="240" bind:value={s.maxHrOverride} />
      </label>
      <label>Zone method
        <select bind:value={s.zoneMethod}>
          <option value="PERCENT_MAX_HR">% of max heart rate</option>
          <option value="HEART_RATE_RESERVE">Heart-rate reserve (uses resting HR)</option>
        </select>
      </label>
    </div>
  </fieldset>

  <fieldset class="card">
    <legend>Display</legend>
    <div class="form-grid">
      <label>Time zone
        <select bind:value={s.timeZone}>{#each zones as z}<option value={z}>{z}</option>{/each}</select>
      </label>
      <label>Units
        <select bind:value={s.units}><option value="METRIC">Metric (kg, km)</option><option value="IMPERIAL">Imperial (lb, mi)</option></select>
      </label>
    </div>
    <button type="button" class="small-btn" onclick={() => (s.timeZone = Intl.DateTimeFormat().resolvedOptions().timeZone)}>Use this browser's time zone</button>
  </fieldset>

  {#if error}<p class="error" role="alert">{error}</p>{/if}
  {#if message}<p role="status">{message}</p>{/if}
  <div><button class="primary">Save settings</button></div>
</form>

<style>
  form { margin-top: 16px; }
  .check { display: flex; gap: 8px; align-items: center; color: var(--text-primary); margin-bottom: 10px; }
  h3 { font-size: 0.95rem; margin: 16px 0 8px; }
  .small-btn { margin-top: 10px; padding: 4px 10px; font-size: 0.85rem; }
</style>
