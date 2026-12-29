<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- One mood check-in: add or change how you feel (mood, energy, stress, symptoms, a note), and talk
     about it with your coach. Coaches viewing a member see it read-only and can comment. -->
<script lang="ts">
  import { keepDialog } from '../lib/recovery.svelte';
  import DraftNotice from './DraftNotice.svelte';
  import { showDialog } from '../lib/dialog';
  import { intlLocale, t } from '../lib/i18n.svelte';
  import { api, newId } from '../lib/api';
  import { time } from '../lib/format';
  import { levels, MOODS, moodOf, symptomLabel, symptomStored, symptoms, type MoodPayload } from '../lib/mood';
  import { session } from '../lib/session.svelte';
  import { KINDS, ORIGIN_ANVILFIT, type SyncRecord } from '../lib/types';
  import CommentThread from './CommentThread.svelte';
  import Markdown from './Markdown.svelte';

  let { tz, onchanged }: { tz: string; onchanged?: () => void } = $props();

  let dialog: HTMLDialogElement;
  let record = $state<SyncRecord | null>(null);
  let editing = $state(false);
  let form = $state<{ mood: number; energy: number | null; stress: number | null; symptoms: string[]; note: string }>({ mood: 3, energy: null, stress: null, symptoms: [], note: '' });
  let custom = $state('');
  let busy = $state(false);
  let error = $state('');
  /** When a new check-in is for: now, or a moment on the day being looked at. */
  let at = '';

  const p = $derived((record?.payload ?? {}) as unknown as MoodPayload);
  const readOnly = $derived(!!session.viewing);

  /** A new check-in, starting from the face that was tapped. */
  export function add(mood: number, when: string) {
    record = null; editing = true; error = ''; custom = ''; at = when;
    form = { mood, energy: null, stress: null, symptoms: [], note: '' };
    showDialog(dialog);
  }
  export function open(r: SyncRecord) {
    record = r; editing = false; error = ''; custom = '';
    showDialog(dialog);
  }
  function startEdit() {
    form = { mood: p.mood, energy: p.energy ?? null, stress: p.stress ?? null, symptoms: (p.symptoms ?? []).map(symptomLabel), note: p.note ?? '' };
    editing = true;
  }
  const toggle = (s: string) => (form.symptoms = form.symptoms.includes(s) ? form.symptoms.filter((x) => x !== s) : [...form.symptoms, s]);
  function addCustom() {
    const s = custom.trim().slice(0, 40);
    if (s && !form.symptoms.some((x) => x.toLowerCase() === s.toLowerCase())) form.symptoms = [...form.symptoms, s];
    custom = '';
  }

  async function save(e: SubmitEvent) {
    e.preventDefault();
    if (custom.trim()) addCustom();
    if (busy) return;
    busy = true; error = '';
    const payload: MoodPayload = { mood: form.mood, ...(form.energy ? { energy: form.energy } : {}), ...(form.stress ? { stress: form.stress } : {}),
      ...(form.symptoms.length ? { symptoms: form.symptoms.map(symptomStored) } : {}), ...(form.note.trim() ? { note: form.note.trim() } : {}) };
    try {
      if (record) {
        [record] = await api.push([{ ...record, payload: payload as unknown as Record<string, unknown>, baseVersion: record.version }]);
      } else {
        const id = newId();
        [record] = await api.push([{ id, kind: KINDS.mood, provenance: { origin: ORIGIN_ANVILFIT }, startTime: at, payload: payload as unknown as Record<string, unknown> }]);
      }
      editing = false;
      onchanged?.();
    } catch (err) { error = err instanceof Error ? err.message : t('common.couldNotSave'); }
    finally { busy = false; }
  }
  async function remove() {
    if (!record || !confirm(t('mood.dialog.confirmDelete'))) return;
    if (busy) return;
    busy = true;
    try { await api.remove(record); dialog.close(); onchanged?.(); }
    catch (err) { error = err instanceof Error ? err.message : t('common.couldNotDelete'); }
    finally { busy = false; }
  }

  keepDialog('moodDialog', () => dialog, () => ({ record, editing, form, custom, at }), (fields) => {
    ({ record, editing, form, custom, at } = fields);
  }, open);
  function discard() {
    const changed = editing && form.note !== (record?.payload.note ?? '');
    return !changed || confirm(t('common.discardDraft'));
  }
</script>

