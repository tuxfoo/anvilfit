<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Check-ins: body measurements for any date and time (including the past). Scale readings from
     Health Connect appear here automatically; deleting one removes it from AnvilFit only. -->
<script lang="ts">
  import Trans from '../components/Trans.svelte';
  import { t, tx } from '../lib/i18n.svelte';
  import { api, newId } from '../lib/api';
  import { dateTime, fromKg, nowZoned, num, originLabel, toKg, weightUnit, zonedToIso } from '../lib/format';
  import { enteredByLabel, myCoachTag, session, tz, units, type PersonRef } from '../lib/session.svelte';
  import ProgressPhotos from '../components/ProgressPhotos.svelte';
  import { KINDS, ORIGIN_ANVILFIT, type SyncChange, type SyncRecord } from '../lib/types';

  const TAPE = ['NECK', 'CHEST', 'WAIST', 'HIPS', 'ARM', 'FOREARM', 'THIGH', 'CALF'] as const;
  const tape = $derived(TAPE.map((k) => [k, t(`checkins.measure.${k}`)] as const));
  const label = (type: string) => tx(`checkins.measure.${type}`, type);

  let at = $state(nowZoned(tz()));
  let weightVal = $state<number | null>(null);
  let bodyFat = $state<number | null>(null);
  let tapeVals = $state<Record<string, number | null>>({});
  let customName = $state('');
  let customVal = $state<number | null>(null);
  let records = $state<SyncRecord[]>([]);
  let error = $state('');
  let saved = $state('');
  let busy = $state(false);

  const viewing = $derived(session.viewing);
  let coaches = $state<PersonRef[]>([]);
  if (!session.viewing) api.get<PersonRef[]>('/me/coaches').then((c) => (coaches = c)).catch(() => {});
  const canDelete = (r: SyncRecord) => !viewing || (r.payload as { enteredBy?: string }).enteredBy === myCoachTag();

  async function load() {
    const to = new Date(Date.now() + 86_400_000).toISOString();
    const from = new Date(Date.now() - 400 * 86_400_000).toISOString();
    try { records = await api.get<SyncRecord[]>(`/records?kinds=${KINDS.body}&from=${from}&to=${to}`); }
    catch (e) { error = e instanceof Error ? e.message : t('checkins.couldNotLoad'); }
  }
  load();

  async function submit(e: SubmitEvent) {
    e.preventDefault();
    error = ''; saved = '';
    const startTime = zonedToIso(at, tz());
    const make = (type: string, value: number, customName?: string): SyncChange =>
      ({ id: newId(), kind: KINDS.body, provenance: { origin: ORIGIN_ANVILFIT }, startTime, payload: { type, value, customName } });
    const changes: SyncChange[] = [];
    if (weightVal != null) changes.push(make('WEIGHT', toKg(weightVal, units())));
    if (bodyFat != null) changes.push(make('BODY_FAT_PCT', bodyFat));
    for (const type of TAPE) if (tapeVals[type] != null) changes.push(make(type, tapeVals[type]!));
    if (customName && customVal != null) changes.push(make('CUSTOM', customVal, customName));
    if (!changes.length) { error = t('checkins.enterOne'); return; }
    busy = true;
    try {
      await api.push(changes, { asMember: !!viewing });
      saved = viewing ? t('checkins.savedFor', { count: changes.length, name: viewing.displayName || viewing.email }) : t('checkins.saved', { count: changes.length });
      weightVal = bodyFat = customVal = null; tapeVals = {}; customName = '';
      await load();
    } catch (err) { error = err instanceof Error ? err.message : t('common.couldNotSave'); }
    finally { busy = false; }
  }

  let shown = $state(20);

  // Group measurements taken at the same moment into one check-in.
  const groups = $derived.by(() => {
    const map = new Map<string, SyncRecord[]>();
    for (const r of records) map.set(r.startTime, [...(map.get(r.startTime) ?? []), r]);
    return [...map.entries()].sort((a, b) => b[0].localeCompare(a[0])).slice(0, shown);
  });
  const total = $derived(new Set(records.map((r) => r.startTime)).size);

  function show(r: SyncRecord): string {
    const p = r.payload as { type: string; value: number; customName?: string };
    const name = p.type === 'CUSTOM' ? p.customName ?? t('checkins.custom') : label(p.type);
    if (['WEIGHT', 'LEAN_MASS', 'BONE_MASS', 'BODY_WATER_MASS'].includes(p.type)) return `${name} ${num(fromKg(p.value, units()), 1)} ${weightUnit(units())}`;
    if (p.type === 'BODY_FAT_PCT') return `${name} ${num(p.value, 1)} %`;
    if (p.type === 'BMR') return `${name} ${num(p.value)} kcal`;
    if (p.type === 'HEIGHT' && units() === 'IMPERIAL') { const inch = Math.round(p.value / 2.54); return `${name} ${Math.floor(inch / 12)} ft ${inch % 12} in`; }
    return `${name} ${num(p.value, 1)}${p.type === 'CUSTOM' ? '' : ' cm'}`;
  }
