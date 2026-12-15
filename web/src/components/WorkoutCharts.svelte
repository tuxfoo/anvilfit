<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!--
  A workout over time as stacked charts sharing one time axis: heart rate, speed (or pace), elevation,
  cadence. Each row has its own scale; one crosshair moves across all rows and shows each value.
-->
<script lang="ts">
  import ChartValues from './ChartValues.svelte';
  import { t } from '../lib/i18n.svelte';
  import { num } from '../lib/format';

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

  const clock = (s: number) => {
    const hh = Math.floor(s / 3600); const mm = Math.floor((s % 3600) / 60); const ss = Math.round(s % 60);
    return hh ? `${hh}:${String(mm).padStart(2, '0')}:${String(ss).padStart(2, '0')}` : `${mm}:${String(ss).padStart(2, '0')}`;
  };

  function scale(pts: SeriesPoint[]) {
    const vs = pts.map((p) => p.v);
    let lo = Math.min(...vs); let hi = Math.max(...vs);
    if (hi - lo < 1e-6) { lo -= 1; hi += 1; }
    const pad = (hi - lo) * 0.08;
    return { lo: lo - pad, hi: hi + pad, min: Math.min(...vs), max: Math.max(...vs) };
  }
  /**
   * Seconds without data that break the line: 2 minutes, or three times the usual spacing for
   * watches that only read every few minutes (otherwise their points would never join up).
   */
  function gapOf(pts: SeriesPoint[]) {
    const steps = pts.slice(1).map((p, i) => p.s - pts[i].s).sort((a, b) => a - b);
    return Math.max(120, 3 * (steps[Math.floor(steps.length / 2)] ?? 0));
  }
  function path(pts: SeriesPoint[], y: (v: number) => number) {
    const gap = gapOf(pts);
    let d = ''; let prev: SeriesPoint | null = null;
    for (const p of pts) {
      d += `${prev && p.s - prev.s <= gap ? 'L' : 'M'}${x(p.s).toFixed(1)},${y(p.v).toFixed(1)}`;
      prev = p;
    }
    return d;
  }
  function at(pts: SeriesPoint[], s: number): SeriesPoint | null {
    let best: SeriesPoint | null = null;
    for (const p of pts) if (!best || Math.abs(p.s - s) < Math.abs(best.s - s)) best = p;
    return best && Math.abs(best.s - s) <= gapOf(pts) ? best : null;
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
    {@const hv = hoverS != null ? at(r.points, hoverS) : null}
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
        <path d={`${path(r.points, y)}L${x(r.points.at(-1)!.s)},${h - padY}L${x(r.points[0].s)},${h - padY}Z`} fill={r.color} opacity="0.15" />
      {/if}
      <path d={path(r.points, y)} fill="none" stroke={r.color} stroke-width="2" stroke-linejoin="round" />
      {#if hoverS != null}
        <line x1={x(hoverS)} x2={x(hoverS)} y1="0" y2={h} stroke="var(--text-secondary)" />
        {#if hv}<circle cx={x(hv.s)} cy={y(hv.v)} r="4" fill={r.color} stroke="var(--surface-1)" stroke-width="2" />{/if}
      {/if}
    </svg>
    <ChartValues count={r.points.length} label={r.label}>
      {#snippet children(i)}
        {t('workout.charts.at', { time: clock(r.points[i].s) })} · {r.fmt(r.points[i].v)} {r.unit}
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
