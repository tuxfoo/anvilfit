<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Mood day by day: each day's average check-in on the five-face scale. Days without a check-in
     leave a gap. Hover a day for its check-ins; click to pick it. -->
<script lang="ts">
  import { focusOverflow } from '../lib/focus';
  import { intlLocale, t } from '../lib/i18n.svelte';
  import { linear } from '../lib/chart';
  import { num, addDays, time } from '../lib/format';
  import { MOODS, moodOf, type MoodDay } from '../lib/mood';

  let { days, first, last, tz, selected = null, onpick }: {
    days: MoodDay[]; first: string; last: string; tz: string; selected?: string | null; onpick?: (date: string) => void;
  } = $props();

  let width = $state(800);
  let showTable = $state(false);
  const m = { l: 76, r: 16, t: 14, b: 26 };
  const H = 230;
  const dates = $derived.by(() => { const out: string[] = []; for (let d = first; d <= last; d = addDays(d, 1)) out.push(d); return out; });
  const byDate = $derived(new Map(days.map((d) => [d.date, d])));
  const innerW = $derived(Math.max(100, width - m.l - m.r));
  const slot = $derived(innerW / Math.max(1, dates.length));
  const cx = (i: number) => m.l + slot * i + slot / 2;
  const y = $derived(linear(1, 5, H - m.b - 6, m.t + 6));
  const labelEvery = $derived(Math.ceil(dates.length / Math.max(2, Math.floor(innerW / 64))));
  const fmtDate = (d: string) => new Date(`${d}T12:00:00Z`).toLocaleDateString(intlLocale(), { month: 'short', day: 'numeric', timeZone: 'UTC' });
  const fmtLong = (d: string) => new Date(`${d}T12:00:00Z`).toLocaleDateString(intlLocale(), { weekday: 'short', month: 'short', day: 'numeric', timeZone: 'UTC' });

  /** Runs of consecutive days with a check-in, drawn as one line each. */
  const runs = $derived.by(() => {
    const out: string[] = [];
    let cur: string[] = [];
    dates.forEach((d, i) => {
      const day = byDate.get(d);
      if (day) cur.push(`${cur.length ? 'L' : 'M'}${cx(i).toFixed(1)},${y(day.avg).toFixed(1)}`);
      else if (cur.length) { out.push(cur.join('')); cur = []; }
    });
    if (cur.length) out.push(cur.join(''));
    return out.filter((p) => p.includes('L'));
  });

  let hover = $state<number | null>(null);
  const indexAt = (e: MouseEvent) => {
    const rect = (e.currentTarget as SVGSVGElement).getBoundingClientRect();
    const i = Math.floor((e.clientX - rect.left - m.l) / slot);
    return i >= 0 && i < dates.length ? i : null;
  };
  function onClick(e: MouseEvent) {
    const i = indexAt(e);
    if (i != null && byDate.has(dates[i])) onpick?.(dates[i]);
  }
  const tipLeft = (i: number) => `${Math.min(Math.max(cx(i) + 14, 0), width - 210)}px`;
  const r = $derived(slot < 10 ? 4 : 5);
</script>

