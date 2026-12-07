<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<script lang="ts">
  import { api } from '../lib/api';
  import { fromKg, toKg, weightUnit } from '../lib/format';
  import { session } from '../lib/session.svelte';
  import { GROUP_LABELS } from '../lib/nutrition';
  import type { UserSettings } from '../lib/types';
  import LanguagePicker from '../components/LanguagePicker.svelte';

  const current = session.settings!;
  let s = $state<UserSettings>({ fasting: { enabled: false, goalHours: 16 }, ...structuredClone($state.snapshot(current)) });
  const fasting = $derived(s.fasting!);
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
  // Goals (reach at least) and limits (stay under) for any nutrient except the calorie-split macros.
  let nutrientGoals = $state<Record<string, number | null>>({ ...(s.macros.goals ?? {}) });
  let nutrientLimits = $state<Record<string, number | null>>({ ...(s.macros.limits ?? {}) });
  const cleanMap = (m: Record<string, number | null>) =>
    Object.fromEntries(Object.entries(m).filter(([, v]) => v != null && !Number.isNaN(v) && v > 0)) as Record<string, number>;
  const goalGroups = $derived((['MACROS', 'FATS', 'MINERALS', 'VITAMINS', 'OTHER'] as const).map((g) => ({
    group: g, label: GROUP_LABELS[g],
    items: session.nutrients.filter((n) => n.group === g && !['proteinG', 'carbsG', 'fatG'].includes(n.key)),
  })).filter((g) => g.items.length));
  const setCount = (keys: string[]) => keys.filter((k) => nutrientGoals[k] || nutrientLimits[k]).length;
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
        goals: cleanMap(nutrientGoals),
        limits: cleanMap(nutrientLimits),
      },
      maxHrOverride: s.maxHrOverride || null,
      // Chosen separately (and saved at once) above the form: keep the current choice.
      language: session.settings?.language ?? null,
    };
    try {
      session.settings = await api.put<UserSettings>('/settings', next);
      message = 'Settings saved.';
    } catch (err) { error = err instanceof Error ? err.message : 'Could not save'; }
  }
</script>

<h1>Settings</h1>
{#if !session.viewing}<LanguagePicker />{/if}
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
      </div>
      <h3>Other nutrients <span class="small muted">(optional: a daily goal to reach, a limit to stay under, or neither)</span></h3>
      {#each goalGroups as g}
        {@const n = setCount(g.items.map((i) => i.key))}
        <details open={g.group === 'MACROS' || n > 0}>
          <summary>{g.label}{n ? ` · ${n} set` : ''}</summary>
          <table class="goals">
            <thead><tr><th>Nutrient</th><th>Daily goal</th><th>Daily limit</th></tr></thead>
            <tbody>
              {#each g.items as item}
                <tr>
                  <td>{item.label} <span class="muted small">({item.unit})</span></td>
                  <td><input type="number" min="0" step="any" bind:value={nutrientGoals[item.key]} aria-label={`${item.label} daily goal in ${item.unit}`} /></td>
                  <td><input type="number" min="0" step="any" bind:value={nutrientLimits[item.key]} aria-label={`${item.label} daily limit in ${item.unit}`} /></td>
                </tr>
              {/each}
            </tbody>
          </table>
        </details>
      {/each}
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
    <legend>Fasting</legend>
    <label class="check"><input type="checkbox" bind:checked={fasting.enabled} /> Fasting tracker on the Today page</label>
    {#if fasting.enabled}
      <div class="form-grid">
        <label>Usual goal
          <select bind:value={fasting.goalHours}>{#each [12, 13, 14, 15, 16, 18, 20, 24, 36, 48] as h (h)}<option value={h}>{h} hours</option>{/each}</select>
        </label>
      </div>
      <p class="small muted">Start a fast when you finish eating and end it with your next meal. Talk to a doctor first if you have diabetes, are pregnant, or have had an eating disorder.</p>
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
  <div class="writes"><button class="primary">Save settings</button></div>
</form>

<style>
  form { margin-top: 16px; }
  .check { display: flex; gap: 8px; align-items: center; color: var(--text-primary); margin-bottom: 10px; }
  h3 { font-size: 0.95rem; margin: 16px 0 8px; }
  details { border-top: 1px solid var(--border); padding: 8px 0; }
  summary { cursor: pointer; font-weight: 600; font-size: 0.9rem; }
  table.goals { width: 100%; max-width: 560px; border-collapse: collapse; margin-top: 8px; font-size: 0.9rem; }
  table.goals th { text-align: left; font-size: 0.75rem; font-weight: 500; color: var(--text-secondary); padding: 4px; }
  table.goals td { padding: 3px 4px; }
  table.goals input { width: 100%; max-width: 140px; }
  .small-btn { margin-top: 10px; padding: 4px 10px; font-size: 0.85rem; }
</style>
