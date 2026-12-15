<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Vital signs from the phone (Health Connect): heart-rate variability, blood pressure, glucose, blood
     oxygen, breathing rate and temperatures. Each has its latest reading, the period's average and
     range, a chart, and the readings. Numbers only: no judgements of what's healthy. -->
<script lang="ts">
  import { latestOnly } from '../lib/latest';
  import Trans from '../components/Trans.svelte';
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { num, addDays, dateTime, originLabel, todayIn, zonedToIso } from '../lib/format';
  import { session, tz, units } from '../lib/session.svelte';
  import { convert, detailText, digits, format, unitOf, VITALS, type VitalPayload, type VitalType } from '../lib/vitals';
  import { KINDS, type SyncRecord } from '../lib/types';
  import VitalChart from '../components/VitalChart.svelte';

  const RANGES = [7, 30, 90];
  let range = $state(30);
  let records = $state<SyncRecord[] | null>(null);
  let error = $state('');
  let open = $state<Record<string, boolean>>({});

  const to = $derived(Date.parse(zonedToIso(`${addDays(todayIn(tz()), 1)}T00:00`, tz())));
  const from = $derived(Date.parse(zonedToIso(`${addDays(todayIn(tz()), -range + 1)}T00:00`, tz())));

  const gate = latestOnly();
  async function load() {
    const run = gate.start();
    error = '';
    try {
      const got = await api.get<SyncRecord[]>(`/records?kinds=${KINDS.vital}&from=${new Date(from).toISOString()}&to=${new Date(to).toISOString()}`);
      // One dated later today (a wrong clock or time zone) would show as the latest.
      if (!gate.stale(run)) records = got.filter((r) => Date.parse(r.startTime) <= Date.now());
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : t('vitals.page.couldNotLoad'); }
  }
  $effect(() => { void range; load(); });

  const byType = $derived.by(() => {
    const m = new Map<VitalType, SyncRecord[]>();
    for (const r of records ?? []) {
      const p = r.payload as unknown as VitalPayload;
      m.set(p.type, [...(m.get(p.type) ?? []), r]);
    }
    for (const list of m.values()) list.sort((a, b) => a.startTime.localeCompare(b.startTime));
    return m;
  });
  const shown = $derived(VITALS.filter((v) => byType.has(v.type)));

  function stats(list: SyncRecord[], t: VitalType) {
    const u = units();
    const vs = list.map((r) => convert(t, (r.payload as unknown as VitalPayload).value, u));
    const v2 = list.map((r) => (r.payload as unknown as VitalPayload).value2).filter((v): v is number => v != null).map((v) => convert(t, v, u));
    const avg = (xs: number[]) => xs.reduce((a, b) => a + b, 0) / xs.length;
    const d = digits(t, u);
    const one = (xs: number[]) => ({ avg: num(avg(xs), d), lo: num(Math.min(...xs), d), hi: num(Math.max(...xs), d) });
    return { main: one(vs), second: v2.length ? one(v2) : null };
  }
  const pts = (list: SyncRecord[]) => list.map((r) => {
    const p = r.payload as unknown as VitalPayload;
    return { t: Date.parse(r.startTime), v: convert(p.type, p.value, units()), v2: p.value2 != null ? convert(p.type, p.value2, units()) : null, label: format(p, units()) };
  });
</script>

<div class="spread head">
  <div>
    <h1>{t('vitals.vitals')}</h1>
    <p class="muted">{t('vitals.readingsFitnessEstimatesFrom')}</p>
  </div>
  <div class="segmented" role="group" aria-label={t('vitals.period')}>
    {#each RANGES as r (r)}<button aria-pressed={range === r} onclick={() => (range = r)}>{t('common.days', { count: r })}</button>{/each}
  </div>
</div>

{#if error}<p class="error" role="alert">{error} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.retry')}</button></p>{/if}

{#if records == null}
  {#if !error}<p class="muted">{t('common.loading')}</p>{/if}
{:else if !shown.length}
  <section class="card">
    <p>{t('vitals.page.none', { count: range })}</p>
    {#if !session.viewing}
      <p class="small muted"><Trans key="vitals.page.fromApp">{#snippet strong(s: string)}<strong>{s}</strong>{/snippet}</Trans></p>
    {/if}
  </section>
{:else}
  <div class="grid">
    {#each shown as v (v.type)}
      {@const list = byType.get(v.type)!}
      {@const last = list[list.length - 1]}
      {@const lp = last.payload as unknown as VitalPayload}
      {@const s = stats(list, v.type)}
      <section class="card vital" aria-labelledby={`v-${v.type}`}>
        <div class="spread top">
          <h2 id={`v-${v.type}`}>{v.label}</h2>
          <span class="small muted">{t('vitals.page.readings', { count: list.length })}</span>
        </div>
        <div class="latest">
          <span class="big">{format(lp, units(), false)}</span> <span class="muted">{unitOf(v.type, units())}</span>
          <div class="small muted">{detailText(lp) ? t('vitals.page.latestDetail', { when: dateTime(last.startTime, tz()), detail: detailText(lp) }) : t('vitals.page.latest', { when: dateTime(last.startTime, tz()) })}</div>
        </div>
        {#if list.length > 1}
          <p class="small muted">
            {s.second ? t('vitals.page.averageBp', { avg: s.main.avg, avg2: s.second.avg, lo: s.main.lo, hi: s.main.hi, lo2: s.second.lo, hi2: s.second.hi }) : t('vitals.page.average', { avg: s.main.avg, lo: s.main.lo, hi: s.main.hi })}
          </p>
          <VitalChart points={pts(list)} {from} {to} tz={tz()} names={v.type === 'BLOOD_PRESSURE' ? [t('vitals.page.systolic'), t('vitals.page.diastolic')] : null} />
        {/if}
        {#if v.about}<p class="small muted about">{v.about}</p>{/if}
        <button class="link small" aria-expanded={!!open[v.type]} onclick={() => (open[v.type] = !open[v.type])}>{open[v.type] ? t('vitals.page.hideReadings') : t('vitals.page.showReadings')}</button>
        {#if open[v.type]}
          <ul class="readings">
            {#each [...list].reverse() as r (r.id)}
              {@const p = r.payload as unknown as VitalPayload}
              <li><span class="num">{format(p, units())}</span> <span class="small muted">{dateTime(r.startTime, tz())}{detailText(p) ? ` · ${detailText(p)}` : ''} · {originLabel(r.provenance.origin)}</span></li>
            {/each}
          </ul>
        {/if}
      </section>
    {/each}
  </div>
{/if}

<style>
  .head { margin-bottom: 16px; gap: 12px; flex-wrap: wrap; }
  .grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(min(100%, 440px), 1fr)); gap: 16px; }
  .vital { display: grid; grid-template-columns: minmax(0, 1fr); gap: 6px; align-content: start; min-width: 0; }
  h2 { margin: 0; font-size: 1.05rem; }
  .top { align-items: baseline; }
  .big { font-size: 1.8rem; font-weight: 700; font-variant-numeric: tabular-nums; }
  p { margin: 0; }
  .about { margin-top: 2px; }
  .link { border: 0; background: none; padding: 0; color: var(--accent-text); cursor: pointer; justify-self: start; }
  .readings { list-style: none; padding: 0; margin: 0; max-height: 260px; overflow: auto; display: grid; gap: 4px; }
  .num { font-variant-numeric: tabular-nums; font-weight: 600; }
</style>
