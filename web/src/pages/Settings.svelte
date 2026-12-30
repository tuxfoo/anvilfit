<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<script lang="ts">
  import { keepDraft } from '../lib/recovery.svelte';
  import { focusOverflow } from '../lib/focus';
  import { t } from '../lib/i18n.svelte';
  import { settingsDiff } from '../lib/settingsDiff';
  import { fromKg, toKg, weightUnit } from '../lib/format';
  import { saveSettings, session } from '../lib/session.svelte';
  import { nutrientUnit, groupLabel, nutrientName } from '../lib/nutrition';
  import type { UserSettings } from '../lib/types';
  import LanguagePicker from '../components/LanguagePicker.svelte';
  import { api } from '../lib/api';

  const current = session.settings!;
  let s = $state<UserSettings>({ fasting: { enabled: false, goalHours: 16 }, ...structuredClone($state.snapshot(current)) });
  const fasting = $derived(s.fasting!);
  let hasProfile = $state(current.profile != null);
  let profile = $state(current.profile ? { ...current.profile } : { sex: 'MALE' as const, birthDate: '1985-01-01', heightCm: 175, measuredBmr: null });
  let mode = $state(current.goals.activityMode.type);
  let earnBack = $state(current.goals.activityMode.type === 'earn_back' ? current.goals.activityMode.percent : 50);
  let floorType = $state(current.goals.floor.type);
  let floorKcal = $state(current.goals.floor.type === 'custom' ? current.goals.floor.kcal : 1500);
  // Protein per body weight is stored as g/kg; imperial users enter g/lb.
  const LB_PER_KG = 2.20462;
  let proteinBasis = $state<'percent' | 'weight'>(current.macros.proteinGPerKg != null ? 'weight' : 'percent');
  let proteinPerWeight = $state(current.macros.proteinGPerKg != null
    ? Number((current.units === 'IMPERIAL' ? current.macros.proteinGPerKg / LB_PER_KG : current.macros.proteinGPerKg).toFixed(2))
    : current.units === 'IMPERIAL' ? 0.8 : 1.8);
  // Goals (reach at least) and limits (stay under) for any nutrient except the calorie-split macros.
  let nutrientGoals = $state<Record<string, number | null>>({ ...(current.macros.goals ?? {}) });
  let nutrientLimits = $state<Record<string, number | null>>({ ...(current.macros.limits ?? {}) });
  const cleanMap = (m: Record<string, number | null>) =>
    Object.fromEntries(Object.entries(m).filter(([, v]) => v != null && !Number.isNaN(v) && v > 0)) as Record<string, number>;
  const goalGroups = $derived((['MACROS', 'FATS', 'MINERALS', 'VITAMINS', 'OTHER'] as const).map((g) => ({
    group: g, label: groupLabel(g),
    items: session.nutrients.filter((n) => n.group === g && !['proteinG', 'carbsG', 'fatG'].includes(n.key)),
  })).filter((g) => g.items.length));
  const setCount = (keys: string[]) => keys.filter((k) => nutrientGoals[k] || nutrientLimits[k]).length;
  const pctSum = $derived((s.macros.proteinPct ?? 0) + (s.macros.carbsPct ?? 0) + (s.macros.fatPct ?? 0));
  let goalWeight = $state(current.goalWeightKg != null ? Number(fromKg(current.goalWeightKg, current.units).toFixed(1)) : null);
  let message = $state('');
  // About: this website's build and the server's (a stale website, kept by the browser, shows a different commit).
  const site = { version: __ANVILFIT_VERSION__, commit: __ANVILFIT_COMMIT__ };
  let server = $state<{ version: string; commit?: string | null } | null>(null);
  let serverFailed = $state(false);
  api.get<{ version: string; commit?: string | null }>('/version').then((v) => (server = v), () => (serverFailed = true));
  const versionText = (v: { version: string; commit?: string | null }) => v.commit ? `${v.version} (${v.commit.slice(0, 7)})` : v.version;
  let error = $state('');
  // Any edit since the last save: the Save button then stays in view at the bottom of the window.
  let dirty = $state(false);

  // Chromium's list omits plain "UTC"; always offer it and whatever zone is saved.
  const zones = [...new Set(['UTC', current.timeZone, ...(Intl.supportedValuesOf?.('timeZone') ?? [])])].sort();
  const activity = [
    [1.2, 'settings.activity.sedentary'], [1.375, 'settings.activity.light'],
    [1.55, 'settings.activity.moderate'], [1.725, 'settings.activity.very'], [1.9, 'settings.activity.extreme'],
  ] as const;

  function draft(): UserSettings {
    return {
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
    };
  }

  // Compare the form's own values so display rounding and defaults don't count as edits.
  let loaded = draft();
  let saving = $state(false);
  async function save(e: SubmitEvent) {
    e.preventDefault();
    if (saving) return;
    message = error = '';
    const next = draft();
    saving = true;
    try {
      await saveSettings(settingsDiff(loaded, next));
      loaded = next;
      message = t('settings.saved');
      dirty = false;
    } catch (err) { error = err instanceof Error ? err.message : t('settings.couldNotSave'); }
    finally { saving = false; }
  }

  keepDraft('Settings', () => dirty ? { s, hasProfile, profile, mode, earnBack, floorType, floorKcal, proteinBasis, proteinPerWeight, nutrientGoals, nutrientLimits, goalWeight, loaded, dirty } : undefined, (draft) => {
    ({ s, hasProfile, profile, mode, earnBack, floorType, floorKcal, proteinBasis, proteinPerWeight, nutrientGoals, nutrientLimits, goalWeight, loaded, dirty } = draft);
  });
