<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Sleep over many nights: time asleep per night split by stage (deep at the bottom), and when each
     night started and ended. Both share one hover; clicking a night opens it. -->
<script lang="ts">
  import { focusOverflow } from '../lib/focus';
  import Trans from './Trans.svelte';
  import { chartDate } from '../lib/trends';
  import { t } from '../lib/i18n.svelte';
  import { barPath, linear } from '../lib/chart';
  import { num, duration } from '../lib/format';
  import { clockFromNoon, minutesFromNoon, scoreLabel, STAGE_ROWS, type Night, type SleepScore, type StageKey } from '../lib/sleep';

  let { nights, pivot, tz, onopen, scores = new Map() }: { nights: Night[]; pivot: number; tz: string; onopen?: (n: Night) => void; scores?: Map<string, SleepScore> } = $props();

  const patternId = $props.id();
  // Use the same fills for the column segments and their legend swatches.
  const patterns = { deep: '', light: 'M0 3H6', asleep: 'M3 0V6', rem: 'M0 6L6 0', awake: 'M0 0L6 6', none: 'M0 3H6M3 0V6' };
  const paint = (key: keyof typeof patterns) => `url(#${patternId}-${key})`;
  let width = $state(800);
  let showTable = $state(false);
  const m = { l: 66, r: 30, t: 12, b: 26 }; // room for "10:00 PM" on the clock axis
  const H1 = 240, H2 = 180;
  const innerW = $derived(Math.max(100, width - m.l - m.r));
  const n = $derived(Math.max(1, nights.length));
  const slot = $derived(innerW / n);
  const barW = $derived(Math.max(2, Math.min(28, slot * 0.7)));
  const cx = (i: number) => m.l + slot * i + slot / 2;
  const labelEvery = $derived(Math.ceil(n / Math.max(2, Math.floor(innerW / 64))));
  const fmtDate = $derived(chartDate());

  // ---- time asleep, stacked by stage ----
  // Bottom to top. Nights without stages are one neutral bar ("asleep, no stages").
  const STACK: StageKey[] = ['deep', 'light', 'asleep', 'rem', 'awake'];
  const label = (k: StageKey) => STAGE_ROWS.find((r) => r.key === k)!.label;
  const hasStages = (x: Night) => Object.values(x.minutes).some((v) => (v ?? 0) > 0);
  const segs = (x: Night): { key: StageKey | 'none'; min: number }[] =>
    hasStages(x) ? STACK.filter((k) => (x.minutes[k] ?? 0) > 0).map((k) => ({ key: k, min: x.minutes[k]! })) : [{ key: 'none', min: x.asleepMin }];
  const total = (x: Night) => segs(x).reduce((a, s) => a + s.min, 0);
  const yMax1 = $derived(Math.max(9 * 60, ...nights.map(total)) * 1.05);
  const y1 = $derived(linear(0, yMax1, H1 - m.b, m.t));
  const hourTicks = $derived(Array.from({ length: Math.floor(yMax1 / 60 / 2) + 1 }, (_, i) => i * 120).filter((v) => v <= yMax1));
  const presentKeys = $derived(STACK.filter((k) => nights.some((x) => (x.minutes[k] ?? 0) > 0)));
  const anyUnstaged = $derived(nights.some((x) => !hasStages(x)));

  // ---- schedule: bedtime to waking, on a clock running down the chart ----
  // Measured from a time opposite the usual middle of the night, so late sleepers' nights don't wrap.
  const beds = $derived(nights.map((x) => minutesFromNoon(x.start, tz, pivot)));
  const wakes = $derived(nights.map((x) => minutesFromNoon(x.end, tz, pivot)));
  const lo = $derived(Math.max(0, Math.floor((Math.min(...beds) - 30) / 60) * 60));
  const hi = $derived(Math.min(1440, Math.max(lo + 360, Math.ceil((Math.max(...wakes) + 30) / 60) * 60)));
  const y2 = $derived(linear(lo, hi, m.t, H2 - m.b));
  const clockTicks = $derived(Array.from({ length: Math.floor((hi - lo) / 120) + 1 }, (_, i) => lo + i * 120));

  let hover = $state<number | null>(null);
  function onMove(e: PointerEvent) {
    const rect = (e.currentTarget as SVGSVGElement).getBoundingClientRect();
    const i = Math.floor((e.clientX - rect.left - m.l) / slot);
    hover = i >= 0 && i < nights.length ? i : null;
  }
  function onClick(e: MouseEvent) {
    const rect = (e.currentTarget as SVGSVGElement).getBoundingClientRect();
    const i = Math.floor((e.clientX - rect.left - m.l) / slot);
    if (i >= 0 && i < nights.length) onopen?.(nights[i]);
  }
  const tipLeft = (i: number) => `${Math.min(Math.max(cx(i) + 14, 0), width - 200)}px`;
