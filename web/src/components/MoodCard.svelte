<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Today: how you're feeling. Tap a face to check in (then add energy, stress, symptoms); the day's
     check-ins and the last week at a glance. Coaches viewing a member see it and can comment. -->
<script lang="ts">
  import { intlLocale } from '../lib/i18n.svelte';
  import { untrack } from 'svelte';
  import { api } from '../lib/api';
  import { addDays, time, zonedToIso } from '../lib/format';
  import { go, route } from '../lib/router.svelte';
  import { MOODS, moodOf, type MoodPayload } from '../lib/mood';
  import { session } from '../lib/session.svelte';
  import { KINDS, type SyncRecord } from '../lib/types';
  import { commentable, type ThreadCount } from '../lib/comments';
  import CommentBadge from './CommentBadge.svelte';
  import MoodDialog from './MoodDialog.svelte';

  let { date, tz, entryTime }: { date: string; tz: string; entryTime: () => string } = $props();

  let records = $state<SyncRecord[]>([]);
  let counts = $state<Record<string, ThreadCount>>({});
  let dialog: MoodDialog;
  const dayOf = (iso: string) => new Intl.DateTimeFormat('en-CA', { timeZone: tz }).format(new Date(iso));
  const today = $derived(records.filter((r) => dayOf(r.startTime) === date));
  const week = $derived(Array.from({ length: 7 }, (_, i) => addDays(date, i - 6)).map((d) => {
    const rs = records.filter((r) => dayOf(r.startTime) === d);
    const avg = rs.length ? Math.round(rs.reduce((a, r) => a + (r.payload as unknown as MoodPayload).mood, 0) / rs.length) : null;
    return { d, avg };
  }));

  async function load() {
    const from = new Date(zonedToIso(`${addDays(date, -6)}T00:00`, tz)).toISOString();
    const to = new Date(zonedToIso(`${addDays(date, 1)}T00:00`, tz)).toISOString();
    records = await api.get<SyncRecord[]>(`/records?kinds=${KINDS.mood}&from=${from}&to=${to}`).catch(() => []);
    const ids = records.filter((r) => commentable(r) && dayOf(r.startTime) === date).map((r) => r.id);
    counts = ids.length ? await api.get<Record<string, ThreadCount>>(`/comments/counts?records=${ids.join(',')}`).catch(() => ({})) : {};
    // ?mood=<id> (from a notification): open that check-in.
    const want = route.params.get('mood');
    if (want) {
      const r = records.find((x) => x.id === want) ?? await api.get<SyncRecord>(`/records/${encodeURIComponent(want)}`).catch(() => null);
      history.replaceState(null, '', location.hash.replace(/[?&]mood=[^&]*/, '').replace(/#\/today&/, '#/today?'));
      if (r) dialog.open(r);
    }
  }
  $effect(() => { void date; untrack(load); });
  const fmtDay = (d: string) => new Date(`${d}T12:00:00Z`).toLocaleDateString(intlLocale(), { weekday: 'short', timeZone: 'UTC' });
</script>

<section class="card mood" aria-labelledby="mood-h">
  <div class="spread">
    <h2 id="mood-h">{session.viewing ? 'How they feel' : 'How are you feeling?'}</h2>
    <ol class="week" aria-label="Mood over the last 7 days">
      {#each week as w (w.d)}
        <li title={`${fmtDay(w.d)}: ${w.avg ? moodOf(w.avg).label : 'no check-in'}`}>
          <span class="dot" aria-hidden="true">{w.avg ? moodOf(w.avg).face : '·'}</span>
          <span class="tiny muted">{fmtDay(w.d).slice(0, 2)}</span>
          <span class="sr-only">{fmtDay(w.d)}: {w.avg ? moodOf(w.avg).label : 'no check-in'}</span>
        </li>
      {/each}
    </ol>
  </div>
  <button class="link small trends" onclick={() => go('mood')}>Mood trends →</button>
  {#if !session.viewing}
    <div class="faces writes" role="group" aria-label="Check in: how are you feeling?">
      {#each MOODS as m (m.v)}
        <button class="face" onclick={() => dialog.add(m.v, entryTime())} aria-label={`${m.label}: check in`}>
          <span class="emoji" aria-hidden="true">{m.face}</span><span class="small">{m.label}</span>
        </button>
      {/each}
    </div>
  {/if}
  {#if today.length}
    <ul class="entries">
      {#each today as r (r.id)}
        {@const p = r.payload as unknown as MoodPayload}
        <li>
          <button class="entry" onclick={() => dialog.open(r)}>
            <span aria-hidden="true">{moodOf(p.mood).face}</span> {moodOf(p.mood).label}
          </button><CommentBadge count={counts[r.id]} />
          <span class="small muted">{time(r.startTime, tz)}{p.energy ? ` · energy ${p.energy}/5` : ''}{p.stress ? ` · stress ${p.stress}/5` : ''}{p.symptoms?.length ? ` · ${p.symptoms.join(', ')}` : ''}</span>
        </li>
      {/each}
    </ul>
  {:else if session.viewing}
    <p class="small muted">No check-in on this day.</p>
  {/if}
</section>

<MoodDialog bind:this={dialog} {tz} onchanged={load} />

<style>
  .mood { margin-top: 16px; display: grid; gap: 10px; }
  h2 { margin: 0; }
  .week { list-style: none; display: flex; gap: 6px; padding: 0; margin: 0; }
  .week li { display: grid; justify-items: center; min-width: 22px; }
  .dot { font-size: 1.05rem; line-height: 1.2; }
  .tiny { font-size: 0.65rem; }
  .faces { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); gap: 6px; max-width: 520px; }
  .face { display: grid; justify-items: center; gap: 2px; padding: 8px 2px; border-radius: 10px; }
  .emoji { font-size: 1.6rem; line-height: 1; }
  .entries { list-style: none; padding: 0; margin: 0; display: grid; gap: 4px; }
  .entries li { display: flex; flex-wrap: wrap; gap: 6px; align-items: baseline; }
  .entry { border: 0; background: none; padding: 0; color: var(--accent-text); font: inherit; cursor: pointer; }
  .trends { justify-self: end; border: 0; background: none; padding: 0; color: var(--accent-text); cursor: pointer; margin-top: -6px; }
  .entry:hover { text-decoration: underline; }
</style>
