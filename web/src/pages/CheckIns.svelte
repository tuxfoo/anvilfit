<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Check-ins: body measurements for any date and time (including the past). Scale readings from
     Health Connect appear here automatically; deleting one removes it from AnvilFit only. -->
<script lang="ts">
  import { trackForm } from '../lib/recovery.svelte';
  import { latestOnly } from '../lib/latest';
  import Resource from '../components/Resource.svelte';
  import Trans from '../components/Trans.svelte';
  import { t, tx } from '../lib/i18n.svelte';
  import { api, newId } from '../lib/api';
  import { weight, dateTime, fromKg, nowZoned, num, originLabel, toKg, weightUnit, zonedToIso } from '../lib/format';
  import { noFuture } from '../lib/noFuture';
  import { enteredByLabel, myCoachTag, session, tz, units, type PersonRef } from '../lib/session.svelte';
  import ProgressPhotos from '../components/ProgressPhotos.svelte';
  import VitalChart from '../components/VitalChart.svelte';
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
  const measurementError = $derived(error === t('checkins.enterOne') ? 'measurement-error' : undefined);
  let saved = $state('');
  let busy = $state(false);

  const checkIn = trackForm('checkins', () => ({ at, weightVal, bodyFat, tapeVals, customName, customVal }), (fields) => {
    ({ at, weightVal, bodyFat, tapeVals, customName, customVal } = fields);
  });

  const viewing = $derived(session.viewing);
  let coaches = $state<PersonRef[]>([]);
  const canDelete = (r: SyncRecord) => !viewing || (r.payload as { enteredBy?: string }).enteredBy === myCoachTag();

  const gate = latestOnly();
  async function load() {
    const run = gate.start();
    const to = new Date(Date.now() + 86_400_000).toISOString();
    const from = new Date(Date.now() - 400 * 86_400_000).toISOString();
    try {
      const data = await api.get<SyncRecord[]>(`/records?kinds=${KINDS.body}&from=${from}&to=${to}`);
      if (gate.stale(run)) return;
      records = data;
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : t('checkins.couldNotLoad'); }
  }
  load();

  async function remove(r: SyncRecord) {
    if (busy || !confirm(r.provenance.origin === ORIGIN_ANVILFIT ? t('common.confirmDelete') : t('checkins.confirmDelete'))) return;
    busy = true; error = '';
    try { await api.remove(r, { asMember: !!viewing }); await load(); }
    catch (e) { error = e instanceof Error ? e.message : t('common.couldNotDelete'); }
    finally { busy = false; }
  }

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
    if (busy) return;
    busy = true;
    try {
      await api.push(changes, { asMember: !!viewing });
      saved = viewing ? t('checkins.savedFor', { count: changes.length, name: viewing.displayName || viewing.email }) : t('checkins.saved', { count: changes.length });
      checkIn.saved();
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
    const measurement = (value: string) => t('checkins.measurement', { name, value });
    if (MASS.includes(p.type)) return measurement(weight(p.value, units()));
    if (p.type === 'BODY_FAT_PCT') return measurement(t('units.percent', { v: num(p.value, 1) }));
    if (p.type === 'BMR') return measurement(t('food.kcalValue', { value: num(p.value) }));
    if (p.type === 'HEIGHT' && units() === 'IMPERIAL') {
      const inch = Math.round(p.value / 2.54);
      return measurement(t('units.height', { feet: Math.floor(inch / 12), inches: inch % 12 }));
    }
    const v = num(p.value, 1);
    return measurement(p.type === 'CUSTOM' ? v : t('units.cm', { v }));
  }

  // Trends: one measurement over time (weight is on Energy too, but body fat, bone mass, BMR, waist… only here).
  const MASS = ['WEIGHT', 'LEAN_MASS', 'BONE_MASS', 'BODY_WATER_MASS'];
  const TREND_DAYS = [30, 90, 365];
  let trendDays = $state(90);
  let trendKey = $state<string | null>(null);
  const keyOf = (p: { type: string; customName?: string }) => (p.type === 'CUSTOM' ? `CUSTOM:${p.customName ?? ''}` : p.type);
  const series = $derived.by(() => {
    const map = new Map<string, SyncRecord[]>();
    for (const r of records) {
      const k = keyOf(r.payload as { type: string; customName?: string });
      if (k !== 'HEIGHT') map.set(k, [...(map.get(k) ?? []), r]);
    }
    // Only what has at least two readings: one dot isn't a trend.
    return [...map.entries()].filter(([, l]) => l.length >= 2);
  });
  const trendName = (k: string) => (k.startsWith('CUSTOM:') ? k.slice(7) || t('checkins.custom') : label(k));
  const activeKey = $derived(trendKey && series.some(([k]) => k === trendKey) ? trendKey : (series.find(([k]) => k === 'BODY_FAT_PCT') ?? series[0])?.[0] ?? null);
  const trendTo = $derived(Date.now());
  const trendFrom = $derived(trendTo - trendDays * 86_400_000);
  const trendPoints = $derived.by(() => {
    const list = series.find(([k]) => k === activeKey)?.[1] ?? [];
    return list.map((r) => ({ t: Date.parse(r.startTime), r }))
      .filter((p) => p.t >= trendFrom && p.t <= trendTo)
      .sort((a, b) => a.t - b.t)
      .map(({ t: at, r }) => {
        const p = r.payload as { type: string; value: number };
        return { t: at, v: MASS.includes(p.type) ? Number(fromKg(p.value, units()).toFixed(1)) : p.value, label: show(r) };
      });
  });