</script>

<div class="trends" bind:clientWidth={width}>
  <svg width="0" height="0" aria-hidden="true" style="position:absolute">
    <defs>
      {#each Object.entries(patterns) as [key, d]}
        <pattern id={`${patternId}-${key}`} width="6" height="6" patternUnits="userSpaceOnUse">
          <rect width="6" height="6" class="st-{key}" />
          {#if d}<path {d} stroke="var(--surface-1)" stroke-width="1.3" />{/if}
        </pattern>
      {/each}
    </defs>
  </svg>
  <div class="spread top">
    <div class="legend small" aria-label={t('sleep.legend')}>
      {#each presentKeys as k (k)}<span><svg class="sw" aria-hidden="true"><rect width="12" height="12" fill={paint(k)} /></svg>{label(k)}</span>{/each}
      {#if anyUnstaged}<span><svg class="sw" aria-hidden="true"><rect width="12" height="12" fill={paint('none')} /></svg>{t('sleep.trends.unstaged')}</span>{/if}
    </div>
    <button class="small" onclick={() => (showTable = !showTable)}>{showTable ? t('sleep.trends.showCharts') : t('sleep.trends.showTable')}</button>
  </div>

  {#if showTable}
    <div use:focusOverflow class="table-wrap">
      <table>
        <thead><tr><th>{t('sleep.nightWokeUp')}</th><th class="num">{t('sleep.bedtime')}</th><th class="num">{t('sleep.woke')}</th><th class="num">{t('sleep.score')}</th><th class="num">{t('sleep.asleep')}</th><th class="num">{t('sleep.bed')}</th>
          {#each presentKeys as k (k)}<th class="num">{label(k)}</th>{/each}</tr></thead>
        <tbody>
          {#each [...nights].reverse() as x, index (x.date)}
            {@const i = nights.length - 1 - index}
            <tr>
              <td>{#if onopen}<button class="entry" onclick={() => onopen(x)}>{fmtDate(x.date)}</button>{:else}{fmtDate(x.date)}{/if}{x.periods.length > 1 ? ` (${t('sleep.extraNaps', { count: x.periods.length - 1 })})` : ''}</td>
              <td class="num">{clockFromNoon(beds[i], pivot)}</td><td class="num">{clockFromNoon(wakes[i], pivot)}</td>
              <td class="num">{num(scores.get(x.date)?.score)}</td>
              <td class="num">{duration(Math.round(x.asleepMin))}</td><td class="num">{duration(Math.round(x.inBedMin))}</td>
              {#each presentKeys as k (k)}<td class="num">{x.minutes[k] ? duration(Math.round(x.minutes[k]!)) : '—'}</td>{/each}
            </tr>
          {/each}
        </tbody>
      </table>
    </div>
  {:else}
    <h2>{t('sleep.timeBedStage')}</h2>
    <!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_noninteractive_element_interactions (keyboard and screen readers: the table view opens each night) -->
    <svg {width} height={H1} role="img" aria-label={t('sleep.trends.chartLabel', { count: nights.length })}
      onpointermove={onMove} onpointerleave={() => (hover = null)} onclick={onClick} style:cursor={onopen && hover !== null ? 'pointer' : undefined}>
      {#each hourTicks as v (v)}
        <line x1={m.l} x2={m.l + innerW} y1={y1(v)} y2={y1(v)} stroke="var(--grid)" />
        <text x={m.l - 6} y={y1(v) + 4} text-anchor="end" class="tick">{t('time.hours', { h: v / 60 })}</text>
      {/each}
      {#if hover !== null}<rect x={m.l + slot * hover} y={m.t} width={slot} height={H1 - m.t - m.b} fill="var(--surface-2)" />{/if}
      <line x1={m.l} x2={m.l + innerW} y1={y1(7 * 60)} y2={y1(7 * 60)} stroke="var(--text-secondary)" stroke-dasharray="4 4" />
      <text x={m.l + innerW + 4} y={y1(7 * 60) + 4} class="tick">{t('time.hours', { h: 7 })}</text>
      {#each nights as x, i (x.date)}
        {@const parts = segs(x)}
        {@const left = cx(i) - barW / 2}
        {#each parts as s, j (s.key)}
          {@const below = parts.slice(0, j).reduce((a, p) => a + p.min, 0)}
          {@const top = y1(below + s.min)}
          {@const base = y1(below)}
          {#if j === parts.length - 1}
            <path d={barPath(left, top, barW, base - (j ? 1 : 0))} fill={paint(s.key)} />
          {:else}
            <rect x={left} y={top + 1} width={barW} height={Math.max(0, base - top - (j ? 2 : 1))} fill={paint(s.key)} />
          {/if}
        {/each}
        {#if i % labelEvery === 0}<text x={cx(i)} y={H1 - 8} text-anchor="middle" class="tick">{fmtDate(x.date)}</text>{/if}
      {/each}
      <line x1={m.l} x2={m.l + innerW} y1={H1 - m.b} y2={H1 - m.b} stroke="var(--axis)" />
    </svg>

    <h2>{t('sleep.bedtimeWaking')}</h2>
    <!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_noninteractive_element_interactions (keyboard and screen readers: the table view opens each night) -->
    <svg {width} height={H2} role="img" aria-label={t('sleep.whenEachNightsSleep')}
      onpointermove={onMove} onpointerleave={() => (hover = null)} onclick={onClick} style:cursor={onopen && hover !== null ? 'pointer' : undefined}>
      {#each clockTicks as v (v)}
        <line x1={m.l} x2={m.l + innerW} y1={y2(v)} y2={y2(v)} stroke="var(--grid)" />
        <text x={m.l - 6} y={y2(v) + 4} text-anchor="end" class="tick">{clockFromNoon(v, pivot)}</text>
      {/each}
      {#if hover !== null}<rect x={m.l + slot * hover} y={m.t} width={slot} height={H2 - m.t - m.b} fill="var(--surface-2)" />{/if}
      {#each nights as x, i (x.date)}
        {@const a = Math.max(lo, beds[i])}
        {@const b = Math.min(hi, wakes[i] < beds[i] ? hi : wakes[i])}
        <rect x={cx(i) - barW / 2} y={y2(a)} width={barW} height={Math.max(2, y2(b) - y2(a))} rx={Math.min(4, barW / 2)} class="sched" />
        {#if i % labelEvery === 0}<text x={cx(i)} y={H2 - 8} text-anchor="middle" class="tick">{fmtDate(x.date)}</text>{/if}
      {/each}
    </svg>

    {#if hover !== null}
      {@const x = nights[hover]}
      <div class="tooltip" style:left={tipLeft(hover)}>
        <div class="strong">{fmtDate(x.date)}</div>
        <div>{clockFromNoon(beds[hover], pivot)}–{clockFromNoon(wakes[hover], pivot)}{x.periods.length > 1 ? ` · ${t('sleep.extraNaps', { count: x.periods.length - 1 })}` : ''}</div>
        <div>{t('sleep.trends.asleepInBed', { asleep: duration(Math.round(x.asleepMin)), inBed: duration(Math.round(x.inBedMin)) })}</div>
        {#if scores.get(x.date)}{@const sc = scores.get(x.date)!}<div><Trans key="sleep.trends.score" values={{ score: sc.score, rating: scoreLabel(sc.score) }}>{#snippet strong(s: string)}<strong>{s}</strong>{/snippet}</Trans></div>{/if}
        {#each STACK.filter((k) => x.minutes[k]) as k (k)}<div><svg class="sw" aria-hidden="true"><rect width="12" height="12" fill={paint(k)} /></svg> {label(k)} {duration(Math.round(x.minutes[k]!))}</div>{/each}
        {#if onopen}<div class="muted">{t('sleep.clickOpen')}</div>{/if}
      </div>
    {/if}
  {/if}
</div>

<style>
  .trends { position: relative; width: 100%; }
  .st-awake { fill: var(--zone-1); }
  .st-rem { fill: var(--zone-2); }
  .st-light, .st-asleep, .sched { fill: var(--zone-3); }
  .st-deep { fill: var(--zone-5); }
  .st-none { fill: var(--hr-line); }
  h2 { font-size: 0.85rem; margin: 14px 0 4px; color: var(--text-secondary); font-weight: 600; text-transform: uppercase; letter-spacing: 0.04em; }
  svg { display: block; touch-action: pan-y; }
  .tick { font-size: 11px; fill: var(--text-secondary); font-variant-numeric: tabular-nums; }
  .top { align-items: start; gap: 12px; }
  .legend { display: flex; flex-wrap: wrap; gap: 6px 16px; color: var(--text-secondary); }
  .legend span { display: inline-flex; align-items: center; gap: 6px; }
  .sw { width: 12px; height: 12px; border-radius: 3px; display: inline-block; vertical-align: -1px; }
  .tooltip { position: absolute; top: 48px; pointer-events: none; background: var(--surface-1); border: 1px solid var(--border); border-radius: 8px; padding: 6px 10px; font-size: 0.8rem; box-shadow: 0 2px 8px rgba(0,0,0,.12); min-width: 170px; }
  .strong { font-weight: 600; }
  .table-wrap { max-height: 420px; overflow: auto; margin-top: 8px; }
  button.small { padding: 4px 10px; font-size: 0.8rem; white-space: nowrap; }
  .entry { border: 0; background: none; padding: 0; color: var(--accent-text); font: inherit; cursor: pointer; }
</style>
