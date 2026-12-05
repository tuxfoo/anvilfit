<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!--
  Daily totals for the last N days as small multiples: one row per nutrient, each on its own scale,
  with the current goal or limit as a dashed line. Days with nothing logged are gaps, not zeros.
-->
<script lang="ts">
  import { api } from '../lib/api';
  import { addDays, isoToZoned, num, todayIn, zonedToIso } from '../lib/format';
  import { ALL_NUTRIENTS, goalsFrom, totals } from '../lib/nutrition';
  import { KINDS, type DaySummary, type SyncRecord } from '../lib/types';

  let { tz, days = 14 }: { tz: string; days?: number } = $props();

  let records = $state<SyncRecord[]>([]);
  let today = $state<DaySummary | null>(null);
  let error = $state('');

  const end = $derived(todayIn(tz));
  const dates = $derived(Array.from({ length: days }, (_, i) => addDays(end, i - days + 1)));

  async function load() {
    error = '';
    try {
      const from = zonedToIso(`${dates[0]}T00:00`, tz);
      const to = zonedToIso(`${addDays(end, 1)}T00:00`, tz);
      [records, today] = await Promise.all([
        api.get<SyncRecord[]>(`/records?kinds=${KINDS.nutrition}&from=${from}&to=${to}`),
        api.get<DaySummary>(`/dashboard/day?date=${end}`),
      ]);
    } catch (e) { error = e instanceof Error ? e.message : 'Could not load nutrition'; }
  }
  $effect(() => { void days; void tz; load(); });

  const perDay = $derived.by(() => {
    const byDate = new Map<string, SyncRecord[]>();
    for (const r of records) {
      const d = isoToZoned(r.startTime, tz).slice(0, 10);
      byDate.set(d, [...(byDate.get(d) ?? []), r]);
    }
    return dates.map((d) => (byDate.has(d) ? totals(byDate.get(d)!) : null));
  });

  const goals = $derived(goalsFrom(today?.energy?.macroTargets));
  const kcalGoal = $derived(today?.energy?.target.targetKcal ?? null);

  // Calories and the main macros always; other nutrients only if something was logged or a limit is set.
  const rows = $derived([
    { key: 'kcal', label: 'Calories', unit: 'kcal', step: 1, goal: kcalGoal != null ? { value: kcalGoal, limit: false } : null },
    ...ALL_NUTRIENTS
      .filter((n) => ['proteinG', 'carbsG', 'fatG', 'fiberG', 'sugarG'].includes(n.key) || goals[n.key] || perDay.some((t) => (t?.[n.key] ?? 0) > 0))
      .filter((n) => n.key !== 'waterMl')
      .map((n) => ({ ...n, goal: goals[n.key] ?? null })),
  ]);

  let width = $state(600);
  const h = 44;
  const pad = 4;
  let hover = $state<number | null>(null);
  const x = (i: number) => pad + (i * (width - 2 * pad)) / Math.max(1, days - 1);

  function series(key: string) { return perDay.map((t) => (t ? (t[key] ?? 0) : null)); }

  function path(vals: (number | null)[], y: (v: number) => number) {
    let d = ''; let pen = false;
    vals.forEach((v, i) => {
      if (v == null) { pen = false; return; }
      d += `${pen ? 'L' : 'M'}${x(i).toFixed(1)},${y(v).toFixed(1)}`; pen = true;
    });
    return d;
  }

  function onMove(e: PointerEvent) {
    const rect = (e.currentTarget as SVGElement).getBoundingClientRect();
    const i = Math.round(((e.clientX - rect.left - pad) / (width - 2 * pad)) * (days - 1));
    hover = i >= 0 && i < days ? i : null;
  }
  const fmtDate = (d: string) => new Date(`${d}T12:00:00Z`).toLocaleDateString(undefined, { month: 'short', day: 'numeric', timeZone: 'UTC' });
  const digits = (step: number, unit: string) => (unit === 'g' && step < 1 ? 1 : 0);
</script>

<div class="trends">
  {#if error}<p class="error small" role="alert">{error}</p>{/if}
  <p class="small muted head">
    {hover != null ? fmtDate(dates[hover]) : `Last ${days} days, latest on the right`} · each row has its own scale · dashed line = current goal or limit
  </p>
  {#each rows as r}
    {@const vals = series(r.key)}
    {@const present = vals.filter((v): v is number => v != null)}
    {@const lo0 = Math.min(...present, r.goal?.value ?? Infinity)}
    {@const hi0 = Math.max(...present, r.goal?.value ?? -Infinity)}
    {@const span = Math.max(hi0 - lo0, hi0 * 0.1, 1)}
    {@const lo = Math.max(0, lo0 - span * 0.1)}
    {@const hi = lo + (hi0 - lo) + span * 0.1}
    {@const y = (v: number) => h - pad - ((v - lo) / (hi - lo)) * (h - 2 * pad)}
    {@const shown = hover != null ? vals[hover] : vals.at(-1)}
    {@const avg = present.length ? present.reduce((a, b) => a + b, 0) / present.length : null}
    {@const over = r.goal?.limit && shown != null && shown > r.goal.value}
    <div class="row-t">
      <div class="label">{r.label}</div>
      <div class="plot" bind:clientWidth={width}>
        <svg width={width} height={h} role="img" onpointermove={onMove} onpointerleave={() => (hover = null)}
          aria-label={`${r.label} per day for ${days} days. Average ${avg != null ? num(avg, digits(r.step, r.unit)) : 'none'} ${r.unit}${r.goal ? `, ${r.goal.limit ? 'limit' : 'goal'} ${num(r.goal.value)} ${r.unit}` : ''}.`}>
          {#if r.goal}
            <line x1={pad} x2={width - pad} y1={y(r.goal.value)} y2={y(r.goal.value)} stroke="var(--text-secondary)" stroke-dasharray="3 3" />
          {/if}
          <path d={path(vals, y)} fill="none" stroke="var(--series-1)" stroke-width="2" stroke-linejoin="round" />
          {#each vals as v, i}
            {#if v != null && (hover === i || i === days - 1)}
              <circle cx={x(i)} cy={y(v)} r="4" fill="var(--series-1)" stroke="var(--surface-1)" stroke-width="2" />
            {/if}
          {/each}
          {#if hover != null}<line x1={x(hover)} x2={x(hover)} y1="0" y2={h} stroke="var(--text-secondary)" />{/if}
        </svg>
      </div>
      <div class="value" class:over>
        <strong>{shown != null ? num(shown, digits(r.step, r.unit)) : '—'}</strong> <span class="small muted">{r.unit}</span>
        <div class="small muted">avg {avg != null ? num(avg, digits(r.step, r.unit)) : '—'}</div>
      </div>
    </div>
  {/each}
</div>

<style>
  .head { margin: 0 0 8px; }
  .row-t { display: grid; grid-template-columns: 110px 1fr 100px; gap: 12px; align-items: center; padding: 6px 0; border-top: 1px solid var(--border); }
  .label { font-size: 0.9rem; }
  .plot { min-width: 0; }
  svg { display: block; touch-action: pan-y; }
  .value { text-align: right; font-variant-numeric: tabular-nums; }
  .value.over strong { color: var(--danger); }
  @media (max-width: 520px) { .row-t { grid-template-columns: 80px 1fr 80px; gap: 8px; } }
</style>
