<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- A night's sleep score and what made it up, part by part. -->
<script lang="ts">
  import { num } from '../lib/format';
  import { t } from '../lib/i18n.svelte';
  import { scoreLabel, type SleepScore } from '../lib/sleep';
  let { score }: { score: SleepScore } = $props();
</script>

<div class="score">
  <div class="head">
    <span class="num">{num(score.score)}</span>
    <span><strong>{scoreLabel(score.score)}</strong><br /><span class="small muted">{t('sleep.sleepScoreOut100')}</span></span>
  </div>
  <ul>
    {#each score.parts as p (p.key)}
      <li>
        <span class="lbl">{p.label}</span>
        <span class="bar" aria-hidden="true"><i style:width={`${(p.points / p.max) * 100}%`}></i></span>
        <span class="pts">{num(Math.round(p.points))}<span class="muted">/{num(p.max)}</span></span>
        <span class="small muted detail">{p.detail}</span>
      </li>
    {/each}
  </ul>
  {#if score.missing.length}
    <p class="small muted">{t('sleep.leftOut', { list: score.missing.join('; ') })}</p>
  {/if}
</div>

<style>
  .score { display: grid; gap: 8px; }
  .head { display: flex; gap: 12px; align-items: center; }
  .num { font-size: 2.2rem; font-weight: 700; font-variant-numeric: tabular-nums; line-height: 1; }
  ul { list-style: none; padding: 0; margin: 0; display: grid; gap: 6px; }
  li { display: grid; grid-template-columns: 110px 1fr 52px; gap: 4px 10px; align-items: center; }
  .detail { grid-column: 1 / -1; margin-top: -2px; }
  .lbl { font-size: 0.9rem; }
  .bar { height: 8px; border-radius: 4px; background: var(--surface-2); overflow: hidden; }
  .bar i { display: block; height: 100%; border-radius: 4px; background: var(--score-bar, #2370cd); }
  .pts { text-align: right; font-variant-numeric: tabular-nums; font-weight: 600; }
  @media (prefers-color-scheme: dark) { .score { --score-bar: #519ced; } }
</style>
