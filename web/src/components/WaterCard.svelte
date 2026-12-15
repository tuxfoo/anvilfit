<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Drinking water for one day against the goal, with add and take-back buttons. -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';
  import { api, newId } from '../lib/api';
  import { addDays, num, zonedToIso } from '../lib/format';
  import { KINDS, ORIGIN_ANVILFIT, type SyncRecord } from '../lib/types';

  let { date, tz, totalMl, goalMl, entryTime, onchange }: {
    date: string; tz: string; totalMl: number; goalMl: number | null;
    /** When a new drink is logged: now on today, otherwise midday of the viewed day. */
    entryTime: () => string;
    onchange: () => void;
  } = $props();

  const AMOUNTS = [100, 150, 200, 250, 330, 500, 750, 1000];
  let amount = $state(Number(localStorage.getItem('anvilfit.waterStep')) || 250);
  let busy = $state(false);
  let error = $state('');
  $effect(() => localStorage.setItem('anvilfit.waterStep', String(amount)));

  const pct = $derived(goalMl ? Math.round((totalMl / goalMl) * 100) : null);
  const left = $derived(goalMl != null ? Math.max(0, goalMl - totalMl) : null);

  async function run(fn: () => Promise<unknown>) {
    if (busy) return;
    busy = true; error = '';
    try { await fn(); onchange(); }
    catch (e) { error = e instanceof Error ? e.message : t('water.updateFailed'); }
    finally { busy = false; }
  }

  const add = () => run(() => api.push([{
    id: newId(), kind: KINDS.hydration, provenance: { origin: ORIGIN_ANVILFIT }, startTime: entryTime(), payload: { volumeMl: amount },
  }]));

  /** Takes the amount back off the day's latest drink: shrinks it, or deletes it if it's smaller. */
  const takeBack = () => run(async () => {
    const from = zonedToIso(`${date}T00:00`, tz);
    const to = zonedToIso(`${addDays(date, 1)}T00:00`, tz);
    const recs = await api.get<SyncRecord[]>(`/records?kinds=${KINDS.hydration}&from=${from}&to=${to}`);
    const last = recs.sort((a, b) => b.startTime.localeCompare(a.startTime))[0];
    if (!last) return;
    const ml = (last.payload as { volumeMl: number }).volumeMl;
    if (ml <= amount) {
      if (confirm(t('common.confirmDelete'))) await api.remove(last);
    }
    else await api.push([{ ...last, payload: { ...last.payload, volumeMl: ml - amount }, baseVersion: last.version }]);
  });
</script>

<div class="card water">
  <h2>{t('water.title')}</h2>
  <div class="big">{num(totalMl)}{#if goalMl}<span class="unit">{' / '}{num(goalMl)}</span>{/if} <span class="unit">{t('units.symbol.ml')}</span></div>
  {#if goalMl}
    <div class="meter" role="img" aria-label={t('water.meter', { total: num(totalMl), goal: num(goalMl), pct: pct ?? 0 })}>
      <div style:width={`${Math.min(100, pct ?? 0)}%`}></div>
    </div>
    <div class="small muted">{left ? t('water.ofGoal', { pct: pct ?? 0, left: num(left) }) : t('water.reached', { pct: pct ?? 0 })}</div>
  {:else}
    <div class="small muted">{t('water.noGoal')}</div>
  {/if}
  <div class="row controls writes">
    <button onclick={takeBack} disabled={busy || totalMl <= 0} aria-label={t('water.remove', { ml: amount })}>−</button>
    <select bind:value={amount} aria-label={t('water.perTap')}>
      {#each AMOUNTS as a}<option value={a}>{t('water.ml', { ml: a })}</option>{/each}
    </select>
    <button class="primary" onclick={add} disabled={busy} aria-label={t('water.add', { ml: amount })}>+</button>
  </div>
  {#if error}<p class="error small" role="alert">{error}</p>{/if}
</div>

<style>
  .water h2 { margin-top: 0; }
  .big { font-size: 1.8rem; font-weight: 700; font-variant-numeric: tabular-nums; }
  .unit { font-size: 0.9rem; font-weight: 400; color: var(--text-secondary); }
  .meter { height: 10px; background: var(--surface-2); border-radius: 999px; overflow: hidden; margin: 10px 0 6px; }
  .meter div { height: 100%; background: var(--series-1); border-radius: 999px; }
  .controls { margin-top: 12px; }
  .controls button { min-width: 44px; font-size: 1.1rem; }
  .controls select { width: auto; }
</style>
