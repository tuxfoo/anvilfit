<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- One fast: when it started and ended, the goal, a note; change or delete it, and talk about it with a
     coach. Coaches viewing a member see it read-only and can comment. -->
<script lang="ts">
  import { keepDialog } from '../lib/recovery.svelte';
  import DraftNotice from './DraftNotice.svelte';
  import { showDialog } from '../lib/dialog';
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { dateTime, isoToZoned, zonedToIso } from '../lib/format';
  import { goalOf, hm, hoursOf, PRESETS, reached, type FastPayload } from '../lib/fasting';
  import { session } from '../lib/session.svelte';
  import type { SyncRecord } from '../lib/types';
  import CommentThread from './CommentThread.svelte';
  import Markdown from './Markdown.svelte';

  let { tz, onchanged }: { tz: string; onchanged?: () => void } = $props();

  let dialog: HTMLDialogElement;
  let record = $state<SyncRecord | null>(null);
  let editing = $state(false);
  let form = $state({ start: '', end: '', goal: 16, note: '' });
  let busy = $state(false);
  let error = $state('');
  const p = $derived((record?.payload ?? {}) as unknown as FastPayload);
  const readOnly = $derived(!!session.viewing);

  export function open(r: SyncRecord, edit = false) {
    record = r; error = ''; editing = false;
    if (edit) startEdit();
    showDialog(dialog);
  }
  function startEdit() {
    if (!record) return;
    form = { start: isoToZoned(record.startTime, tz), end: record.endTime ? isoToZoned(record.endTime, tz) : '', goal: goalOf(record), note: p.note ?? '' };
    editing = true;
  }
  const problem = $derived.by(() => {
    if (!form.start) return t('fasting.dialog.whenStart');
    const s = Date.parse(zonedToIso(form.start, tz));
    if (s > Date.now() + 60_000) return t('fasting.futureStart');
    if (form.end) {
      const e = Date.parse(zonedToIso(form.end, tz));
      if (e <= s) return t('fasting.dialog.endAfterStart');
      if (e > Date.now() + 60_000) return t('fasting.dialog.futureEnd');
      if (e - s > 7 * 86_400_000) return t('fasting.dialog.overWeek');
    }
    return '';
  });

  async function save(e: SubmitEvent) {
    e.preventDefault();
    if (!record || problem) return;
    if (busy) return;
    busy = true; error = '';
    const payload: FastPayload = { goalHours: form.goal, ...(form.note.trim() ? { note: form.note.trim() } : {}) };
    const startTime = new Date(zonedToIso(form.start, tz)).toISOString();
    const endTime = form.end ? new Date(zonedToIso(form.end, tz)).toISOString() : null;
    try {
      const [saved] = await api.push([{ ...record, startTime, endTime, payload: payload as unknown as Record<string, unknown>, baseVersion: record.version }]);
      record = saved ?? { ...record, startTime, endTime, payload: payload as unknown as Record<string, unknown>, version: record.version + 1 };
      editing = false;
      onchanged?.();
    } catch (err) { error = err instanceof Error ? err.message : t('common.couldNotSave'); }
    finally { busy = false; }
  }
  async function remove() {
    if (!record || !confirm(t('fasting.dialog.confirmDelete'))) return;
    if (busy) return;
    busy = true;
    try { await api.remove(record); dialog.close(); onchanged?.(); }
    catch (err) { error = err instanceof Error ? err.message : t('common.couldNotDelete'); }
    finally { busy = false; }
  }

  keepDialog('fastDialog', () => dialog, () => ({ record, editing, form }), (fields) => {
    ({ record, editing, form } = fields);
  }, open);
  function discard() {
    const changed = editing && form.note !== (record?.payload.note ?? '');
    return !changed || confirm(t('common.discardDraft'));
  }
</script>

