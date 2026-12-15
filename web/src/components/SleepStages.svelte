<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Hypnogram: one row per stage (awake on top, deep at the bottom), over the night's hours.
     Position says the stage; one blue ramp (deeper = stronger) backs it up, so it reads without colour. -->
<script lang="ts">
  import ChartValues from './ChartValues.svelte';
  import { t } from '../lib/i18n.svelte';
  import { duration, time } from '../lib/format';
  import { STAGE_ROWS, type SleepSummary } from '../lib/sleep';

  let { summary, start, end, tz }: { summary: SleepSummary; start: string; end: string; tz: string } = $props();

  // Drawn at its real width, so text stays at its normal size however wide the card is.
  let width = $state(600);
  const W = $derived(Math.max(280, width));
  const LABEL = 52, ROW = 18, GAP = 4, AXIS = 18, RIGHT = 18;
  const rows = $derived(STAGE_ROWS.filter((r) => summary.minutes[r.key]));
  const t0 = $derived(Date.parse(start));
  const t1 = $derived(Date.parse(end));
  const x = (t: number) => LABEL + ((t - t0) / Math.max(1, t1 - t0)) * (W - LABEL - RIGHT);
  const y = (key: string) => rows.findIndex((r) => r.key === key) * (ROW + GAP);
  const height = $derived(rows.length * (ROW + GAP) + AXIS);
  // Whole hours inside the night, thinned so labels don't collide.
  const ticks = $derived.by(() => {
    const out: number[] = [];
    const hour = 3_600_000;
    // About one label per 70px.
    const every = Math.max(1, Math.ceil(((t1 - t0) / hour) / Math.max(1, (W - LABEL - RIGHT) / 70)));
    for (let t = Math.ceil(t0 / hour) * hour; t <= t1; t += hour * every) out.push(t);
    return out;
  });
  const iso = (t: number) => new Date(t).toISOString();
</script>

{#if rows.length}
  <figure class="hypno" bind:clientWidth={width}>
    <svg viewBox={`0 0 ${W} ${height}`} role="img" aria-label={t('sleep.sleepStagesThroughNight')}>
      {#each rows as r, i}
        <text class="lbl" x={LABEL - 8} y={i * (ROW + GAP) + ROW / 2} text-anchor="end" dominant-baseline="central">{r.label}</text>
        <line class="lane" x1={LABEL} x2={W - RIGHT} y1={i * (ROW + GAP) + ROW / 2} y2={i * (ROW + GAP) + ROW / 2} />
      {/each}
      {#each ticks as t}
        <line class="tick" x1={x(t)} x2={x(t)} y1={0} y2={rows.length * (ROW + GAP) - GAP} />
        <text class="axis" x={x(t)} y={height - 4} text-anchor="middle">{time(iso(t), tz)}</text>
      {/each}
      {#each summary.segments as s}
        <!-- 1px inset on each side keeps a surface gap between back-to-back segments on a row. -->
        <rect class={`seg ${s.key}`} x={x(s.start) + 1} y={y(s.key)} width={Math.max(1, x(s.end) - x(s.start) - 2)} height={ROW} rx="4">
          <title>{STAGE_ROWS.find((r) => r.key === s.key)?.label} · {time(iso(s.start), tz)}–{time(iso(s.end), tz)} · {duration(Math.round((s.end - s.start) / 60_000))}</title>
        </rect>
      {/each}
    </svg>
    <ChartValues count={summary.segments.length} label={t('sleep.stages')}>
      {#snippet children(i)}
        {@const s = summary.segments[i]}
        {STAGE_ROWS.find((r) => r.key === s.key)?.label} · {time(iso(s.start), tz)}–{time(iso(s.end), tz)} · {duration(Math.round((s.end - s.start) / 60_000))}
      {/snippet}
    </ChartValues>
  </figure>
{/if}

<style>
  .hypno {
    margin: 0;
    --stage-awake: #84b9f3; --stage-rem: #519ced; --stage-light: #2370cd; --stage-asleep: #2370cd; --stage-deep: #0e3d7e;
  }
  @media (prefers-color-scheme: dark) {
    .hypno { --stage-awake: #1757ac; --stage-rem: #2370cd; --stage-light: #338ced; --stage-asleep: #338ced; --stage-deep: #84b9f3; }
  }
  svg { width: 100%; height: auto; display: block; }
  .lbl, .axis { fill: var(--text-secondary); font-size: 11px; }
  .lane { stroke: var(--border); stroke-width: 1; }
  .tick { stroke: var(--border); stroke-width: 1; stroke-dasharray: 2 3; }
  .seg { cursor: default; }
  .seg:hover { stroke: var(--text-primary); stroke-width: 1.5; }
  .awake { fill: var(--stage-awake); } .rem { fill: var(--stage-rem); } .light { fill: var(--stage-light); }
  .asleep { fill: var(--stage-asleep); } .deep { fill: var(--stage-deep); }
</style>
