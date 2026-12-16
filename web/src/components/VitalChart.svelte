<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- One vital over time: a dot per reading, joined in time order; blood pressure has two lines
     (systolic and diastolic). Hover for the nearest reading. -->
<script lang="ts">
  import { intlLocale, t } from '../lib/i18n.svelte';
  import { linear, niceTicks, timeTicks } from '../lib/chart';
  import { dateTime } from '../lib/format';

  interface Pt { t: number; v: number; v2?: number | null; label?: string }
  let { points, labelAt, from, to, tz, names = null }: {
    points: Pt[]; labelAt?: (i: number) => string; from: number; to: number; tz: string;
    /** Two series (blood pressure): their names, for the legend. */
    names?: [string, string] | null;
  } = $props();

  let width = $state(300);
  const H = 170;
  const m = { l: 44, r: 12, t: 10, b: 24 };
  const innerW = $derived(Math.max(80, width - m.l - m.r));
  const x = $derived(linear(from, to, m.l, m.l + innerW));
  const values = $derived(points.flatMap((p) => (p.v2 != null ? [p.v, p.v2] : [p.v])));
  const ticks = $derived.by(() => {
    if (!values.length) return [0, 1];
    const lo = Math.min(...values), hi = Math.max(...values);
    const pad = (hi - lo) * 0.15 || Math.abs(hi) * 0.05 || 1;
    // niceTicks only gives ticks inside the range; widen to the next step either side so every reading is on the chart.
    const t = niceTicks(lo - pad, hi + pad, 4);
    const step = t.length > 1 ? t[1] - t[0] : 1;
    const out = [...t];
    if (out[0] > lo) out.unshift(Number((out[0] - step).toFixed(6)));
    if (out[out.length - 1] < hi) out.push(Number((out[out.length - 1] + step).toFixed(6)));
    return out;
  });
  const y = $derived(linear(ticks[0], ticks[ticks.length - 1], H - m.b, m.t));
  const xt = $derived(timeTicks(from, to, innerW, tz, 80));
  const path = (key: 'v' | 'v2') => points.filter((p) => p[key] != null).map((p, i) => `${i ? 'L' : 'M'}${x(p.t).toFixed(1)},${y(p[key] as number).toFixed(1)}`).join('');

  let hover = $state<number | null>(null);
  function move(e: PointerEvent) {
    const r = (e.currentTarget as SVGSVGElement).getBoundingClientRect();
    const px = e.clientX - r.left;
    let best = -1, d = Infinity;
    points.forEach((p, i) => { const dd = Math.abs(x(p.t) - px); if (dd < d) { d = dd; best = i; } });
    hover = best >= 0 && d < 40 ? best : null;
  }
  const r = $derived(points.length > 60 ? 2.5 : 4);
</script>

<div class="vc" bind:clientWidth={width}>
  {#if names}
    <div class="legend small" aria-label={t('vitals.legend')}><span><i class="sw s1"></i>{names[0]}</span><span><i class="sw s2"></i>{names[1]}</span></div>
  {/if}
  <svg {width} height={H} role="img" aria-label={t('vitals.page.readings', { count: points.length })} onpointermove={move} onpointerleave={() => (hover = null)}>
    {#each ticks as v (v)}
      <line x1={m.l} x2={m.l + innerW} y1={y(v)} y2={y(v)} stroke="var(--grid)" />
      <text x={m.l - 6} y={y(v) + 4} text-anchor="end" class="tick">{v.toLocaleString(intlLocale(), { maximumFractionDigits: 2 })}</text>
    {/each}
    {#each xt as tk (tk.t)}
      <text x={x(tk.t)} y={H - 6} text-anchor="middle" class="tick">{tk.label}</text>
    {/each}
    <line x1={m.l} x2={m.l + innerW} y1={H - m.b} y2={H - m.b} stroke="var(--axis)" />
    {#if points.length > 1}
      <path d={path('v')} class="line s1l" />
      {#if names}<path d={path('v2')} class="line s2l" />{/if}
    {/if}
    {#each points as p, i (i)}
      <circle cx={x(p.t)} cy={y(p.v)} {r} class="dot s1" class:on={i === hover} />
      {#if p.v2 != null}<circle cx={x(p.t)} cy={y(p.v2)} {r} class="dot s2" class:on={i === hover} />{/if}
    {/each}
  </svg>
  {#if hover !== null}
    {@const p = points[hover]}
    <div class="tip" style:left={`${Math.min(Math.max(x(p.t) + 10, 0), width - 170)}px`}>
      <strong>{labelAt ? labelAt(hover) : p.label}</strong><br /><span class="muted">{dateTime(new Date(p.t).toISOString(), tz)}</span>
    </div>
  {/if}
</div>

<style>
  .vc { position: relative; width: 100%; min-width: 0; overflow: hidden; }
  svg { display: block; touch-action: pan-y; }
  .tick { font-size: 11px; fill: var(--text-secondary); font-variant-numeric: tabular-nums; }
  .line { fill: none; stroke-width: 2; stroke-linejoin: round; }
  .s1l { stroke: var(--series-1); } .s2l { stroke: var(--series-2); }
  .dot { stroke: var(--surface-1); stroke-width: 2; }
  .s1 { fill: var(--series-1); background: var(--series-1); } .s2 { fill: var(--series-2); background: var(--series-2); }
  .dot.on { stroke: var(--text-primary); }
  .legend { display: flex; gap: 14px; color: var(--text-secondary); margin-bottom: 2px; }
  .legend span { display: inline-flex; gap: 6px; align-items: center; }
  .sw { width: 12px; height: 12px; border-radius: 3px; display: inline-block; }
  .tip { position: absolute; top: 18px; pointer-events: none; background: var(--surface-1); border: 1px solid var(--border); border-radius: 8px; padding: 6px 10px; font-size: 0.8rem; box-shadow: 0 2px 8px rgba(0,0,0,.12); min-width: 140px; }
</style>
