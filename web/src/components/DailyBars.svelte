<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- A small bar chart of one number per day (weeks for long periods), with an optional dashed
     target per bar, hover/focus tooltips and a table view. Days without data show no bar. -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';

  type Bar = { label: string; value: number | null; target?: number | null };
  let { title, bars, format }: { title: string; bars: Bar[]; format: (v: number) => string } = $props();

  const W = 640, H = 140, PAD = 4;
  const max = $derived(Math.max(1, ...bars.flatMap((b) => [b.value ?? 0, b.target ?? 0])));
  const step = $derived(W / Math.max(1, bars.length));
  const barW = $derived(Math.max(1, Math.min(18, step - 2)));
  const y = (v: number) => H - PAD - (v / max) * (H - 2 * PAD);
  let hover = $state<number | null>(null);
  let open = $state(false);
  const hasTarget = $derived(bars.some((b) => b.target));
  const shown = $derived(bars.filter((b) => b.value != null));
  const avg = $derived(shown.length ? shown.reduce((a, b) => a + b.value!, 0) / shown.length : null);
</script>

<figure class="bars">
  <figcaption class="small muted">{avg != null ? t('period.chartCaption', { title, avg: format(avg) }) : title}</figcaption>
  <div class="plot">
    <svg viewBox={`0 0 ${W} ${H}`} preserveAspectRatio="none" role="img" aria-label={title}>
      <line x1="0" x2={W} y1={H - PAD} y2={H - PAD} class="axis" />
      {#each bars as b, i (i)}
        {@const x = i * step + (step - barW) / 2}
        {#if b.value != null && b.value > 0}
          <rect {x} y={y(b.value)} width={barW} height={Math.max(0, H - PAD - y(b.value))} rx={Math.min(4, barW / 2)} class:on={hover === i} />
        {/if}
        {#if b.target}<line x1={x - 1} x2={x + barW + 1} y1={y(b.target)} y2={y(b.target)} class="target" />{/if}
        <!-- svelte-ignore a11y_no_static_element_interactions -->
        <rect x={i * step} y="0" width={step} height={H} class="hit" onmouseenter={() => (hover = i)} onmouseleave={() => (hover = null)} />
      {/each}
    </svg>
    {#if hover != null}
      {@const b = bars[hover]}
      <div class="tip small" style:left={`${((hover + 0.5) / bars.length) * 100}%`}>
        <strong>{b.label}</strong><br />{b.value != null ? format(b.value) : t('period.noData')}{#if b.target} · {t('period.targetValue', { v: format(b.target) })}{/if}
      </div>
    {/if}
  </div>
  <details class="small" bind:open>
    <summary>{t('period.showTable')}<span class="sr-only"> · {title}</span></summary>
    {#if open}
      <table aria-label={title}>
        <thead class="sr-only"><tr><th scope="col">{t('period.choose')}</th><th scope="col">{title}</th>{#if hasTarget}<th scope="col">{t('energy.target')}</th>{/if}</tr></thead>
        <tbody>
          {#each bars as b, i (i)}<tr><th scope="row">{b.label}</th><td class="num">{b.value != null ? format(b.value) : '—'}</td>{#if hasTarget}<td class="num muted">{b.target ? format(b.target) : ''}</td>{/if}</tr>{/each}
        </tbody>
      </table>
    {/if}
  </details>
</figure>

<style>
  .bars { margin: 0; display: grid; gap: 4px; min-width: 0; }
  .plot { position: relative; }
  svg { width: 100%; height: 140px; display: block; }
  rect { fill: var(--series-1); }
  rect.on { fill: var(--accent-text); }
  rect.hit { fill: transparent; }
  .axis { stroke: var(--axis); stroke-width: 1; vector-effect: non-scaling-stroke; }
  .target { stroke: var(--text-secondary); stroke-width: 2; stroke-dasharray: 3 2; vector-effect: non-scaling-stroke; }
  .tip { position: absolute; top: 0; transform: translateX(-50%); background: var(--surface-1); border: 1px solid var(--border); border-radius: 6px; padding: 4px 8px; pointer-events: none; white-space: nowrap; box-shadow: 0 2px 6px rgba(0, 0, 0, 0.12); }
  table { width: 100%; max-width: 360px; }
  tbody th { font-weight: inherit; }
  .num { text-align: right; font-variant-numeric: tabular-nums; }
</style>
