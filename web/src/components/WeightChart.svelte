<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Daily weigh-ins (dots) with the smoothed trend (line) and optional goal weight. -->
<script lang="ts">
  import ChartValues from './ChartValues.svelte';
  import { intlLocale, t } from '../lib/i18n.svelte';
  import { linear, niceTicks } from '../lib/chart';
  import { fromKg, num, weightUnit } from '../lib/format';
  import type { EnergyDay, UserSettings } from '../lib/types';

  let { days, units, goalKg }: { days: EnergyDay[]; units: UserSettings['units']; goalKg: number | null } = $props();

  let width = $state(800);
  const height = 220;
  const m = { l: 48, r: 60, t: 12, b: 26 };

  const innerW = $derived(Math.max(100, width - m.l - m.r));
  const n = $derived(Math.max(1, days.length));
  const slot = $derived(innerW / n);
  const cx = (i: number) => m.l + slot * i + slot / 2;
  const conv = (kg: number) => fromKg(kg, units);

  const values = $derived(days.flatMap((d) => [d.weightKg, d.trendKg]).filter((v): v is number => v != null).map(conv));
  const goal = $derived(goalKg != null ? conv(goalKg) : null);
  // Include the goal in the scale only when it's reasonably close, so it doesn't flatten the trend.
  const lo = $derived(Math.min(...values, ...(goal != null && values.length && goal > Math.min(...values) - 5 ? [goal] : [])));
  const hi = $derived(Math.max(...values, ...(goal != null && values.length && goal < Math.max(...values) + 5 ? [goal] : [])));
  const yMin = $derived(values.length ? Math.floor(lo - 0.5) : 0);
  const yMax = $derived(values.length ? Math.ceil(hi + 0.5) : 1);
  const y = $derived(linear(yMin, yMax, height - m.b, m.t));
  const yTicks = $derived(niceTicks(yMin, yMax, 4));
  const labelEvery = $derived(Math.ceil(n / Math.max(2, Math.floor(innerW / 70))));

  const trendPath = $derived.by(() => {
    let d = '';
    let pen = false;
    days.forEach((day, i) => {
      if (day.trendKg == null) { pen = false; return; }
      d += `${pen ? 'L' : 'M'}${cx(i).toFixed(1)},${y(conv(day.trendKg)).toFixed(1)}`;
      pen = true;
    });
    return d;
  });

  let hover = $state<number | null>(null);
  function onMove(e: PointerEvent) {
    const rect = (e.currentTarget as SVGSVGElement).getBoundingClientRect();
    const i = Math.floor((e.clientX - rect.left - m.l) / slot);
    hover = i >= 0 && i < days.length ? i : null;
  }
  const fmtDate = (d: string) => new Date(`${d}T12:00:00Z`).toLocaleDateString(intlLocale(), { month: 'short', day: 'numeric', timeZone: 'UTC' });
  const unit = $derived(weightUnit(units));
</script>

<div class="chart" bind:clientWidth={width}>
  <div class="legend small">
    <span><i class="dot"></i>{t('energy.weightChart.weighIn')}</span>
    <span><i class="ln"></i>{t('energy.weightChart.trend')}</span>
    {#if goal != null}<span><i class="goal"></i>{t('energy.weightChart.goal')}</span>{/if}
  </div>
  {#if !values.length}
    <p class="muted small">{t('energy.noWeighInsPeriod')}</p>
  {:else}
    <svg {width} {height} role="img" aria-label={t('energy.weightChart.label', { unit })} onpointermove={onMove} onpointerleave={() => (hover = null)}>
      {#each yTicks as v}
        <line x1={m.l} x2={m.l + innerW} y1={y(v)} y2={y(v)} stroke="var(--grid)" />
        <text x={m.l - 6} y={y(v) + 4} text-anchor="end" class="tick">{num(v)}</text>
      {/each}
      {#each days as d, i}
        {#if i % labelEvery === 0}<text x={cx(i)} y={height - 8} text-anchor="middle" class="tick">{fmtDate(d.date)}</text>{/if}
      {/each}
      {#if goal != null && goal >= yMin && goal <= yMax}
        <line x1={m.l} x2={m.l + innerW} y1={y(goal)} y2={y(goal)} stroke="var(--text-secondary)" stroke-dasharray="4 4" />
        <text x={m.l + innerW + 6} y={y(goal) + 4} class="tick">{t('energy.goal')}</text>
      {/if}
      {#each days as d, i}
        {#if d.weightKg != null}<circle cx={cx(i)} cy={y(conv(d.weightKg))} r="3" fill="var(--hr-line)" />{/if}
      {/each}
      <path d={trendPath} fill="none" stroke="var(--series-1)" stroke-width="2" stroke-linejoin="round" />
      {#if hover !== null}
        <line x1={cx(hover)} x2={cx(hover)} y1={m.t} y2={height - m.b} stroke="var(--text-secondary)" />
      {/if}
    </svg>
    <ChartValues count={days.length} label={t('energy.weightChart.label', { unit })}>
      {#snippet children(i)}
        {@const d = days[i]}
        {fmtDate(d.date)} · {t('energy.weightChart.weighInValue', { value: d.weightKg != null ? `${num(conv(d.weightKg), 1)} ${unit}` : '—' })}
        · {t('energy.weightChart.trendValue', { value: d.trendKg != null ? `${num(conv(d.trendKg), 1)} ${unit}` : '—' })}
      {/snippet}
    </ChartValues>
    {#if hover !== null}
      {@const d = days[hover]}
      <div class="tooltip" style:left={`${Math.min(cx(hover) + 12, width - 160)}px`}>
        <div class="strong">{fmtDate(d.date)}</div>
        <div>{t('energy.weightChart.weighInValue', { value: d.weightKg != null ? `${num(conv(d.weightKg), 1)} ${unit}` : '—' })}</div>
        <div>{t('energy.weightChart.trendValue', { value: d.trendKg != null ? `${num(conv(d.trendKg), 1)} ${unit}` : '—' })}</div>
      </div>
    {/if}
  {/if}
</div>

<style>
  .chart { position: relative; width: 100%; }
  svg { display: block; touch-action: pan-y; }
  .tick { font-size: 11px; fill: var(--text-secondary); font-variant-numeric: tabular-nums; }
  .legend { display: flex; gap: 16px; flex-wrap: wrap; color: var(--text-secondary); margin-bottom: 4px; }
  .legend span { display: inline-flex; align-items: center; gap: 6px; }
  .dot { width: 8px; height: 8px; border-radius: 50%; background: var(--hr-line); display: inline-block; }
  .ln { width: 16px; border-top: 2px solid var(--series-1); display: inline-block; }
  .goal { width: 16px; border-top: 2px dashed var(--text-secondary); display: inline-block; }
  .tooltip { position: absolute; top: 30px; pointer-events: none; background: var(--surface-1); border: 1px solid var(--border); border-radius: 8px; padding: 6px 10px; font-size: 0.8rem; box-shadow: 0 2px 8px rgba(0,0,0,.12); }
  .strong { font-weight: 600; }
</style>
