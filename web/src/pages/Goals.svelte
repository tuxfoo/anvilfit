<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- The goal wizard: a few questions (lose, keep or gain; about you; how fast; activity; the safety
     floor; macros) that end with the calorie and macro targets they give, worked out on the server
     like Today's. It only fills in the ordinary settings, which stay editable by hand afterwards. -->
<script lang="ts">
  import { keepDraft } from '../lib/recovery.svelte';
  import { tick } from 'svelte';
  import { latestOnly } from '../lib/latest';
  import { intlLocale, t, type MessageKey } from '../lib/i18n.svelte';
  import { api, newId } from '../lib/api';
  import { fromKg, num, stepLabel, toKg, todayIn, weightUnit, addDays, zonedToIso } from '../lib/format';
  import { go } from '../lib/router.svelte';
  import { settingsDiff } from '../lib/settingsDiff';
  import { saveSettings, session, tz } from '../lib/session.svelte';
  import { KINDS, ORIGIN_ANVILFIT, type CalorieTarget, type MacroTargets, type TdeeEstimate, type UserSettings } from '../lib/types';

  interface GoalPreview { weightKg: number | null; bmr: number | null; tdee: TdeeEstimate | null; target: CalorieTarget | null; macroTargets: MacroTargets | null; missing: string | null }

  type Aim = 'lose' | 'keep' | 'gain';
  const STEPS = ['aim', 'about', 'pace', 'activity', 'floor', 'macros', 'review'] as const;
  type Step = (typeof STEPS)[number];

  const saved = session.settings!;
  const units = saved.units;
  const unit = weightUnit(units);
  let step = $state<Step>('aim');
  let aim = $state<Aim>(saved.goals.weeklyChangeKg < 0 ? 'lose' : saved.goals.weeklyChangeKg > 0 ? 'gain' : 'keep');
  let profile = $state(saved.profile ? { ...saved.profile } : { sex: 'FEMALE' as const, birthDate: '', heightCm: 170, measuredBmr: null });
  // The latest weight comes from the first preview; what's typed here is saved as today's weigh-in.
  let knownKg = $state<number | null>(null);
  let weightNow = $state<number | null>(null);
  const initialGoalWeight = saved.goalWeightKg != null ? round1(fromKg(saved.goalWeightKg, units)) : null;
  let goalWeight = $state<number | null>(initialGoalWeight);
  let pace = $state(Math.abs(saved.goals.weeklyChangeKg) || 0.5);
  let activityFactor = $state(saved.activityFactor);
  let mode = $state(saved.goals.activityMode.type);
  let earnBack = $state(saved.goals.activityMode.type === 'earn_back' ? saved.goals.activityMode.percent : 50);
  let floorType = $state(saved.goals.floor.type);
  let floorKcal = $state(saved.goals.floor.type === 'custom' ? saved.goals.floor.kcal : 1500);
  let macrosOn = $state(saved.macros.enabled);
  const LB_PER_KG = 2.20462;
  let proteinPerWeight = $state(saved.macros.proteinGPerKg != null
    ? round1(units === 'IMPERIAL' ? saved.macros.proteinGPerKg / LB_PER_KG : saved.macros.proteinGPerKg)
    : units === 'IMPERIAL' ? 0.7 : 1.6);
  let preview = $state<GoalPreview | null>(null);
  let busy = $state(false);
  let error = $state('');

  function round1(x: number) { return Math.round(x * 10) / 10; }

  /** Weekly paces offered, in kg (in round pounds for imperial). */
  const paces = $derived(aim === 'lose'
    ? (units === 'IMPERIAL' ? [0.5, 1, 1.5, 2].map((lb) => lb * 0.45359237) : [0.25, 0.5, 0.75, 1])
    : (units === 'IMPERIAL' ? [0.25, 0.5, 1].map((lb) => lb * 0.45359237) : [0.1, 0.25, 0.5]));
  const paceLabel = (kg: number) => `${fromKg(kg, units).toLocaleString(intlLocale(), { maximumFractionDigits: 2 })} ${unit}`;
  const currentKg = $derived(weightNow != null ? toKg(weightNow, units) : knownKg);

  const activity = [
    [1.2, 'settings.activity.sedentary'], [1.375, 'settings.activity.light'],
    [1.55, 'settings.activity.moderate'], [1.725, 'settings.activity.very'], [1.9, 'settings.activity.extreme'],
  ] as const;

  function draft(): UserSettings {
    const change = aim === 'keep' ? 0 : aim === 'lose' ? -pace : pace;
    return {
      ...$state.snapshot(saved),
      profile: { ...$state.snapshot(profile), measuredBmr: profile.measuredBmr || null },
      activityFactor,
      goals: {
        ...saved.goals,
        weeklyChangeKg: Math.round(change * 1000) / 1000,
        activityMode: mode === 'earn_back' ? { type: 'earn_back', percent: earnBack } : { type: mode } as UserSettings['goals']['activityMode'],
        floor: floorType === 'custom' ? { type: 'custom', kcal: floorKcal } : { type: floorType } as UserSettings['goals']['floor'],
      },
      goalWeightKg: aim === 'keep' ? null
        : goalWeight == null ? null : goalWeight === initialGoalWeight ? saved.goalWeightKg ?? null : toKg(goalWeight, units),
      macros: {
        ...saved.macros,
        enabled: macrosOn,
        proteinGPerKg: macrosOn && proteinPerWeight != null ? Number((units === 'IMPERIAL' ? proteinPerWeight * LB_PER_KG : proteinPerWeight).toFixed(3)) : saved.macros.proteinGPerKg,
      },
    };
  }

  // Use the same conversions on load and save so rounded display values aren't edits.
  // "Keep" clears an existing target even if the saved weekly change was already zero.
  let savedGoal = false;
  const initialAim = saved.goals.weeklyChangeKg < 0 ? 'lose' : saved.goals.weeklyChangeKg > 0 ? 'gain' : 'keep';
  let loaded = { ...draft(), goalWeightKg: saved.goalWeightKg };
  const gate = latestOnly();
  async function refresh() {
    const run = gate.start();
    error = '';
    try {
      const data = await api.post<GoalPreview>('/goals/preview', { settings: draft(), weightKg: weightNow != null ? toKg(weightNow, units) : null });
      if (!gate.stale(run)) preview = data;
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : String(e); }
  }

  // The latest weight, to fill in "about you".
  api.post<GoalPreview>('/goals/preview', { settings: $state.snapshot(saved) })
    .then((p) => { knownKg = p.weightKg; if (weightNow == null && p.weightKg != null) weightNow = round1(fromKg(p.weightKg, units)); })
    .catch((e) => (error = e.message));

  /** Why the current step can't go on yet ('' when it can). */
  const blocker = $derived.by(() => {
    if (step === 'about') {
      if (!profile.birthDate) return 'goals.needBirthDate';
      if (!(profile.heightCm >= 50 && profile.heightCm <= 260)) return 'goals.needHeight';
      if (weightNow == null || toKg(weightNow, units) < 20 || toKg(weightNow, units) > 400) return 'goals.needWeight';
      if (aim !== 'keep' && goalWeight != null) {
        const g = toKg(goalWeight, units), w = toKg(weightNow, units);
        if (aim === 'lose' && g >= w) return 'goals.goalBelow';
        if (aim === 'gain' && g <= w) return 'goals.goalAbove';
      }
    }
    if (step === 'floor' && floorType === 'custom' && !(floorKcal >= 800 && floorKcal <= 5000)) return 'goals.needFloor';
    return '';
  });

  const visible = $derived(STEPS.filter((s) => s !== 'pace' || aim !== 'keep'));
  const index = $derived(visible.indexOf(step));
  let stepHeading = $state<HTMLHeadingElement>();
  async function changeStep(target: Step) {
    step = target;
    await tick();
    stepHeading?.focus();
  }
  async function next() {
    if (blocker) return;
    if (step === 'aim' && !paces.some((p) => Math.abs(p - pace) < 0.01)) pace = paces[1];
    await changeStep(visible[index + 1]);
    if (step === 'review') await refresh();
  }
  const back = () => changeStep(visible[Math.max(0, index - 1)]);

  /** When the goal weight would be reached at this pace. */
  const reachBy = $derived.by(() => {
    if (aim === 'keep' || goalWeight == null || currentKg == null) return null;
    const weeks = Math.abs(currentKg - toKg(goalWeight, units)) / pace;
    if (!Number.isFinite(weeks) || weeks <= 0) return null;
    return { weeks: Math.ceil(weeks), date: addDays(todayIn(tz()), Math.ceil(weeks * 7)) };
  });
  /** The pace as a share of body weight: about 0.5–1 % a week is the usual advice for losing. */
  const pctOfBody = (kg: number) => (currentKg ? (kg / currentKg) * 100 : null);

  async function save() {
    if (busy) return;
    busy = true; error = '';
    try {
      if (weightNow != null && (knownKg == null || Math.abs(toKg(weightNow, units) - knownKg) > 0.05)) {
        await api.push([{ id: newId(), kind: KINDS.body, provenance: { origin: ORIGIN_ANVILFIT }, startTime: zonedToIso(`${todayIn(tz())}T${new Date().toTimeString().slice(0, 5)}`, tz()), payload: { type: 'WEIGHT', value: toKg(weightNow, units) } }]);
        knownKg = toKg(weightNow, units);
      }
      await saveSettings(settingsDiff(loaded, draft()));
      savedGoal = true;
      go('today');
    } catch (e) { error = e instanceof Error ? e.message : t('common.couldNotSave'); }
    finally { busy = false; }
  }
  const fullDate = (d: string) => new Date(`${d}T12:00:00Z`).toLocaleDateString(intlLocale(), { day: 'numeric', month: 'long', year: 'numeric', timeZone: 'UTC' });
  const stepTitle = (s: Step) => t(`goals.step.${s}` as MessageKey);

  keepDraft('Goals', () => !savedGoal && (step !== 'aim' || aim !== initialAim) ? { step, aim, profile, weightNow, goalWeight, pace, activityFactor, mode, earnBack, floorType, floorKcal, macrosOn, proteinPerWeight, loaded } : undefined, (draft) => {
    ({ step, aim, profile, weightNow, goalWeight, pace, activityFactor, mode, earnBack, floorType, floorKcal, macrosOn, proteinPerWeight, loaded } = draft);
    if (step === 'review') refresh();
  });
