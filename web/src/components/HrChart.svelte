<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!--
  One continuous heart-rate line. Sleep and workouts are bands on the same timeline;
  inside workouts the line is coloured by HR zone. Long ranges show min–max with the average.
-->
<script lang="ts">
  import ChartValues from './ChartValues.svelte';
  import { intlLocale, t as tr, t } from '../lib/i18n.svelte';
  import { num, dateTime, exerciseLabel, time } from '../lib/format';
  import { linear, linePath, sampleLine, nearestIndex, niceTicks, timeTicks } from '../lib/chart';
  import type { HrTimelineResponse, TimelineSleep } from '../lib/types';

  let { data, tz, onworkout, onsleep }: {
    data: HrTimelineResponse; tz: string; onworkout?: (id: string) => void; onsleep?: (s: TimelineSleep) => void;
  } = $props();

  let width = $state(800);
  const height = 300;
  const m = { l: 40, r: 64, t: 26, b: 28 };

  const from = $derived(Date.parse(data.from));
  const to = $derived(Date.parse(data.to));
  const innerW = $derived(Math.max(100, width - m.l - m.r));
  const x = $derived(linear(from, to, m.l, m.l + innerW));
  const yMax = $derived(Math.max(170, Math.ceil(((data.stats.peak ?? 160) + 8) / 10) * 10));
  const y = $derived(linear(35, yMax, height - m.b, m.t));
  const yTicks = $derived(niceTicks(40, yMax, 5));
  const xTicks = $derived(timeTicks(from, to, innerW, tz));

  const points = $derived(data.points.map((p) => ({ ...p, t: Date.parse(p.time) })));
  const buckets = $derived((data.buckets ?? []).map((b) => ({ ...b, t: Date.parse(b.start) })));
  const sessionsById = $derived(new Map(data.sessions.map((s) => [s.id, s])));
  /** Watches often read heart rate only every 5–10 minutes outside workouts, so a line breaks only after 15. */
  const GAP = 15 * 60_000;

  type Point = (typeof points)[number];
  const gap = (a: Point, b: Point) => b.t - a.t > GAP;
  const drawn = $derived.by(() => {
    const scale = x;
    return sampleLine(points, p => scale(p.t), p => p.bpm,
      (a, b) => gap(a, b) || a.sessionId !== b.sessionId || (b.sessionId != null && a.zone !== b.zone));
  });
  const basePath = $derived(linePath(drawn, p => x(p.t), p => y(p.bpm), gap));

  /** Readings with no neighbour within [GAP]: a line can't show them, so they get a dot. */
  const lone = $derived(drawn.filter((p, i) =>
    (i === 0 || p.t - drawn[i - 1].t > GAP) && (i === drawn.length - 1 || drawn[i + 1].t - p.t > GAP)));

  /** Workout segments, one path per zone. */
  const zonePaths = $derived.by(() => {
    const paths = ['', '', '', '', '', ''];
    for (let i = 1; i < drawn.length; i++) {
      const a = drawn[i - 1], b = drawn[i];
      if (!b.sessionId || a.sessionId !== b.sessionId || b.t - a.t > GAP || b.zone === 0) continue;
      paths[b.zone] += `M${x(a.t).toFixed(1)},${y(a.bpm).toFixed(1)}L${x(b.t).toFixed(1)},${y(b.bpm).toFixed(1)}`;
    }
    return paths;
  });

  const bucketArea = $derived.by(() => {
    if (!buckets.length) return { area: '', avg: '' };
    const w = (data.bucketMinutes ?? 5) * 60_000;
    const scale = x;
    const px = (b: (typeof buckets)[number]) => scale(b.t + w / 2);
    const edge = (key: 'max' | 'min' | 'avg') => sampleLine(buckets, px, b => b[key])
      .map(b => `${px(b).toFixed(1)},${y(b[key]).toFixed(1)}`);
    return {
      area: `M${edge('max').join('L')}L${edge('min').reverse().join('L')}Z`,
      avg: 'M' + edge('avg').join('L'),
    };
  });

  const sleepBands = $derived(data.sleeps.map((s) => ({ x0: x(Math.max(from, Date.parse(s.start))), x1: x(Math.min(to, Date.parse(s.end))), s })));
  const workoutBands = $derived(data.sessions.map((s) => ({ x0: x(Math.max(from, Date.parse(s.start))), x1: x(Math.min(to, Date.parse(s.end))), s })));

  // ---- hover ----
  let hover = $state<{ px: number; py: number; lines: string[] } | null>(null);

  /** The workout (or else sleep) under a point in time, for clicks and the pointer. */
  function bandAt(t: number) {
    const px = x(t);
    const w = workoutBands.find(b => b.x0 <= px && px <= b.x1)?.s;
    if (w) return { workout: w };
    const s = sleepBands.find(b => b.x0 <= px && px <= b.x1)?.s;
    return s ? { sleep: s } : null;
  }
  let overBand = $state(false);
  function timeAt(e: MouseEvent) {
    const rect = (e.currentTarget as SVGSVGElement).getBoundingClientRect();
    return from + ((e.clientX - rect.left - m.l) / innerW) * (to - from);
  }
  function onClick(e: MouseEvent) {
    const b = bandAt(timeAt(e));
    if (b?.workout && onworkout) onworkout(b.workout.id);
    else if (b?.sleep && onsleep) onsleep(b.sleep);
  }

  function onMove(e: PointerEvent) {
    const hit = bandAt(timeAt(e));
    overBand = !!((hit?.workout && onworkout) || (hit?.sleep && onsleep));
    const rect = (e.currentTarget as SVGSVGElement).getBoundingClientRect();
    const px = e.clientX - rect.left;
    if (px < m.l || px > m.l + innerW) { hover = null; return; }
    const t = from + ((px - m.l) / innerW) * (to - from);
    if (points.length) {
      const p = points[nearestIndex(points, (p) => p.t, t)];
      const s = p.sessionId ? sessionsById.get(p.sessionId) : undefined;
      hover = {
        px: x(p.t), py: y(p.bpm),
        lines: [
          `${new Date(p.t).toLocaleDateString(intlLocale(), { month: 'short', day: 'numeric', timeZone: tz })} ${time(p.time, tz)}`,
          tr('heart.chart.bpm', { value: p.bpm }),
          ...(s ? [p.zone ? tr('heart.chart.zone', { name: exerciseLabel(s.type), n: p.zone }) : exerciseLabel(s.type)] : []),
          ...(overBand ? [tr('heart.chart.clickToOpen')] : []),
        ],
      };
    } else if (buckets.length) {
      const b = buckets[nearestIndex(buckets, (b) => b.t, t)];
      hover = {
        px: x(b.t), py: y(b.avg),
        lines: [
          new Date(b.t).toLocaleString(intlLocale(), { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit', timeZone: tz }),
          tr('heart.chart.avg', { value: b.avg }), tr('heart.chart.range', { min: b.min, max: b.max }),
        ],
      };
    }
  }

  const summary = $derived(
    tr('heart.chart.summary', { from: new Date(from).toLocaleDateString(intlLocale()), to: new Date(to).toLocaleDateString(intlLocale()), avg: data.stats.average ?? tr('heart.chart.unknown'), peak: data.stats.peak ?? tr('heart.chart.unknown'), workouts: data.sessions.length, sleeps: data.sleeps.length }),
  );
</script>

<div class="chart" bind:clientWidth={width}>
  <!-- Clicking a band is a shortcut: the same workouts and nights are buttons in the lists below the chart. -->
  <!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_noninteractive_element_interactions -->
  <svg {width} {height} role="img" aria-label={summary} onpointermove={onMove} onpointerleave={() => (hover = null)} onclick={onClick} style:cursor={overBand ? 'pointer' : undefined}>
    <!-- bands -->
    {#each sleepBands as b}
      <rect x={b.x0} y={m.t} width={Math.max(0, b.x1 - b.x0)} height={height - m.t - m.b} fill="var(--sleep-wash)" stroke="var(--text-secondary)" stroke-dasharray="4 3" />
      {#if b.x1 - b.x0 > 90}
        <text x={b.x0 + 4} y={m.t + 12} class="band-label">{tr('heart.chart.sleepBand', { from: time(b.s.start, tz), to: time(b.s.end, tz) })}</text>
      {/if}
    {/each}
    {#each workoutBands as b}
      <rect x={b.x0} y={m.t} width={Math.max(1, b.x1 - b.x0)} height={height - m.t - m.b} fill="var(--workout-wash)" stroke="var(--text-secondary)" />
      {#if b.x1 - b.x0 > 46}
        <text x={b.x0 + 3} y={m.t - 6} class="band-label">{exerciseLabel(b.s.type)}</text>
      {/if}
    {/each}

    <!-- grid & axes -->
    {#each yTicks as v}
      <line x1={m.l} x2={m.l + innerW} y1={y(v)} y2={y(v)} stroke="var(--grid)" />
      <text x={m.l - 6} y={y(v) + 4} text-anchor="end" class="tick">{num(v)}</text>
    {/each}
    <line x1={m.l} x2={m.l + innerW} y1={height - m.b} y2={height - m.b} stroke="var(--axis)" />
    {#each xTicks as tk}
      <text x={x(tk.t)} y={height - 8} text-anchor="middle" class="tick" class:major={tk.major}>{tk.label}</text>
    {/each}

    <!-- data -->
    {#if buckets.length}
      <path d={bucketArea.area} fill="var(--hr-line)" opacity="0.25" />
      <path d={bucketArea.avg} fill="none" stroke="var(--hr-line)" stroke-width="2" stroke-linejoin="round" />
    {:else}
      <path d={basePath} fill="none" stroke="var(--hr-line)" stroke-width="1.5" stroke-linejoin="round" />
      {#each lone as p}
        <circle cx={x(p.t)} cy={y(p.bpm)} r="2" fill="var(--hr-line)" />
      {/each}
      {#each zonePaths as d, zone}
        {#if zone > 0 && d}
          <path {d} fill="none" stroke={`var(--zone-${zone})`} stroke-width="2.5" stroke-linecap="round" />
        {/if}
      {/each}
    {/if}

    {#if data.stats.restingAvg}
      <line x1={m.l} x2={m.l + innerW} y1={y(data.stats.restingAvg)} y2={y(data.stats.restingAvg)}
        stroke="var(--series-3)" stroke-width="2" stroke-dasharray="5 4" />
      <text x={m.l + innerW + 6} y={y(data.stats.restingAvg) + 4} class="direct">{tr('heart.chart.restingLine', { value: data.stats.restingAvg })}</text>
    {/if}

    {#each data.elevated as ev}
      <circle cx={x(Date.parse(ev.time))} cy={y(ev.bpm)} r="5" fill="var(--status-warning)" stroke="var(--text-primary)" stroke-width="2" />
    {/each}

    {#if hover}
      <line x1={hover.px} x2={hover.px} y1={m.t} y2={height - m.b} stroke="var(--text-secondary)" stroke-width="1" />
      <circle cx={hover.px} cy={hover.py} r="4" fill="var(--text-primary)" stroke="var(--surface-1)" stroke-width="2" />
    {/if}
  </svg>

  {#if hover}
    <div class="tooltip" style:left={`${Math.min(hover.px + 12, width - 170)}px`} style:top={`${Math.max(0, hover.py - 60)}px`}>
      {#each hover.lines as line, i}<div class:strong={i === 1}>{line}</div>{/each}
    </div>
  {/if}

  <div class="legend small">
    <span><i class="sw sleep" style:background="var(--sleep-wash)"></i>{tr('heart.chart.sleep')}</span>
    <span><i class="sw" style:background="var(--workout-wash)"></i>{tr('heart.chart.workout')}</span>
    <span><i class="dot" style:background="var(--status-warning)"></i>{tr('heart.chart.elevated')}</span>
    <span><i class="dash"></i>{tr('heart.chart.resting')}</span>
  </div>
  <div class="legend small">
    {#each data.zones as z}
      <span><i class="sw" style:background={`var(--zone-${z.number})`}></i>{z.number === 5 ? tr('heart.chart.zoneTop', { n: z.number, from: z.minBpm }) : tr('heart.chart.zoneRange', { n: z.number, from: z.minBpm, to: z.maxBpm })}</span>
    {/each}
  </div>
  <ChartValues count={points.length || buckets.length} label={tr('heart.heartRate')}>
    {#snippet children(i)}
      {#if points.length}
        {@const p = points[i]}
        {@const session = p.sessionId ? sessionsById.get(p.sessionId) : undefined}
        {dateTime(p.time, tz)} · {tr('heart.chart.bpm', { value: p.bpm })}
        {#if session} · {p.zone ? tr('heart.chart.zone', { name: exerciseLabel(session.type), n: p.zone }) : exerciseLabel(session.type)}{/if}
      {:else}
        {@const b = buckets[i]}
        {dateTime(b.start, tz)} · {tr('heart.chart.avg', { value: b.avg })} · {tr('heart.chart.range', { min: b.min, max: b.max })}
      {/if}
    {/snippet}
  </ChartValues>
  <ChartValues count={data.elevated.length} label={tr('heart.chart.elevated')}>
    {#snippet children(i)}
      {dateTime(data.elevated[i].time, tz)} · {tr('heart.chart.bpm', { value: data.elevated[i].bpm })}
    {/snippet}
  </ChartValues>
  <p class="small muted">{tr('heart.chart.maxHr', { value: data.maxHr })}</p>
</div>

<style>
  .chart { position: relative; width: 100%; }
  svg { display: block; touch-action: pan-y; }
  .tick { font-size: 11px; fill: var(--text-secondary); font-variant-numeric: tabular-nums; }
  .tick.major { font-weight: 600; }
  .band-label { font-size: 11px; fill: var(--text-primary); }
  .direct { font-size: 11px; fill: var(--text-secondary); }
  .tooltip {
    position: absolute; pointer-events: none; background: var(--surface-1); border: 1px solid var(--border);
    border-radius: 8px; padding: 6px 10px; font-size: 0.8rem; box-shadow: 0 2px 8px rgba(0, 0, 0, 0.12); min-width: 140px;
  }
  .strong { font-weight: 600; font-size: 0.95rem; }
  .legend { display: flex; flex-wrap: wrap; gap: 6px 16px; margin-top: 8px; color: var(--text-secondary); }
  .legend span { display: inline-flex; align-items: center; gap: 6px; }
  .sw { display: inline-block; width: 12px; height: 12px; border-radius: 3px; border: 1px solid var(--text-secondary); }
  .sw.sleep { border-style: dashed; }
  .dot { border: 1px solid var(--text-primary); display: inline-block; width: 10px; height: 10px; border-radius: 50%; }
  .dash { display: inline-block; width: 16px; border-top: 2px dashed var(--series-3); }
</style>
