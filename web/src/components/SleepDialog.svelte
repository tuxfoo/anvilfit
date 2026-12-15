<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- One sleep period: when, how long, time asleep, heart rate while asleep, and a stage chart if the app
     that recorded it sent stages. It can be corrected or deleted (sleep from other apps too). -->
<script lang="ts">
  import { keepDialog } from '../lib/recovery.svelte';
  import DraftNotice from './DraftNotice.svelte';
  import { latestOnly } from '../lib/latest';
  import Trans from './Trans.svelte';
  import { showDialog } from '../lib/dialog';
  import { intlLocale, t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { num, duration, isoToZoned, originLabel, time, zonedToIso } from '../lib/format';
  import { noFuture } from '../lib/noFuture';
  import { STAGE_ROWS, summarize, type SleepScore, type SleepSummary } from '../lib/sleep';
  import type { SyncRecord, TimelineSleep } from '../lib/types';
  import SleepStages from './SleepStages.svelte';
  import CommentThread from './CommentThread.svelte';
  import SleepScoreView from './SleepScoreView.svelte';
  import RevertButton from './RevertButton.svelte';

  let { tz, onchanged, oncomments }: { tz: string; onchanged?: () => void; oncomments?: () => void } = $props();
  let thread = $state<HTMLElement>();

  let dialog: HTMLDialogElement;
  let sleep = $state<TimelineSleep | null>(null);
  let record = $state<SyncRecord | null>(null);
  let summary = $state<SleepSummary | null>(null);
  let score = $state<SleepScore | null>(null);
  let editing = $state(false);
  let form = $state({ bed: '', wake: '' });
  let error = $state('');
  let busy = $state(false);

  /** [sc]: the night's score, when the caller worked it out (the Sleep page). */
  const gate = latestOnly();
  export function open(s: TimelineSleep, sc: SleepScore | null = null) {
    const run = gate.start();
    sleep = s; record = null; editing = false; error = ''; score = sc;
    summary = summarize(s.start, s.end, null);
    showDialog(dialog);
    if (s.id) api.get<SyncRecord>(`/records/${encodeURIComponent(s.id)}`).then((r) => {
      if (gate.stale(run)) return;
      record = r;
      summary = summarize(r.startTime, r.endTime ?? r.startTime, r.payload);
    }).catch((e) => { if (!gate.stale(run)) error = e.message; });
  }

  function startEdit() {
    if (!sleep) return;
    form = { bed: isoToZoned(sleep.start, tz), wake: isoToZoned(sleep.end, tz) };
    editing = true; error = '';
  }
  const formMinutes = $derived(form.bed && form.wake ? (Date.parse(zonedToIso(form.wake, tz)) - Date.parse(zonedToIso(form.bed, tz))) / 60_000 : 0);
  const formProblem = $derived(formMinutes <= 0 ? t('sleep.dialog.wokeAfter') : formMinutes > 24 * 60 ? t('sleep.dialog.over24') : '');

  async function saveEdit(e: SubmitEvent) {
    e.preventDefault();
    if (!record || formProblem) return;
    if (busy) return;
    busy = true; error = '';
    try {
      const start = new Date(zonedToIso(form.bed, tz)).toISOString();
      const end = new Date(zonedToIso(form.wake, tz)).toISOString();
      // Stages outside the new times would no longer make sense: keep only those inside.
      const p = record.payload as { stages?: { start?: string; startTime?: string; end?: string; endTime?: string }[] };
      const payload = p.stages
        ? { ...p, stages: p.stages.filter((st) => (st.start ?? st.startTime ?? '') >= start && (st.end ?? st.endTime ?? '') <= end) }
        : p;
      const [saved] = await api.push([{ ...record, startTime: start, endTime: end, payload, baseVersion: record.version }]);
      sleep = { ...sleep!, start, end, avgHr: null, minHr: null };
      record = saved;
      summary = summarize(start, end, payload);
      score = null; // out of date; the Sleep page works it out again
      editing = false;
      onchanged?.();
    } catch (err) { error = err instanceof Error ? err.message : t('common.couldNotSave'); }
    finally { busy = false; }
  }

  async function remove() {
    if (!record || !confirm(t('sleep.dialog.confirmDelete'))) return;
    if (busy) return;
    busy = true; error = '';
    try { await api.remove(record); dialog.close(); onchanged?.(); }
    catch (err) { error = err instanceof Error ? err.message : t('common.couldNotDelete'); }
    finally { busy = false; }
  }

  keepDialog('sleepDialog', () => dialog, () => ({ sleep, record, editing, form, summary, score }), (fields) => {
    ({ sleep, record, editing, form, summary, score } = fields);
  }, (r) => open({ id: r.id, start: r.startTime, end: r.endTime ?? r.startTime, origin: r.provenance.origin }));
</script>

{#snippet reading(value: string, caption: string)}
  <Trans key="units.withLabel" values={{ value, label: caption }}>
    {#snippet label(text: string)}<span class="sub">{text}</span>{/snippet}
  </Trans>
{/snippet}

<dialog bind:this={dialog} aria-labelledby="sleep-title">
  <DraftNotice dialog="sleepDialog" />
  {#if sleep && summary}
    <div class="spread">
      <h2 tabindex="-1" id="sleep-title">{t('sleep.sleep')}</h2>
      <div class="row">
        {#if record && !editing}
          <button class="small-btn" onclick={() => thread?.focus()}>{t('sleep.comments')}</button>
          <RevertButton {record} onreverted={(r) => { record = r; sleep = { ...sleep!, start: r.startTime, end: r.endTime ?? r.startTime, avgHr: null, minHr: null }; summary = summarize(r.startTime, r.endTime ?? r.startTime, r.payload); score = null; onchanged?.(); }} />
          <button class="small-btn writes" onclick={startEdit}>{t('common.edit')}</button>
          <button class="small-btn danger writes" disabled={busy} onclick={remove}>{t('common.delete')}</button>
        {/if}
        <button type="button" class="icon" aria-label={t('common.close')} onclick={() => dialog.close()}>✕</button>
      </div>
    </div>
    <p class="small muted">
      {new Date(sleep.end).toLocaleDateString(intlLocale(), { weekday: 'long', month: 'long', day: 'numeric', timeZone: tz })}
      {sleep.origin ? ` · ${originLabel(sleep.origin)}` : ''}
    </p>
    {#if error}<p class="error small" role="alert">{error}</p>{/if}

    {#if editing}
      <form class="edit" onsubmit={saveEdit}>
        <label>{t('sleep.wentBed')} <input type="datetime-local" bind:value={form.bed} aria-invalid={!!formProblem} aria-describedby={formProblem ? 'sleepdialog-time' : undefined} use:noFuture={tz} required /></label>
        <label>{t('sleep.wokeUp')} <input type="datetime-local" bind:value={form.wake} aria-invalid={!!formProblem} aria-describedby={formProblem ? 'sleepdialog-time' : undefined} use:noFuture={tz} required /></label>
        <p id="sleepdialog-time" aria-live="polite" class="small {formProblem ? 'error' : 'muted'}">{formProblem || duration(formMinutes)}</p>
        <div class="row">
          <button class="primary" disabled={busy || !!formProblem}>{t('common.save')}</button>
          <button type="button" onclick={() => (editing = false)}>{t('common.cancel')}</button>
        </div>
      </form>
    {:else}
      <dl class="stats">
        <div><dt>{t('sleep.bedtime')}</dt><dd>{time(sleep.start, tz)}</dd></div>
        <div><dt>{t('sleep.wokeUp')}</dt><dd>{time(sleep.end, tz)}</dd></div>
        <div><dt>{t('sleep.bed')}</dt><dd>{duration(Math.round(summary.totalMin))}</dd></div>
        {#if summary.segments.length}<div><dt>{t('sleep.asleep')}</dt><dd>{duration(Math.round(summary.asleepMin))}</dd></div>{/if}
        {#if sleep.avgHr}<div><dt>{t('sleep.heartRate')}</dt><dd>{@render reading(num(sleep.avgHr), t('sleep.avg'))} · {@render reading(num(sleep.minHr), t('sleep.min'))}</dd></div>{/if}
        {#each STAGE_ROWS.filter((r) => summary!.minutes[r.key]) as r (r.key)}
          <div><dt>{r.label}</dt><dd>{duration(Math.round(summary.minutes[r.key]!))}</dd></div>
        {/each}
      </dl>
      {#if score}<h3>{t('sleep.score')}</h3><SleepScoreView {score} />{/if}
      {#if summary.segments.length}
        <h3>{t('sleep.stages')}</h3>
        <SleepStages {summary} start={sleep.start} end={sleep.end} {tz} />
      {:else}
        <p class="small muted">{t('sleep.noSleepStagesWere')}</p>
      {/if}
      {#if record}<div tabindex="-1" bind:this={thread}><CommentThread recordId={record.id} onchange={oncomments} /></div>{/if}
    {/if}
  {/if}
</dialog>

<style>
  dialog { border: 1px solid var(--border); border-radius: var(--radius); padding: 20px; width: min(620px, calc(100vw - 24px)); background: var(--surface-1); color: var(--text-primary); }
  dialog::backdrop { background: rgba(0, 0, 0, 0.45); }
  h2 { margin: 0; }
  h3 { font-size: 0.85rem; margin: 16px 0 8px; color: var(--text-secondary); font-weight: 600; text-transform: uppercase; letter-spacing: 0.04em; }
  .icon { border: 0; background: none; font-size: 1rem; }
  .row { display: flex; gap: 6px; align-items: center; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
  .stats { display: grid; grid-template-columns: repeat(auto-fill, minmax(min(100%, 120px), 1fr)); gap: 12px; margin: 12px 0 0; }
  dt { font-size: 0.8rem; color: var(--text-secondary); }
  dd { margin: 0; font-size: 1.15rem; font-weight: 600; font-variant-numeric: tabular-nums; }
  .sub { font-size: 0.75rem; font-weight: 400; color: var(--text-secondary); }
  .edit { display: grid; gap: 10px; margin-top: 12px; }
</style>