</script>

{#if !session.viewing}<Resource read={() => api.get<PersonRef[]>('/me/coaches')} apply={(c) => { coaches = c; }} />{/if}

<h1>{t('checkins.checkIns')}</h1>
<p class="muted">{t('checkins.recordMeasurementsNowAny')}</p>

{#if viewing}
  <p class="small"><Trans key="checkins.forMember" values={{ name: viewing.displayName || viewing.email }}>{#snippet strong(s: string)}<strong>{s}</strong>{/snippet}</Trans></p>
{/if}
<form class="card form" aria-describedby={measurementError} oninput={checkIn.input} onsubmit={submit}>
  <label class="when">{t('checkins.dateTime')} <input type="datetime-local" bind:value={at} use:noFuture={tz()} required /></label>
  <fieldset>
    <legend>{t('checkins.body')}</legend>
    <div class="form-grid">
      <label>{t('checkins.weightUnit', { unit: weightUnit(units()) })} <input aria-describedby={measurementError} type="number" step="0.1" min="20" max="700" bind:value={weightVal} /></label>
      <label>{t('checkins.bodyFat')} <input aria-describedby={measurementError} type="number" step="0.1" min="2" max="75" bind:value={bodyFat} /></label>
    </div>
  </fieldset>
  <fieldset>
    <legend>{t('checkins.tapeMeasurementsCm')}</legend>
    <div class="form-grid">
      {#each tape as [type, label]}
        <label>{label} <input aria-describedby={measurementError} type="number" step="0.1" min="5" max="300" bind:value={tapeVals[type]} /></label>
      {/each}
    </div>
  </fieldset>
  <fieldset>
    <legend>{t('checkins.custom')}</legend>
    <div class="form-grid">
      <label>{t('checkins.name')} <input bind:value={customName} placeholder={t('checkins.eGGripStrength')} /></label>
      <label>{t('checkins.value')} <input aria-describedby={measurementError} type="number" step="any" bind:value={customVal} /></label>
    </div>
  </fieldset>
  {#if error}<p class="error small" id="measurement-error" role="alert">{error} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.reload')}</button></p>{/if}
  <p class="small" role="status" class:sr-only={!saved}>{saved}</p>
  <div><button class="primary" disabled={busy}>{t('checkins.saveCheck')}</button></div>
</form>

{#if series.length}
  <section class="card trends">
    <div class="spread">
      <h2>{t('checkins.trends')}</h2>
      <div class="segmented" role="group" aria-label={t('checkins.trendPeriod')}>
        {#each TREND_DAYS as d (d)}<button aria-pressed={trendDays === d} onclick={() => (trendDays = d)}>{t('common.days', { count: d })}</button>{/each}
      </div>
    </div>
    <div class="chips" role="group" aria-label={t('checkins.trendMeasure')}>
      {#each series as [k] (k)}<button class="chip" aria-pressed={activeKey === k} onclick={() => (trendKey = k)}>{trendName(k)}</button>{/each}
    </div>
    {#if trendPoints.length}
      <VitalChart points={trendPoints} from={trendFrom} to={trendTo} tz={tz()} />
    {:else}
      <p class="muted small">{t('checkins.trendNone', { count: trendDays })}</p>
    {/if}
  </section>
{/if}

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
            {#if canDelete(r)}<button class="link danger" aria-label={t('checkins.deleteMeasurement')} disabled={busy} onclick={() => remove(r)}>×</button>{/if}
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
  .trends { display: grid; gap: 10px; margin: 16px 0; }
  .trends h2 { margin: 0; }
  .chips { display: flex; flex-wrap: wrap; gap: 6px; }
  .chip { border: 1px solid var(--border); background: var(--surface-1); border-radius: 999px; padding: 3px 12px; font-size: 0.9rem; color: var(--text-primary); }
  .chip[aria-pressed="true"] { border-color: var(--accent-text); background: color-mix(in srgb, var(--accent) 12%, var(--surface-1)); font-weight: 600; }
  .form { display: grid; gap: 14px; margin: 16px 0; }
  .when { max-width: 260px; }
  .history { display: grid; gap: 10px; }
  .entry { border-top: 1px solid var(--border); padding-top: 8px; display: grid; gap: 4px; }
  .item { background: var(--surface-2); border-radius: 6px; padding: 2px 8px; }
  .link { border: 0; background: none; padding: 0 0 0 4px; cursor: pointer; }
</style>