<dialog oncancel={(e) => { if (!discard()) e.preventDefault(); }} bind:this={dialog} aria-labelledby="fast-title">
  <DraftNotice dialog="fastDialog" />
  {#if record}
    <div class="spread">
      <h2 tabindex="-1" id="fast-title">{editing ? t('fasting.dialog.titleChange') : record.endTime ? t('fasting.dialog.titleDone') : t('fasting.dialog.titleOngoing')}</h2>
      <div class="row">
        {#if !editing && !readOnly}
          <button class="small-btn" onclick={startEdit}>{t('common.edit')}</button>
          <button class="small-btn danger" disabled={busy} onclick={remove}>{t('common.delete')}</button>
        {/if}
        <button type="button" class="icon" aria-label={t('common.close')} onclick={() => { if (discard()) dialog.close(); }}>✕</button>
      </div>
    </div>
    {#if error}<p class="error small" role="alert">{error}</p>{/if}

    {#if editing}
      <form class="form" onsubmit={save}>
        <label>{t('fasting.dialog.started')} <input type="datetime-local" bind:value={form.start} aria-invalid={!!problem} aria-describedby={problem ? 'fastdialog-time' : undefined} required /></label>
        <label>{t('fasting.dialog.ended')} <span class="muted small">{t('fasting.dialog.endedHint')}</span> <input type="datetime-local" bind:value={form.end} aria-invalid={!!problem} aria-describedby={problem ? 'fastdialog-time' : undefined} /></label>
        <label>{t('fasting.goal')}
          <select bind:value={form.goal}>
            {#each [...new Set([...PRESETS, form.goal])].sort((a, b) => a - b) as h (h)}<option value={h}>{t('time.hoursCount', { count: h })}</option>{/each}
          </select>
        </label>
        <label>{t('fasting.dialog.note')} <span class="muted small">{t('common.optional')}</span><textarea bind:value={form.note} rows="2" maxlength="2000"></textarea></label>
        <p id="fastdialog-time" aria-live="polite" class="small {problem ? 'error' : 'muted'}">{problem || (form.end ? hm((Date.parse(zonedToIso(form.end, tz)) - Date.parse(zonedToIso(form.start, tz))) / 3_600_000) : t('fasting.dialog.stillGoing'))}</p>
        <div class="row">
          <button class="primary" disabled={busy || !!problem}>{t('common.save')}</button>
          <button type="button" onclick={() => { if (discard()) editing = false; }}>{t('common.cancel')}</button>
        </div>
      </form>
    {:else}
      <dl class="stats">
        <div><dt>{t('fasting.dialog.started')}</dt><dd>{dateTime(record.startTime, tz)}</dd></div>
        <div><dt>{record.endTime ? t('fasting.dialog.ended') : t('fasting.dialog.goalAt')}</dt><dd>{dateTime(record.endTime ?? new Date(Date.parse(record.startTime) + goalOf(record) * 3_600_000).toISOString(), tz)}</dd></div>
        <div><dt>{record.endTime ? t('fasting.dialog.lasted') : t('fasting.dialog.soFar')}</dt><dd>{hm(hoursOf(record))}</dd></div>
        <div><dt>{t('fasting.goal')}</dt><dd>{t('time.hours', { h: goalOf(record) })} {#if reached(record)}<span class="ok">{t('fasting.dialog.reached')}</span>{/if}</dd></div>
      </dl>
      {#if p.note}<Markdown source={p.note} />{/if}
      <CommentThread recordId={record.id} />
    {/if}
  {/if}
</dialog>

<style>
  dialog { border: 1px solid var(--border); border-radius: var(--radius); padding: 20px; width: min(520px, calc(100vw - 24px)); background: var(--surface-1); color: var(--text-primary); }
  dialog::backdrop { background: rgba(0, 0, 0, 0.45); }
  h2 { margin: 0; }
  .icon { border: 0; background: none; font-size: 1rem; }
  .row { display: flex; gap: 6px; align-items: center; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
  .form { display: grid; gap: 10px; margin-top: 12px; }
  textarea { width: 100%; font: inherit; margin-top: 4px; }
  .stats { display: grid; grid-template-columns: repeat(auto-fill, minmax(min(100%, 140px), 1fr)); gap: 12px; margin: 12px 0; }
  dt { font-size: 0.8rem; color: var(--text-secondary); }
  dd { margin: 0; font-weight: 600; font-variant-numeric: tabular-nums; }
  .ok { font-size: 0.8rem; font-weight: 500; color: var(--good-text); margin-left: 4px; }
</style>
