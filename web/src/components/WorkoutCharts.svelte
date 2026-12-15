<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!--
  A workout over time as stacked charts sharing one time axis: heart rate, speed (or pace), elevation,
  cadence. Each row has its own scale; one crosshair moves across all rows and shows each value.
-->
<script lang="ts">
  import { sampleLine, linePath, nearestIndex, workoutGap } from '../lib/chart';
  import ChartValues from './ChartValues.svelte';
  import { t } from '../lib/i18n.svelte';
  import { elapsed } from '../lib/format';

  export interface SeriesPoint { s: number; v: number }
  export interface Row { key: string; label: string; unit: string; points: SeriesPoint[]; fmt: (v: number) => string; area?: boolean; color: string;
    /** Show the range high-to-low (pace: fastest first). */
    higherFirst?: boolean }

  let { rows, durationS }: { rows: Row[]; durationS: number } = $props();

  let width = $state(600);
  const h = 72;
  const padY = 6;
  const left = 44;
  let hoverS = $state<number | null>(null);
  const plotW = $derived(Math.max(50, width - left));
  const x = (s: number) => left + (s / Math.max(1, durationS)) * plotW;

  const clock = elapsed;

  function scale(pts: SeriesPoint[]) {
    let min = Infinity, max = -Infinity;
    for (const p of pts) { min = Math.min(min, p.v); max = Math.max(max, p.v); }
    let lo = min, hi = max;
    if (hi - lo < 1e-6) { lo -= 1; hi += 1; }
    const pad = (hi - lo) * 0.08;
    return { lo: lo - pad, hi: hi + pad, min, max };
  }
  function path(pts: SeriesPoint[], y: (v: number) => number, gap: number) {
    const factor = plotW / Math.max(1, durationS);
    const px = (p: SeriesPoint) => left + p.s * factor;
    const split = (a: SeriesPoint, b: SeriesPoint) => b.s - a.s > gap;
    return linePath(sampleLine(pts, px, p => p.v, split), px, p => y(p.v), split);
  }
  function at(pts: SeriesPoint[], s: number, gap: number) {
    const best = pts[nearestIndex(pts, p => p.s, s, true)];
    return best && Math.abs(best.s - s) <= gap ? best : null;
  }
  function onMove(e: PointerEvent) {
    const r = (e.currentTarget as Element).getBoundingClientRect();
    const s = ((e.clientX - r.left - left) / plotW) * durationS;
    hoverS = s >= 0 && s <= durationS ? s : null;
  }
  const ticks = $derived.by(() => {
    const step = [60, 300, 600, 900, 1800, 3600, 7200].find((st) => durationS / st <= 6) ?? 7200;
    return Array.from({ length: Math.floor(durationS / step) + 1 }, (_, i) => i * step);
  });
</script>

<div class="charts" bind:clientWidth={width}>
  <div class="head small muted">{hoverS != null ? t('workout.charts.at', { time: clock(hoverS) }) : t('workout.charts.hover')}</div>
  {#each rows as r (r.key)}
    {@const sc = scale(r.points)}
    {@const y = (v: number) => h - padY - ((v - sc.lo) / (sc.hi - sc.lo)) * (h - 2 * padY)}
    {@const gap = workoutGap(r.points)}
    {@const d = path(r.points, y, gap)}
    {@const hv = hoverS != null ? at(r.points, hoverS, gap) : null}
    <div class="row-h">
      <span class="label">{r.label}</span>
      <span class="val">
        {#if hv}<strong>{r.fmt(hv.v)}</strong>{:else}<span class="muted">{r.higherFirst ? `${r.fmt(sc.max)}–${r.fmt(sc.min)}` : `${r.fmt(sc.min)}–${r.fmt(sc.max)}`}</span>{/if}
        <span class="muted small">{r.unit}</span>
      </span>
    </div>
    <svg {width} height={h} role="img" aria-label={t('workout.charts.rowLabel', { name: r.label, min: r.fmt(sc.min), max: r.fmt(sc.max), unit: r.unit })}
      onpointermove={onMove} onpointerdown={onMove} onpointerleave={() => (hoverS = null)}>
      <line x1={left} x2={width} y1={h - padY} y2={h - padY} stroke="var(--axis)" />
      <text x={left - 6} y={y(sc.max) + 4} text-anchor="end" class="tick">{r.fmt(sc.max)}</text>
      <text x={left - 6} y={y(sc.min) + 4} text-anchor="end" class="tick">{r.fmt(sc.min)}</text>
      {#if r.area}
        <path d={`${d}L${x(r.points.at(-1)!.s)},${h - padY}L${x(r.points[0].s)},${h - padY}Z`} fill={r.color} opacity="0.15" />
      {/if}
      <path d={d} fill="none" stroke={r.color} stroke-width="2" stroke-linejoin="round" />
      {#if hoverS != null}
        <line x1={x(hoverS)} x2={x(hoverS)} y1="0" y2={h} stroke="var(--text-secondary)" />
        {#if hv}<circle cx={x(hv.s)} cy={y(hv.v)} r="4" fill={r.color} stroke="var(--surface-1)" stroke-width="2" />{/if}
      {/if}
    </svg>
    <ChartValues count={r.points.length} label={r.label}>
      {#snippet children(i)}
        {t('workout.charts.at', { time: clock(r.points[i].s) })} · {t('units.value', { value: r.fmt(r.points[i].v), unit: r.unit })}
      {/snippet}
    </ChartValues>
  {/each}
  <svg {width} height="18" aria-hidden="true">
    {#each ticks as t}<text x={x(t)} y="13" text-anchor={t === 0 ? 'start' : 'middle'} class="tick">{clock(t)}</text>{/each}
  </svg>
</div>

<style>
  .charts { display: grid; gap: 2px; min-width: 0; }
  .head { margin-bottom: 4px; }
  .row-h { display: flex; justify-content: space-between; align-items: baseline; margin-top: 8px; font-size: 0.9rem; }
  .label { font-weight: 600; }
  .val { font-variant-numeric: tabular-nums; }
  svg { display: block; touch-action: pan-y; overflow: visible; }
  .tick { font-size: 10px; fill: var(--text-secondary); font-variant-numeric: tabular-nums; }
</style>
