<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Daily intake (bars) against the calorie target and estimated expenditure (lines). One kcal axis. -->
<script lang="ts">
  import { focusOverflow } from '../lib/focus';
  import { t } from '../lib/i18n.svelte';
  import { chartDate } from '../lib/trends';
  import { barPath, linear, niceTicks } from '../lib/chart';
  import { num } from '../lib/format';
  import type { EnergyDay } from '../lib/types';

  let { days }: { days: EnergyDay[] } = $props();

  let width = $state(800);
  let showTable = $state(false);
  const height = 260;
  const m = { l: 48, r: 60, t: 12, b: 26 };

  const innerW = $derived(Math.max(100, width - m.l - m.r));
  const n = $derived(Math.max(1, days.length));
  const slot = $derived(innerW / n);
  const yMax = $derived(Math.max(1000, ...days.flatMap((d) => [d.intakeKcal ?? 0, d.targetKcal ?? 0, d.tdeeKcal ?? 0])) * 1.08);
  const y = $derived(linear(0, yMax, height - m.b, m.t));
  const yTicks = $derived(niceTicks(0, yMax, 4));
  const cx = (i: number) => m.l + slot * i + slot / 2;

  function line(values: (number | null)[]): string {
    let d = '';
    let pen = false;
    values.forEach((v, i) => {
      if (v == null) { pen = false; return; }
      d += `${pen ? 'L' : 'M'}${cx(i).toFixed(1)},${y(v).toFixed(1)}`;
      pen = true;
    });
    return d;
  }
  const targetPath = $derived(line(days.map((d) => d.targetKcal)));
  const tdeePath = $derived(line(days.map((d) => d.tdeeKcal)));
  const lastTarget = $derived([...days].reverse().find((d) => d.targetKcal != null)?.targetKcal ?? null);
  const lastTdee = $derived([...days].reverse().find((d) => d.tdeeKcal != null)?.tdeeKcal ?? null);
  const labelEvery = $derived(Math.ceil(n / Math.max(2, Math.floor(innerW / 70))));

  let hover = $state<number | null>(null);
  function onMove(e: PointerEvent) {
    const rect = (e.currentTarget as SVGSVGElement).getBoundingClientRect();
    const i = Math.floor((e.clientX - rect.left - m.l) / slot);
    hover = i >= 0 && i < days.length ? i : null;
  }
  const fmtDate = $derived(chartDate());
</script>

<div class="chart" bind:clientWidth={width}>
  <div class="spread">
    <div class="legend small">
      <span><i class="sw" style:background="var(--series-1)"></i>{t('energy.chart.eaten')}</span>
      <span><i class="ln target" style:border-color="var(--series-2)"></i>{t('energy.chart.target')}</span>
      <span><i class="ln" style:border-color="var(--series-3)"></i>{t('energy.chart.tdee')}</span>
    </div>
    <button class="small" onclick={() => (showTable = !showTable)}>{showTable ? t('energy.chart.showChart') : t('energy.chart.showTable')}</button>
  </div>

  {#if showTable}
    <div use:focusOverflow class="table-wrap">
      <table>
        <thead><tr><th>{t('energy.date')}</th><th class="num">{t('energy.eaten')}</th><th class="num">{t('energy.target')}</th><th class="num">{t('energy.tdee')}</th></tr></thead>
        <tbody>
          {#each [...days].reverse() as d}
            <tr><td>{fmtDate(d.date)}</td><td class="num">{num(d.intakeKcal)}</td><td class="num">{num(d.targetKcal)}</td><td class="num">{num(d.tdeeKcal)}</td></tr>
          {/each}
        </tbody>
      </table>
    </div>
  {:else}
    <svg {width} {height} role="img" aria-label={t('energy.dailyCaloriesEatenCompared')} onpointermove={onMove} onpointerleave={() => (hover = null)}>
      {#each yTicks as v}
        <line x1={m.l} x2={m.l + innerW} y1={y(v)} y2={y(v)} stroke="var(--grid)" />
        <text x={m.l - 6} y={y(v) + 4} text-anchor="end" class="tick">{num(v)}</text>
      {/each}
      {#if hover !== null}
        <rect x={m.l + slot * hover} y={m.t} width={slot} height={height - m.t - m.b} fill="var(--surface-2)" />
      {/if}
      {#each days as d, i}
        {#if d.intakeKcal != null}
          <path d={barPath(m.l + slot * i + 1, y(d.intakeKcal), Math.max(1, slot - 2), height - m.b)} fill="var(--series-1)" />
        {/if}
        {#if i % labelEvery === 0}
          <text x={cx(i)} y={height - 8} text-anchor="middle" class="tick">{fmtDate(d.date)}</text>
        {/if}
      {/each}
      <line x1={m.l} x2={m.l + innerW} y1={height - m.b} y2={height - m.b} stroke="var(--axis)" />
      <path d={tdeePath} fill="none" stroke="var(--series-3)" stroke-width="2" stroke-linejoin="round" />
      <path stroke-dasharray="6 3" d={targetPath} fill="none" stroke="var(--series-2)" stroke-width="2" stroke-linejoin="round" />
      {#if lastTarget != null}<text x={m.l + innerW + 6} y={y(lastTarget) + 4} class="direct">{t('energy.target')}</text>{/if}
      {#if lastTdee != null}<text x={m.l + innerW + 6} y={y(lastTdee) + (lastTarget != null && Math.abs(y(lastTdee) - y(lastTarget)) < 12 ? -8 : 4)} class="direct">{t('energy.tdee')}</text>{/if}
    </svg>
    {#if hover !== null}
      {@const d = days[hover]}
      <div class="tooltip" style:left={`${Math.min(cx(hover) + 12, width - 170)}px`}>
        <div class="strong">{fmtDate(d.date)}</div>
        <div>{t('energy.chart.eatenKcal', { value: num(d.intakeKcal) })}</div>
        <div>{t('energy.chart.targetKcal', { value: num(d.targetKcal) })}</div>
        <div>{t('energy.chart.tdeeKcal', { value: num(d.tdeeKcal) })}</div>
      </div>
    {/if}
  {/if}
</div>

<style>
  .chart { position: relative; width: 100%; }
  svg { display: block; touch-action: pan-y; }
  .tick, .direct { font-size: 11px; fill: var(--text-secondary); font-variant-numeric: tabular-nums; }
  .legend { display: flex; flex-wrap: wrap; gap: 6px 16px; color: var(--text-secondary); }
  .legend span { display: inline-flex; align-items: center; gap: 6px; }
  .sw { width: 12px; height: 12px; border-radius: 3px; display: inline-block; }
  .ln { width: 16px; border-top: 2px solid; display: inline-block; }
  .ln.target { border-top-style: dashed; }
  .tooltip { position: absolute; top: 40px; pointer-events: none; background: var(--surface-1); border: 1px solid var(--border); border-radius: 8px; padding: 6px 10px; font-size: 0.8rem; box-shadow: 0 2px 8px rgba(0,0,0,.12); }
  .strong { font-weight: 600; }
  .table-wrap { max-height: 300px; overflow: auto; margin-top: 8px; }
  button.small { padding: 4px 10px; font-size: 0.8rem; }
</style>