<div class="trend" bind:clientWidth={width}>
  <div class="spread top">
    <h2>{t('mood.moodEachDay')}</h2>
    <button class="small" onclick={() => (showTable = !showTable)}>{showTable ? t('mood.trends.showChart') : t('mood.trends.showTable')}</button>
  </div>
  {#if showTable}
    <div use:focusOverflow class="table-wrap">
      <table>
        <thead><tr><th>{t('mood.day')}</th><th class="num">{t('mood.checkIns')}</th><th>{t('mood.average')}</th><th>{t('mood.moods')}</th></tr></thead>
        <tbody>
          {#each [...days].reverse() as d (d.date)}
            <tr>
              <td>{#if onpick}<button class="entry" aria-pressed={selected === d.date} onclick={() => onpick(d.date)}>{fmtLong(d.date)}</button>{:else}{fmtLong(d.date)}{/if}</td>
              <td class="num">{num(d.count)}</td>
              <td>{moodOf(Math.round(d.avg)).face} {num(d.avg, 1)}</td>
              <td>{d.records.map((x) => moodOf(x.payload.mood).label).join(', ')}</td>
            </tr>
          {/each}
        </tbody>
      </table>
    </div>
  {:else}
    <!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_noninteractive_element_interactions (keyboard and screen readers: the table view picks each day) -->
    <svg {width} height={H} role="img" aria-label={t('mood.trends.label', { count: days.length, days: dates.length })}
      onpointermove={(e) => (hover = indexAt(e))} onpointerleave={() => (hover = null)} onclick={onClick}
      style:cursor={onpick && hover !== null && byDate.has(dates[hover]) ? 'pointer' : undefined}>
      {#each MOODS as mo (mo.v)}
        <line x1={m.l} x2={m.l + innerW} y1={y(mo.v)} y2={y(mo.v)} stroke="var(--grid)" />
        <text x={m.l - 8} y={y(mo.v) + 4} text-anchor="end" class="tick">{mo.label} {mo.face}</text>
      {/each}
      {#if hover !== null}<rect x={m.l + slot * hover} y={m.t} width={slot} height={H - m.t - m.b} fill="var(--surface-2)" />{/if}
      {#if selected}
        {@const si = dates.indexOf(selected)}
        {#if si >= 0}<rect x={m.l + slot * si} y={m.t} width={slot} height={H - m.t - m.b} class="sel" />{/if}
      {/if}
      {#each runs as d (d)}<path {d} class="line" />{/each}
      {#each dates as d, i (d)}
        {@const day = byDate.get(d)}
        {#if day}<circle cx={cx(i)} cy={y(day.avg)} {r} class="dot" class:on={d === selected || i === hover} />{/if}
        {#if i % labelEvery === 0}<text x={cx(i)} y={H - 8} text-anchor="middle" class="tick">{fmtDate(d)}</text>{/if}
      {/each}
      <line x1={m.l} x2={m.l + innerW} y1={H - m.b} y2={H - m.b} stroke="var(--axis)" />
    </svg>
    {#if hover !== null}
      {@const day = byDate.get(dates[hover])}
      <div class="tooltip" style:left={tipLeft(hover)}>
        <div class="strong">{fmtLong(dates[hover])}</div>
        {#if day}
          {#each day.records.slice(0, 6) as x (x.id)}
            <div>{time(x.startTime, tz)} · {moodOf(x.payload.mood).face} {moodOf(x.payload.mood).label}</div>
          {/each}
          {#if day.count > 6}<div class="muted">{t('mood.trends.more', { count: day.count - 6 })}</div>{/if}
          {#if onpick}<div class="muted">{t('mood.clickSeeThem')}</div>{/if}
        {:else}
          <div class="muted">{t('mood.noCheck')}</div>
        {/if}
      </div>
    {/if}
  {/if}
</div>

<style>
  .trend { position: relative; width: 100%; --mood-line: #2370cd; }
  @media (prefers-color-scheme: dark) { .trend { --mood-line: #519ced; } }
  h2 { font-size: 0.85rem; margin: 0; color: var(--text-secondary); font-weight: 600; text-transform: uppercase; letter-spacing: 0.04em; }
  .top { align-items: center; margin-bottom: 4px; }
  svg { display: block; touch-action: pan-y; }
  .tick { font-size: 11px; fill: var(--text-secondary); font-variant-numeric: tabular-nums; }
  .line { fill: none; stroke: var(--mood-line); stroke-width: 2; stroke-linejoin: round; stroke-linecap: round; }
  .dot { fill: var(--mood-line); stroke: var(--surface-1); stroke-width: 2; }
  .dot.on { stroke: var(--text-primary); stroke-width: 4; }
  .entry[aria-pressed="true"] { font-weight: 700; }
  .sel { fill: var(--surface-2); stroke: var(--border); }
  .tooltip { position: absolute; top: 40px; pointer-events: none; background: var(--surface-1); border: 1px solid var(--border); border-radius: 8px; padding: 6px 10px; font-size: 0.8rem; box-shadow: 0 2px 8px rgba(0,0,0,.12); min-width: 170px; }
  .strong { font-weight: 600; }
  .table-wrap { max-height: 420px; overflow: auto; margin-top: 8px; }
  button.small { padding: 4px 10px; font-size: 0.8rem; white-space: nowrap; }
  .entry { border: 0; background: none; padding: 0; color: var(--accent-text); font: inherit; cursor: pointer; }
</style>
