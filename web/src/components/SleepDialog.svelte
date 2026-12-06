<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- One sleep period: when, how long, heart rate while asleep, and stages if the app that recorded it sent them. -->
<script lang="ts">
  import { api } from '../lib/api';
  import { duration, originLabel, time } from '../lib/format';
  import type { SyncRecord, TimelineSleep } from '../lib/types';

  let { tz }: { tz: string } = $props();

  interface Stage { start?: string; startTime?: string; end?: string; endTime?: string; stage: string | number }
  let dialog: HTMLDialogElement;
  let sleep = $state<TimelineSleep | null>(null);
  let stages = $state<{ label: string; minutes: number }[]>([]);

  // Health Connect stage numbers and names.
  const STAGE: Record<string, string> = {
    '1': 'Awake', '2': 'Sleeping', '3': 'Out of bed', '4': 'Light', '5': 'Deep', '6': 'REM', '7': 'Awake in bed',
    AWAKE: 'Awake', SLEEPING: 'Sleeping', OUT_OF_BED: 'Out of bed', LIGHT: 'Light', DEEP: 'Deep', REM: 'REM', AWAKE_IN_BED: 'Awake in bed',
  };

  export function open(s: TimelineSleep) {
    sleep = s; stages = [];
    dialog.showModal();
    if (s.id) api.get<SyncRecord>(`/records/${encodeURIComponent(s.id)}`).then((r) => {
      const raw = (r.payload as { stages?: Stage[] }).stages ?? [];
      const sums = new Map<string, number>();
      for (const st of raw) {
        const a = Date.parse(st.start ?? st.startTime ?? ''); const b = Date.parse(st.end ?? st.endTime ?? '');
        if (!isFinite(a) || !isFinite(b) || b <= a) continue;
        const label = STAGE[String(st.stage).toUpperCase()] ?? String(st.stage);
        sums.set(label, (sums.get(label) ?? 0) + (b - a) / 60_000);
      }
      stages = [...sums].map(([label, minutes]) => ({ label, minutes }));
    }).catch(() => {});
  }

  const minutes = $derived(sleep ? (Date.parse(sleep.end) - Date.parse(sleep.start)) / 60_000 : 0);
  const total = $derived(stages.reduce((a, s) => a + s.minutes, 0));
</script>

<dialog bind:this={dialog} aria-labelledby="sleep-title">
  {#if sleep}
    <div class="spread">
      <h2 id="sleep-title">Sleep</h2>
      <button type="button" class="icon" aria-label="Close" onclick={() => dialog.close()}>✕</button>
    </div>
    <p class="small muted">
      {new Date(sleep.start).toLocaleDateString(undefined, { weekday: 'long', month: 'long', day: 'numeric', timeZone: tz })},
      {time(sleep.start, tz)}–{time(sleep.end, tz)}{sleep.origin ? ` · ${originLabel(sleep.origin)}` : ''}
    </p>
    <dl class="stats">
      <div><dt>Duration</dt><dd>{duration(minutes)}</dd></div>
      {#if sleep.avgHr}<div><dt>Heart rate</dt><dd>{sleep.avgHr} <span class="sub">avg</span> · {sleep.minHr} <span class="sub">min</span></dd></div>{/if}
    </dl>
    {#if stages.length}
      <h3>Stages</h3>
      <ul class="stages">
        {#each stages as s (s.label)}
          <li><span>{s.label}</span><span class="bar" aria-hidden="true"><span style:width={`${(s.minutes / total) * 100}%`}></span></span><span class="n">{duration(Math.round(s.minutes))}</span></li>
        {/each}
      </ul>
    {:else}
      <p class="small muted">No sleep stages were recorded for this night.</p>
    {/if}
  {/if}
</dialog>

<style>
  dialog { border: 1px solid var(--border); border-radius: var(--radius); padding: 20px; width: min(480px, calc(100vw - 24px)); background: var(--surface-1); color: var(--text-primary); }
  dialog::backdrop { background: rgba(0, 0, 0, 0.45); }
  h2 { margin: 0; }
  h3 { font-size: 0.85rem; margin: 14px 0 8px; color: var(--text-secondary); font-weight: 600; text-transform: uppercase; letter-spacing: 0.04em; }
  .icon { border: 0; background: none; font-size: 1rem; }
  .stats { display: grid; grid-template-columns: repeat(auto-fill, minmax(130px, 1fr)); gap: 12px; margin: 12px 0 0; }
  dt { font-size: 0.8rem; color: var(--text-secondary); }
  dd { margin: 0; font-size: 1.2rem; font-weight: 600; font-variant-numeric: tabular-nums; }
  .sub { font-size: 0.75rem; font-weight: 400; color: var(--text-secondary); }
  .stages { list-style: none; padding: 0; margin: 0; display: grid; gap: 6px; }
  .stages li { display: grid; grid-template-columns: 110px 1fr 70px; gap: 10px; align-items: center; }
  .bar { height: 12px; background: var(--surface-2); border-radius: 4px; overflow: hidden; }
  .bar span { display: block; height: 100%; background: var(--sleep-line, var(--series-1)); border-radius: 0 4px 4px 0; }
  .n { text-align: right; font-variant-numeric: tabular-nums; }
</style>