</script>

<h1>{t('goals.title')}</h1>
<p class="muted">{t('goals.intro')}</p>

{#if session.viewing}
  <p class="card">{t('goals.ownOnly')}</p>
{:else}
<ol class="progress" aria-label={t('goals.progress')}>
  {#each visible as s, i (s)}
    <li class:done={i < index} class:current={s === step} aria-current={s === step ? 'step' : undefined}>{stepTitle(s)}</li>
  {/each}
</ol>

<section class="card wizard">
  <h2 bind:this={stepHeading} tabindex="-1">{stepTitle(step)}</h2>

  {#if step === 'aim'}
    <div class="choices" role="radiogroup" aria-label={t('goals.step.aim')}>
      {#each ['lose', 'keep', 'gain'] as const as a (a)}
        <label class="choice" class:on={aim === a}>
          <input type="radio" name="aim" value={a} bind:group={aim} />
          <strong>{t(`goals.aim.${a}` as MessageKey)}</strong>
          <span class="small muted">{t(`goals.aim.${a}Note` as MessageKey)}</span>
        </label>
      {/each}
    </div>

  {:else if step === 'about'}
    <p class="small muted">{t('goals.aboutWhy')}</p>
    <div class="form-grid">
      <label>{t('settings.profile.sex')}
        <select bind:value={profile.sex}><option value="FEMALE">{t('settings.profile.female')}</option><option value="MALE">{t('settings.profile.male')}</option></select>
      </label>
      <label>{t('settings.profile.birthDate')} <input type="date" autocomplete="bday" bind:value={profile.birthDate} required aria-invalid={blocker === 'goals.needBirthDate'} aria-describedby={blocker === 'goals.needBirthDate' ? 'goal-error' : undefined} max={todayIn(tz())} /></label>
      <label>{t('settings.profile.height')} <input type="number" min="50" max="260" step="0.5" bind:value={profile.heightCm} required aria-invalid={blocker === 'goals.needHeight'} aria-describedby={blocker === 'goals.needHeight' ? 'goal-error' : undefined} /></label>
      <label>{t('goals.weightNow', { unit })} <input type="number" min="20" max="900" step="0.1" bind:value={weightNow} required aria-invalid={blocker === 'goals.needWeight'} aria-describedby={blocker === 'goals.needWeight' ? 'goal-error' : undefined} /></label>
      {#if aim !== 'keep'}
        <label>{t('goals.goalWeight', { unit })} <input type="number" min="20" max="900" step="0.1" bind:value={goalWeight} aria-invalid={blocker === 'goals.goalBelow' || blocker === 'goals.goalAbove'} aria-describedby={blocker === 'goals.goalBelow' || blocker === 'goals.goalAbove' ? 'goal-error' : undefined} placeholder={t('goals.optional')} /></label>
      {/if}
    </div>
    {#if knownKg != null && weightNow != null && Math.abs(toKg(weightNow, units) - knownKg) > 0.05}
      <p class="small muted">{t('goals.weightWillLog')}</p>
    {/if}

  {:else if step === 'pace'}
    <div class="choices" role="radiogroup" aria-label={t('goals.step.pace')}>
      {#each paces as p (p)}
        {@const pct = pctOfBody(p)}
        <label class="choice" class:on={Math.abs(pace - p) < 0.001}>
          <input type="radio" name="pace" value={p} bind:group={pace} />
          <strong>{t('goals.perWeek', { amount: paceLabel(p) })}</strong>
          <span class="small muted">
            {t('goals.perDay', { kcal: num((p * saved.goals.kcalPerKg) / 7) })}{#if pct != null}{' · '}{t('goals.ofBody', { pct: num(pct, 1) })}{/if}
          </span>
          {#if aim === 'lose' && pct != null && pct > 1}<span class="small warn">{t('goals.fast')}</span>{/if}
        </label>
      {/each}
    </div>
    <p class="small muted">{aim === 'lose' ? t('goals.paceLoseHelp') : t('goals.paceGainHelp')}</p>
    {#if reachBy}<p>{t('goals.reachBy', { weeks: reachBy.weeks, date: fullDate(reachBy.date) })}</p>{/if}

  {:else if step === 'activity'}
    <fieldset class="plain">
      <legend>{t('goals.dailyActivity')}</legend>
      {#each activity as [v, l] (v)}
        <label class="radio"><input type="radio" name="act" value={v} bind:group={activityFactor} /> {t(l)}</label>
      {/each}
      <p class="small muted">{t('goals.activityHelp')}</p>
    </fieldset>
    <fieldset class="plain">
      <legend>{t('goals.workoutsQ')}</legend>
      <label class="radio"><input type="radio" name="mode" value="adaptive" bind:group={mode} /> <span><strong>{t('goals.mode.adaptive')}</strong><br /><span class="small muted">{t('goals.mode.adaptiveNote')}</span></span></label>
      <label class="radio"><input type="radio" name="mode" value="dynamic" bind:group={mode} /> <span><strong>{t('goals.mode.dynamic')}</strong><br /><span class="small muted">{t('goals.mode.dynamicNote')}</span></span></label>
      <label class="radio"><input type="radio" name="mode" value="earn_back" bind:group={mode} /> <span><strong>{t('goals.mode.earnBack')}</strong><br /><span class="small muted">{t('goals.mode.earnBackNote')}</span></span></label>
      {#if mode === 'earn_back'}
        <label class="inline">{t('settings.goals.earnBackPct')} <input type="number" min="0" max="100" bind:value={earnBack} /></label>
      {/if}
    </fieldset>

  {:else if step === 'floor'}
    <p class="small muted">{t('goals.floorWhy')}</p>
    <label class="radio"><input type="radio" name="floor" value="standard" bind:group={floorType} /> <span><strong>{t('goals.floor.standard')}</strong><br /><span class="small muted">{t('goals.floor.standardNote')}</span></span></label>
    <label class="radio"><input type="radio" name="floor" value="custom" bind:group={floorType} /> <span><strong>{t('goals.floor.custom')}</strong><br /><span class="small muted">{t('goals.floor.customNote')}</span></span></label>
    {#if floorType === 'custom'}
      <label class="inline">{t('settings.goals.minimum')} <input type="number" min="800" max="5000" bind:value={floorKcal} required aria-invalid={blocker === 'goals.needFloor'} aria-describedby={blocker === 'goals.needFloor' ? 'goal-error' : undefined} /></label>
    {/if}
    <label class="radio"><input type="radio" name="floor" value="disabled" bind:group={floorType} /> <span><strong>{t('goals.floor.off')}</strong><br /><span class="small warn">{t('goals.floor.offNote')}</span></span></label>

  {:else if step === 'macros'}
    <label class="radio"><input type="checkbox" bind:checked={macrosOn} /> {t('goals.macrosOn')}</label>
    {#if macrosOn}
      <label class="inline">{t('goals.protein', { unit })}
        <input type="number" min="0.3" max="3.5" step="0.1" bind:value={proteinPerWeight} />
      </label>
      <p class="small muted">{t('goals.proteinHelp', { low: units === 'IMPERIAL' ? '0.5' : '1.2', high: units === 'IMPERIAL' ? '1' : '2.2', unit })}</p>
    {/if}

  {:else if step === 'review'}
    {#if preview?.target}
      <div class="result">
        <div class="small muted">{t('goals.yourTarget')}</div>
        <div class="big">{t('goals.kcalDay', { kcal: num(preview.target.targetKcal) })}</div>
        {#if preview.macroTargets && macrosOn}
          <div class="macros">{t('goals.macroLine', { p: num(preview.macroTargets.proteinG), c: num(preview.macroTargets.carbsG), f: num(preview.macroTargets.fatG) })}</div>
        {/if}
      </div>
      <table class="breakdown">
        <caption class="small muted">{t('goals.howWorkedOut')}</caption>
        <tbody>
          {#each preview.target.steps as s, i (i)}
            <tr><td>{stepLabel(s, preview.tdee?.source === 'FALLBACK')}</td><td class="num">{s.kcal >= 0 && i > 0 ? '+' : ''}{num(s.kcal)}</td></tr>
          {/each}
          <tr class="total"><td>{t('goals.target')}</td><td class="num">{num(preview.target.targetKcal)}</td></tr>
        </tbody>
      </table>
      {#if preview.target.floorApplied}<p class="small warn">{t('goals.floorRaised')}</p>{/if}
      {#if preview.tdee?.source === 'FALLBACK'}<p class="small muted">{t('goals.learning')}</p>{/if}
      {#if reachBy}<p>{t('goals.reachBy', { weeks: reachBy.weeks, date: fullDate(reachBy.date) })}</p>{/if}
      <p class="small muted">{t('goals.editLater')}</p>
    {:else if preview?.missing}
      <p class="error" role="alert">{t(preview.missing === 'profile' ? 'goals.missingProfile' : 'goals.missingWeight')}</p>
    {:else if !error}
      <p class="muted">{t('common.loading')}</p>
    {/if}
  {/if}

  {#if error}<p class="error" role="alert">{error}{#if step === 'review'} <button type="button" onclick={refresh}>{t('common.reload')}</button>{/if}</p>{/if}
  <p class="small warn" id="goal-error" role="status" class:sr-only={!blocker}>{blocker ? t(blocker) : ''}</p>

  <div class="nav">
    {#if index > 0}<button onclick={back} disabled={busy}>{t('goals.back')}</button>{:else}<button onclick={() => go('settings')}>{t('common.cancel')}</button>{/if}
    {#if step === 'review'}
      <button class="primary" onclick={save} disabled={busy || !preview?.target}>{t('goals.useThese')}</button>
    {:else}
      <button class="primary" onclick={next} disabled={!!blocker}>{t('goals.next')}</button>
    {/if}
  </div>
</section>
{/if}

<style>
  .progress { list-style: none; display: flex; flex-wrap: wrap; gap: 6px; padding: 0; margin: 16px 0; counter-reset: s; }
  .progress li { counter-increment: s; font-size: 0.8rem; padding: 4px 10px; border-radius: 999px; border: 1px solid var(--border); color: var(--text-secondary); }
  .progress li::before { content: counter(s) '. '; }
  .progress li.done { color: var(--text-primary); }
  .progress li.current { background: var(--accent); border-color: var(--accent-text); color: var(--accent-ink); font-weight: 600; }
  .wizard { max-width: 720px; display: grid; gap: 12px; }
  h2 { margin: 0; font-size: 1.2rem; }
  .choices { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 170px), 1fr)); gap: 10px; }
  .choice { display: grid; gap: 4px; padding: 12px 14px; border: 1px solid var(--border); border-radius: 10px; cursor: pointer; color: var(--text-primary); font-size: 1rem; }
  .choice.on { border-color: var(--accent-text); box-shadow: 0 0 0 1px var(--accent); }
  .choice input { position: absolute; opacity: 0; pointer-events: none; }
  .choice:has(input:focus-visible) { outline: 2px solid var(--focus); outline-offset: 2px; }
  .radio { display: flex; gap: 8px; align-items: flex-start; font-size: 1rem; color: var(--text-primary); padding: 4px 0; }
  .radio input { margin-top: 4px; }
  .inline { display: flex; align-items: center; gap: 8px; }
  .inline input { width: 6em; }
  .plain { border: 0; padding: 0; margin: 0; display: grid; gap: 2px; }
  .plain legend { font-weight: 600; margin-bottom: 4px; padding: 0; }
  .plain + .plain { margin-top: 12px; }
  .warn { color: var(--warning-text); }
  .result .big { font-size: 2.2rem; font-weight: 700; }
  .macros { font-variant-numeric: tabular-nums; }
  .breakdown { border-collapse: collapse; width: 100%; max-width: 420px; }
  .breakdown caption { text-align: left; margin-bottom: 4px; }
  .breakdown td { padding: 4px 0; border-bottom: 1px solid var(--border); }
  .breakdown .num { text-align: right; font-variant-numeric: tabular-nums; }
  .breakdown .total td { font-weight: 700; border-bottom: 0; }
  .nav { display: flex; justify-content: space-between; gap: 8px; margin-top: 8px; }
</style>