<dialog oncancel={(e) => { if (!discard()) e.preventDefault(); }} bind:this={dialog} aria-labelledby="mood-title">
  <DraftNotice dialog="moodDialog" />
  <div class="spread">
    <h2 tabindex="-1" id="mood-title">{editing ? (record ? t('mood.dialog.change') : t('mood.dialog.howNow')) : readOnly ? t('mood.dialog.theyFelt') : t('mood.dialog.youFelt')}</h2>
    <div class="row">
      {#if record && !editing && !readOnly}
        <button class="small-btn" onclick={startEdit}>{t('common.edit')}</button>
        <button class="small-btn danger" disabled={busy} onclick={remove}>{t('common.delete')}</button>
      {/if}
      <button type="button" class="icon" aria-label={t('common.close')} onclick={() => { if (discard()) dialog.close(); }}>✕</button>
    </div>
  </div>
  {#if error}<p class="error small" role="alert">{error}</p>{/if}

  {#if editing}
    <form class="form" onsubmit={save}>
      <fieldset class="faces">
        <legend class="sr-only">{t('mood.mood')}</legend>
        {#each MOODS as m (m.v)}
          <label class="face" class:on={form.mood === m.v}>
            <input type="radio" name="mood" value={m.v} bind:group={form.mood} class="sr-only" />
            <span class="emoji" aria-hidden="true">{m.face}</span><span class="small">{m.label}</span>
          </label>
        {/each}
      </fieldset>
      {#each [['energy', t('mood.dialog.energy')], ['stress', t('mood.dialog.stress')]] as [key, label] (key)}
        <fieldset class="levels">
          <legend class="small">{label} <span class="muted">{t('common.optional')}</span></legend>
          {#each levels() as l, i (l)}
            <button type="button" class="lvl" aria-pressed={form[key as 'energy' | 'stress'] === i + 1}
              onclick={() => (form[key as 'energy' | 'stress'] = form[key as 'energy' | 'stress'] === i + 1 ? null : i + 1)}>{l}</button>
          {/each}
        </fieldset>
      {/each}
      <fieldset class="levels">
        <legend class="small">{t('mood.symptoms')} <span class="muted">{t('common.optional')}</span></legend>
        {#each [...symptoms(), ...form.symptoms.filter((s) => !symptoms().includes(s))] as s (s)}
          <button type="button" class="chip" aria-pressed={form.symptoms.includes(s)} onclick={() => toggle(s)}>{s}</button>
        {/each}
        <span class="addsym">
          <input bind:value={custom} maxlength="40" placeholder={t('mood.somethingElse')} aria-label={t('mood.anotherSymptom')}
            onkeydown={(e) => { if (e.key === 'Enter') { e.preventDefault(); addCustom(); } }} />
          <button type="button" class="small-btn" disabled={!custom.trim()} onclick={addCustom}>{t('mood.add')}</button>
        </span>
      </fieldset>
      <label class="small">{t('mood.note')} <span class="muted">{t('common.optional')}</span>
        <textarea bind:value={form.note} rows="2" maxlength="2000" placeholder={t('mood.anythingExplainsBadNight')}></textarea></label>
      <div class="row">
        <button class="primary" disabled={busy}>{t('common.save')}</button>
        <button type="button" onclick={() => { if (discard()) { if (record) editing = false; else dialog.close(); } }}>{t('common.cancel')}</button>
      </div>
    </form>
  {:else if record}
    {@const m = moodOf(p.mood)}
    <p class="small muted">{new Date(record.startTime).toLocaleDateString(intlLocale(), { weekday: 'long', month: 'long', day: 'numeric', timeZone: tz })}, {time(record.startTime, tz)}</p>
    <div class="big"><span class="emoji" aria-hidden="true">{m.face}</span> <strong>{m.label}</strong></div>
    <dl class="stats">
      {#if p.energy}<div><dt>{t('mood.energy')}</dt><dd>{levels()[p.energy - 1]}</dd></div>{/if}
      {#if p.stress}<div><dt>{t('mood.stress')}</dt><dd>{levels()[p.stress - 1]}</dd></div>{/if}
    </dl>
    {#if p.symptoms?.length}<div class="syms">{#each p.symptoms as s (s)}<span class="chip static">{symptomLabel(s)}</span>{/each}</div>{/if}
    {#if p.note}<Markdown source={p.note} />{/if}
    <CommentThread recordId={record.id} />
  {/if}
</dialog>

<style>
  dialog { border: 1px solid var(--border); border-radius: var(--radius); padding: 20px; width: min(560px, calc(100vw - 24px)); background: var(--surface-1); color: var(--text-primary); }
  dialog::backdrop { background: rgba(0, 0, 0, 0.45); }
  h2 { margin: 0; }
  .icon { border: 0; background: none; font-size: 1rem; }
  .row { display: flex; gap: 6px; align-items: center; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
  .form { display: grid; gap: 14px; margin-top: 12px; }
  fieldset { border: 0; padding: 0; margin: 0; }
  .faces { display: grid; grid-template-columns: repeat(5, 1fr); gap: 6px; }
  .face { display: grid; justify-items: center; gap: 2px; padding: 8px 2px; border: 1px solid var(--border); border-radius: 10px; cursor: pointer; color: var(--text-secondary); }
  .face.on { border-color: var(--accent-text); background: var(--surface-2); color: var(--text-primary); font-weight: 600; }
  .face:focus-within { outline: 2px solid var(--focus); outline-offset: 1px; }
  .emoji { font-size: 1.8rem; line-height: 1; }
  .levels { display: flex; flex-wrap: wrap; gap: 6px; align-items: center; }
  .levels legend { margin-bottom: 6px; color: var(--text-secondary); }
  .lvl, .chip { padding: 4px 10px; font-size: 0.85rem; border-radius: 999px; }
  .lvl[aria-pressed='true'], .chip[aria-pressed='true'] { font-weight: 700; background: var(--accent); border-color: var(--accent-text); color: var(--accent-ink); }
  .addsym { display: inline-flex; gap: 4px; }
  .addsym input { width: 150px; padding: 4px 8px; }
  textarea { width: 100%; font: inherit; margin-top: 4px; }
  .big { display: flex; gap: 10px; align-items: center; font-size: 1.2rem; margin: 8px 0; }
  .big .emoji { font-size: 2.4rem; }
  .stats { display: flex; gap: 24px; margin: 0 0 8px; }
  dt { font-size: 0.8rem; color: var(--text-secondary); }
  dd { margin: 0; font-weight: 600; }
  .syms { display: flex; flex-wrap: wrap; gap: 6px; margin-bottom: 8px; }
  .chip.static { border: 1px solid var(--border); background: var(--surface-2); }
</style>
