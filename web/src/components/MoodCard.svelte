<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Today: how you're feeling. Tap a face to check in (then add energy, stress, symptoms); the day's
     check-ins and the last week at a glance. Coaches viewing a member see it and can comment. -->
<script lang="ts">
  import { latestOnly } from '../lib/latest';
  import { intlLocale, t } from '../lib/i18n.svelte';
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

  let error = $state('');
  const gate = latestOnly();
  async function load() {
    const run = gate.start();
    const d = date;
    const from = new Date(zonedToIso(`${addDays(d, -6)}T00:00`, tz)).toISOString();
    const to = new Date(zonedToIso(`${addDays(d, 1)}T00:00`, tz)).toISOString();
    error = '';
    try {
      const got = await api.get<SyncRecord[]>(`/records?kinds=${KINDS.mood}&from=${from}&to=${to}`);
      if (gate.stale(run)) return;
      records = got;
      const ids = records.filter((r) => commentable(r) && dayOf(r.startTime) === d).map((r) => r.id);
      const c = ids.length ? await api.get<Record<string, ThreadCount>>(`/comments/counts?records=${ids.join(',')}`) : {};
      if (gate.stale(run)) return;
      counts = c;
      // ?mood=<id> (from a notification): open that check-in.
      const want = route.params.get('mood');
      if (want) {
        const r = records.find((x) => x.id === want) ?? await api.get<SyncRecord>(`/records/${encodeURIComponent(want)}`);
        if (gate.stale(run)) return;
        history.replaceState(null, '', location.hash.replace(/[?&]mood=[^&]*/, '').replace(/#\/today&/, '#/today?'));
        if (r) dialog.open(r);
      }
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : t('common.somethingWrong'); }
  }
  $effect(() => { void date; untrack(load); });
  const fmtDay = (d: string) => new Date(`${d}T12:00:00Z`).toLocaleDateString(intlLocale(), { weekday: 'short', timeZone: 'UTC' });
</script>

{#if error}<p class="error" role="alert">{error} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.reload')}</button></p>{/if}

<section class="card mood" aria-labelledby="mood-h">
  <div class="spread">
    <h2 id="mood-h">{session.viewing ? t('mood.card.theirs') : t('mood.card.mine')}</h2>
    <ol class="week" aria-label={t('mood.card.week')}>
      {#each week as w (w.d)}
        <li title={t('mood.card.day', { day: fmtDay(w.d), mood: w.avg ? moodOf(w.avg).label : t('mood.card.none') })}>
          <span class="dot" aria-hidden="true">{w.avg ? moodOf(w.avg).face : '·'}</span>
          <span class="tiny muted">{fmtDay(w.d).slice(0, 2)}</span>
          <span class="sr-only">{t('mood.card.day', { day: fmtDay(w.d), mood: w.avg ? moodOf(w.avg).label : t('mood.card.none') })}</span>
        </li>
      {/each}
    </ol>
  </div>
  <button class="link small trends" onclick={() => go('mood')}>{t('mood.card.trends')}</button>
  {#if !session.viewing}
    <div class="faces writes" role="group" aria-label={t('mood.card.checkIn')}>
      {#each MOODS as m (m.v)}
        <button class="face" onclick={() => dialog.add(m.v, entryTime())} aria-label={t('mood.card.checkInAs', { mood: m.label })}>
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
          <span class="small muted">{time(r.startTime, tz)}{p.energy ? t('mood.card.energy', { v: p.energy }) : ''}{p.stress ? t('mood.card.stress', { v: p.stress }) : ''}{p.symptoms?.length ? ` · ${p.symptoms.join(', ')}` : ''}</span>
        </li>
      {/each}
    </ul>
  {:else if session.viewing}
    <p class="small muted">{t('mood.card.noneThisDay')}</p>
  {/if}
</section>

<MoodDialog bind:this={dialog} {tz} onchanged={load} />

<style>
  .mood { display: grid; gap: 10px; }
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