</script>

<h1>{t('settings.title')}</h1>
{#if !session.viewing}<LanguagePicker />{/if}
<form class="grid" aria-describedby={error ? 'settings-error' : undefined} onsubmit={save} oninput={() => { dirty = true; message = ''; }} onchange={() => { dirty = true; message = ''; }}>
  <fieldset class="card">
    <legend>{t('settings.profile.title')}</legend>
    <label class="check"><input type="checkbox" bind:checked={hasProfile} /> {t('settings.profile.use')}</label>
    {#if hasProfile}
      <div class="form-grid">
        <label>{t('settings.profile.sex')}
          <select bind:value={profile.sex}><option value="MALE">{t('settings.profile.male')}</option><option value="FEMALE">{t('settings.profile.female')}</option></select>
        </label>
        <label>{t('settings.profile.birthDate')} <input type="date" autocomplete="bday" bind:value={profile.birthDate} required /></label>
        <label>{t('settings.profile.height')} <input type="number" min="50" max="260" step="0.5" bind:value={profile.heightCm} required /></label>
        <label>{t('settings.profile.bmr')} <input type="number" min="500" max="5000" bind:value={profile.measuredBmr} /></label>
      </div>
    {/if}
  </fieldset>

  <fieldset class="card">
    <legend>{t('settings.goals.title')}</legend>
    {#if !session.viewing}<p><a class="button" href="#/goals">{t('settings.goals.wizard')}</a></p>{/if}
    <div class="form-grid">
      <label>{t('settings.goals.weeklyChange')}
        <input type="number" min="-1.5" max="1" step="0.05" bind:value={s.goals.weeklyChangeKg} />
      </label>
      <label>{t('settings.goals.goalWeight', { unit: weightUnit(s.units) })} <input type="number" step="0.1" bind:value={goalWeight} /></label>
      <label>{t('settings.goals.activity')}
        <select bind:value={s.activityFactor}>{#each activity as [v, l]}<option value={v}>{t(l)}</option>{/each}</select>
      </label>
      <label>{t('settings.goals.workouts')}
        <select bind:value={mode}>
          <option value="adaptive">{t('settings.goals.adaptive')}</option>
          <option value="dynamic">{t('settings.goals.dynamic')}</option>
          <option value="earn_back">{t('settings.goals.earnBack')}</option>
        </select>
      </label>
      {#if mode === 'earn_back'}
        <label>{t('settings.goals.earnBackPct')} <input type="number" min="0" max="100" bind:value={earnBack} /></label>
      {/if}
      <label>{t('settings.goals.floor')}
        <select bind:value={floorType}>
          <option value="standard">{t('settings.goals.floorStandard')}</option>
          <option value="custom">{t('settings.goals.floorCustom')}</option>
          <option value="disabled">{t('settings.goals.floorOff')}</option>
        </select>
      </label>
      {#if floorType === 'custom'}
        <label>{t('settings.goals.minimum')} <input type="number" min="800" max="5000" bind:value={floorKcal} /></label>
      {/if}
    </div>
    <p class="small muted">{t('settings.goals.help')}</p>
  </fieldset>

  <fieldset class="card">
    <legend>{t('settings.nutrition.title')}</legend>
    <label class="check"><input type="checkbox" bind:checked={s.macros.enabled} /> {t('settings.nutrition.enable')}</label>
    {#if s.macros.enabled}
      <div class="form-grid">
        <label>{t('settings.nutrition.proteinTarget')}
          <select bind:value={proteinBasis}>
            <option value="percent">{t('settings.nutrition.pctCalories')}</option>
            <option value="weight">{t('settings.nutrition.byWeight')}</option>
          </select>
        </label>
        {#if proteinBasis === 'weight'}
          <label>{t('settings.nutrition.proteinPerWeight', { unit: weightUnit(s.units) })}
            <input type="number" min={s.units === 'IMPERIAL' ? 0.23 : 0.5} max={s.units === 'IMPERIAL' ? 1.8 : 4} step="0.05" bind:value={proteinPerWeight} required />
          </label>
        {/if}
        <label>{t('settings.nutrition.proteinPct')} <input type="number" min="0" max="100" bind:value={s.macros.proteinPct} aria-invalid={pctSum !== 100} aria-describedby="macro-total" required /></label>
        <label>{t('settings.nutrition.carbsPct')} <input type="number" min="0" max="100" bind:value={s.macros.carbsPct} aria-invalid={pctSum !== 100} aria-describedby="macro-total" required /></label>
        <label>{t('settings.nutrition.fatPct')} <input type="number" min="0" max="100" bind:value={s.macros.fatPct} aria-invalid={pctSum !== 100} aria-describedby="macro-total" required /></label>
      </div>
      <h2>{t('settings.nutrition.other')} <span class="small muted">{t('settings.nutrition.otherHelp')}</span></h2>
      {#each goalGroups as g}
        {@const n = setCount(g.items.map((i) => i.key))}
        <details open={g.group === 'MACROS' || n > 0}>
          <summary>{g.label}{n ? t('settings.nutrition.setCount', { n }) : ''}</summary>
          <div use:focusOverflow class="table-scroll"><table class="goals">
            <thead><tr><th>{t('settings.nutrition.nutrient')}</th><th>{t('settings.nutrition.dailyGoal')}</th><th>{t('settings.nutrition.dailyLimit')}</th></tr></thead>
            <tbody>
              {#each g.items as item}
                <tr>
                  <td>{nutrientName(item)} <span class="muted small">({nutrientUnit(item.unit)})</span></td>
                  <td><input type="number" min="0" step="any" bind:value={nutrientGoals[item.key]} aria-label={t('settings.nutrition.goalLabel', { name: nutrientName(item), unit: nutrientUnit(item.unit) })} /></td>
                  <td><input type="number" min="0" step="any" bind:value={nutrientLimits[item.key]} aria-label={t('settings.nutrition.limitLabel', { name: nutrientName(item), unit: nutrientUnit(item.unit) })} /></td>
                </tr>
              {/each}
            </tbody>
          </table></div>
        </details>
      {/each}
      <p id="macro-total" aria-live="polite" class="small" class:error={pctSum !== 100} class:muted={pctSum === 100}>
        {pctSum !== 100 ? t('settings.nutrition.sumBad', { pct: pctSum }) : t('settings.nutrition.sum', { pct: pctSum })}
        {#if proteinBasis === 'weight'}{t('settings.nutrition.byWeightHelp')}{/if}
      </p>
    {/if}
  </fieldset>

  <fieldset class="card">
    <legend>{t('settings.water.title')}</legend>
    <label class="check"><input type="checkbox" bind:checked={s.water.enabled} /> {t('settings.water.enable')}</label>
    {#if s.water.enabled}
      <div class="form-grid">
        <label>{t('settings.water.goal')}
          <select bind:value={s.water.mode}>
            <option value="FIXED">{t('settings.water.fixed')}</option>
            <option value="BY_WEIGHT">{t('settings.water.byWeight')}</option>
          </select>
        </label>
        <label>{s.water.mode === 'BY_WEIGHT' ? t('settings.water.untilWeighIn') : t('settings.water.amount')}
          <input type="number" min="250" max="10000" step="50" bind:value={s.water.fixedMl} required />
        </label>
        {#if s.water.mode === 'BY_WEIGHT'}
          <label>{t('settings.water.perKg')} <input type="number" min="10" max="80" step="1" bind:value={s.water.mlPerKg} required /></label>
        {/if}
      </div>
      <p class="small muted">{t('settings.water.help')}</p>
    {/if}
  </fieldset>

  <fieldset class="card">
    <legend>{t('settings.fasting.title')}</legend>
    <label class="check"><input type="checkbox" bind:checked={fasting.enabled} /> {t('settings.fasting.enable')}</label>
    {#if fasting.enabled}
      <div class="form-grid">
        <label>{t('settings.fasting.goal')}
          <select bind:value={fasting.goalHours}>{#each [12, 13, 14, 15, 16, 18, 20, 24, 36, 48] as h (h)}<option value={h}>{t('settings.fasting.hours', { count: h })}</option>{/each}</select>
        </label>
      </div>
      <p class="small muted">{t('settings.fasting.help')}</p>
    {/if}
  </fieldset>

  <fieldset class="card">
    <legend>{t('settings.zones.title')}</legend>
    <div class="form-grid">
      <label>{t('settings.zones.max')}
        <input type="number" min="100" max="240" bind:value={s.maxHrOverride} />
      </label>
      <label>{t('settings.zones.method')}
        <select bind:value={s.zoneMethod}>
          <option value="PERCENT_MAX_HR">{t('settings.zones.pctMax')}</option>
          <option value="HEART_RATE_RESERVE">{t('settings.zones.reserve')}</option>
        </select>
      </label>
    </div>
  </fieldset>

  <fieldset class="card">
    <legend>{t('settings.display.title')}</legend>
    <div class="form-grid">
      <label>{t('settings.display.timeZone')}
        <select bind:value={s.timeZone}>{#each zones as z}<option value={z}>{z}</option>{/each}</select>
      </label>
      <label>{t('settings.display.units')}
        <select bind:value={s.units}><option value="METRIC">{t('settings.display.metric')}</option><option value="IMPERIAL">{t('settings.display.imperial')}</option></select>
      </label>
    </div>
    <button type="button" class="small-btn" onclick={() => { s.timeZone = Intl.DateTimeFormat().resolvedOptions().timeZone; dirty = true; }}>{t('settings.display.browserZone')}</button>
  </fieldset>

  {#if error}<p class="error" id="settings-error" role="alert">{error}</p>{/if}
  <p role="status" class:sr-only={!message}>{message}</p>
  <div class="writes" class:dirty>
    <button class="primary">{t('settings.save')}</button>
    {#if dirty}<span class="small">{t('settings.unsaved')}</span>{/if}
  </div>
</form>

<section class="card about" aria-labelledby="about-title">
  <h2 id="about-title">{t('settings.about.title')}</h2>
  <dl>
    <dt>{t('settings.about.website')}</dt><dd>{versionText(site)}</dd>
    <dt>{t('settings.about.server')}</dt>
    <dd>{#if server}{versionText(server)}{:else if serverFailed}{t('settings.about.unknown')}{:else}…{/if}</dd>
  </dl>
  {#if server?.commit && site.commit && server.commit !== site.commit}
    <p class="small">{t('settings.about.stale')} <button type="button" class="small-btn" onclick={() => location.reload()}>{t('settings.about.reload')}</button></p>
  {/if}
</section>

<style>
  .about { margin-top: 16px; }
  .about dl { display: grid; grid-template-columns: max-content 1fr; gap: 4px 16px; margin: 0; font-size: 0.9rem; }
  .about dt { color: var(--text-secondary); }
  .about dd { margin: 0; font-variant-numeric: tabular-nums; }
  form { margin-top: 16px; }
  .check { display: flex; gap: 8px; align-items: center; color: var(--text-primary); margin-bottom: 10px; }
  h2 { font-size: 0.95rem; margin: 16px 0 8px; }
  details { border-top: 1px solid var(--border); padding: 8px 0; }
  summary { cursor: pointer; font-weight: 600; font-size: 0.9rem; }
  table.goals { width: 100%; max-width: 560px; border-collapse: collapse; margin-top: 8px; font-size: 0.9rem; }
  table.goals th { text-align: left; font-size: 0.75rem; font-weight: 500; color: var(--text-secondary); padding: 4px; }
  table.goals td { padding: 3px 4px; }
  table.goals input { width: 100%; max-width: 140px; }
  .writes { display: flex; flex-wrap: wrap; gap: 12px; align-items: center; }
  .writes.dirty {
    position: sticky; bottom: 0; z-index: 5; background: var(--surface-1); border: 1px solid var(--accent);
    border-radius: var(--radius); padding: 10px 14px; box-shadow: 0 -2px 10px rgb(0 0 0 / 0.08);
  }
  @media (max-height: 30rem) { .writes.dirty { position: static; } }
  .small-btn { margin-top: 10px; padding: 4px 10px; font-size: 0.85rem; }
</style>