</script>

<h1>{t('checkins.checkIns')}</h1>
<p class="muted">{t('checkins.recordMeasurementsNowAny')}</p>

{#if viewing}
  <p class="small"><Trans key="checkins.forMember" values={{ name: viewing.displayName || viewing.email }}>{#snippet strong(s: string)}<strong>{s}</strong>{/snippet}</Trans></p>
{/if}
<form class="card form" onsubmit={submit}>
  <label class="when">{t('checkins.dateTime')} <input type="datetime-local" bind:value={at} max={nowZoned(tz())} required /></label>
  <fieldset>
    <legend>{t('checkins.body')}</legend>
    <div class="form-grid">
      <label>{t('checkins.weightUnit', { unit: weightUnit(units()) })} <input type="number" step="0.1" min="20" max="700" bind:value={weightVal} /></label>
      <label>{t('checkins.bodyFat')} <input type="number" step="0.1" min="2" max="75" bind:value={bodyFat} /></label>
    </div>
  </fieldset>
  <fieldset>
    <legend>{t('checkins.tapeMeasurementsCm')}</legend>
    <div class="form-grid">
      {#each tape as [type, label]}
        <label>{label} <input type="number" step="0.1" min="5" max="300" bind:value={tapeVals[type]} /></label>
      {/each}
    </div>
  </fieldset>
  <fieldset>
    <legend>{t('checkins.custom')}</legend>
    <div class="form-grid">
      <label>{t('checkins.name')} <input bind:value={customName} placeholder={t('checkins.eGGripStrength')} /></label>
      <label>{t('checkins.value')} <input type="number" step="any" bind:value={customVal} /></label>
    </div>
  </fieldset>
  {#if error}<p class="error small" role="alert">{error}</p>{/if}
  {#if saved}<p class="small" role="status">{saved}</p>{/if}
  <div><button class="primary" disabled={busy}>{t('checkins.saveCheck')}</button></div>
</form>

<ProgressPhotos />

<div class="card history">
  <h2>{t('checkins.history')}</h2>
  {#each groups as [when, items]}
    <div class="entry">
      <div class="spread">
        <strong>{dateTime(when, tz())}</strong>
        <span class="badge">{enteredByLabel((items[0].payload as { enteredBy?: string }).enteredBy, coaches) ?? (items[0].provenance.origin !== ORIGIN_ANVILFIT ? t('checkins.automatic', { origin: originLabel(items[0].provenance.origin) }) : originLabel(items[0].provenance.origin))}</span>
      </div>
      <div class="row small">
        {#each items as r}
          <span class="item">{show(r)}
            {#if canDelete(r)}<button class="link danger" aria-label={t('checkins.deleteMeasurement')} onclick={async () => { if (r.provenance.origin === ORIGIN_ANVILFIT || confirm(t('checkins.confirmDelete'))) { await api.remove(r, { asMember: !!viewing }); await load(); } }}>×</button>{/if}
          </span>
        {/each}
      </div>
    </div>
  {:else}
    <p class="muted small">{t('checkins.noCheckInsYet')}</p>
  {/each}
  {#if total > shown}
    <button onclick={() => (shown += 20)}>{t('checkins.showMore', { count: total - shown })}</button>
  {/if}
</div>

<style>
  .form { display: grid; gap: 14px; margin: 16px 0; }
  .when { max-width: 260px; }
  .history { display: grid; gap: 10px; }
  .entry { border-top: 1px solid var(--border); padding-top: 8px; display: grid; gap: 4px; }
  .item { background: var(--surface-2); border-radius: 6px; padding: 2px 8px; }
  .link { border: 0; background: none; padding: 0 0 0 4px; cursor: pointer; }
</style>
