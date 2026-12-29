<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Tasks a coach sets for any mix of members and groups (details with formatting and videos), and today's progress on them. -->
<script lang="ts">
  import { keepDraft } from '../lib/recovery.svelte';
  import FileChip from './FileChip.svelte';
  import FileAttach from './FileAttach.svelte';
  import { latestOnly } from '../lib/latest';
  import { onceWhileBusy } from '../lib/resilience';
  import Trans from './Trans.svelte';
  import { t as tr, t } from '../lib/i18n.svelte';
  import { untrack } from 'svelte';
  import { api } from '../lib/api';
  import { calendarDate, todayIn } from '../lib/format';
  import { session, tz, units, type PersonRef } from '../lib/session.svelte';
  import { audienceLabel, autoLabel, formatResult, repeatLabel, streakLabel, type Group, type Task, type TaskProgress } from '../lib/tasks';
  import AudiencePicker from './AudiencePicker.svelte';
  import PhotoAttach from './PhotoAttach.svelte';
  import TaskFields, { blankFields, fieldsBody, fieldsFrom, type TaskFieldsForm } from './TaskFields.svelte';
  import RichEditor from './RichEditor.svelte';

  let uploading = $state(false);

  let { members, groups, preset }: { members: PersonRef[]; groups: Group[]; preset?: { memberIds: string[]; groupIds: string[] } } = $props();

  let tasks = $state<Task[]>([]);
  let progress = $state<TaskProgress[]>([]);
  let error = $state('');
  let saved = $state('');
  let busy = $state(false);
  const blank = () => ({ title: '', details: '', auto: '' as '' | 'steps' | 'workout', steps: 10000 as number | null });
  let form = $state(blank());
  let fields = $state<TaskFieldsForm>(blankFields(todayIn(tz())));
  /** Automatic ticking only fits daily tasks that don't record a result. */
  const canAuto = $derived(!fields.parts.length && !fields.measure.kind && fields.repeat !== 'WEEKLY');
  let memberIds = $state<string[]>(untrack(() => preset?.memberIds ?? []));
  let groupIds = $state<string[]>(untrack(() => preset?.groupIds ?? []));
  let editing = $state<Task | null>(null);

  const gate = latestOnly();
  async function load() {
    const run = gate.start();
    const [list, stats] = await Promise.allSettled([
      api.get<Task[]>('/coach/tasks'), api.get<TaskProgress[]>('/coach/tasks/progress'),
    ]);
    if (gate.stale(run)) return;
    if (list.status === 'fulfilled') tasks = list.value;
    else error = list.reason.message;
    if (stats.status === 'fulfilled') progress = stats.value;
    else error = stats.reason.message;
  }
  load();

  async function create(e: SubmitEvent) {
    e.preventDefault();
    error = ''; saved = '';
    if (!memberIds.length && !groupIds.length) { error = tr('coachTasks.chooseWho'); return; }
    if (busy || uploading) return;
    busy = true;
    const auto = !canAuto ? null : form.auto === 'steps' ? { kind: 'steps', target: form.steps } : form.auto === 'workout' ? { kind: 'workout' } : null;
    const body = { title: form.title, details: form.details || null, ...fieldsBody(fields), auto };
    try {
      if (editing) await api.put(`/coach/tasks/${editing.id}`, { ...body, memberIds, groupIds });
      else await api.post('/coach/tasks', { ...body, memberIds, groupIds });
      saved = tr(editing ? 'coachTasks.updated' : 'coachTasks.set', { title: form.title });
      form = blank(); fields = blankFields(todayIn(tz())); editing = null; memberIds = []; groupIds = [];
      await load();
    } catch (err) { error = err instanceof Error ? err.message : tr('common.couldNotSave'); }
    finally { busy = false; }
  }
  function startEdit(t: Task) {
    if (hasWork() && !confirm(tr('common.discardDraft'))) return;
    editing = t; saved = ''; error = '';
    memberIds = (t.members ?? (t.member ? [t.member] : [])).map((m) => m.id);
    groupIds = (t.groups ?? (t.group ? [t.group] : [])).map((g) => g.id);
    form = { title: t.title, details: t.details ?? '', auto: t.auto?.kind ?? '', steps: t.auto?.target ?? 10000 };
    fields = fieldsFrom(t);
    formEl?.querySelector<HTMLButtonElement>('[aria-haspopup="dialog"]')?.focus({ preventScroll: true });
    formEl?.scrollIntoView({ behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth', block: 'start' });
  }
  function cancelEdit() { editing = null; form = blank(); fields = blankFields(todayIn(tz())); memberIds = []; groupIds = []; }
  let formEl = $state<HTMLFormElement>();
  const remove = onceWhileBusy(async (t: Task) => {
    if (!confirm(tr('coachTasks.confirmDelete', { title: t.title }))) return;
    try { await api.del(`/coach/tasks/${t.id}`); await load(); } catch (err) { error = err instanceof Error ? err.message : tr('common.couldNotDelete'); }
  });
  const who = (t: Task) => audienceLabel(t.members ?? (t.member ? [t.member] : []), t.groups ?? (t.group ? [t.group] : []));
  /** "Sam (1:45, 3 weeks in a row)". */
  const names = (p: TaskProgress, ps: PersonRef[]) => ps.map((m) => {
    const extra = [
      p.results?.[m.id] != null ? formatResult(p.task.measure, p.results[m.id], units()) : '',
      (p.streaks?.[m.id] ?? 0) > 1 ? streakLabel(p.task, p.streaks![m.id]) : '',
    ].filter(Boolean).join(', ');
    return `${m.displayName || m.email}${extra ? ` (${extra})` : ''}`;
  }).join(', ');
  const shape = (t: Task) => t.parts?.length ? tr('coachTasks.parts', { count: t.parts.length }) : t.measure ? tr('coachTasks.recordsResult') : '';

  const hasWork = () => editing || form.title || form.details || fields.parts.length || fields.photos.length || fields.files.length
    || fields.measure.kind || fields.until || fields.repeat !== 'ONCE' || fields.date !== todayIn(tz()) || form.auto;
  keepDraft('task:' + JSON.stringify(untrack(() => preset)), () => hasWork() ? { form, fields, memberIds, groupIds, editing } : undefined, (draft) => {
    ({ form, fields, memberIds, groupIds, editing } = draft);
  });
</script>

<section class="card">
  <h2>{tr('coachTasks.tasks')}</h2>
  <form class="form" onsubmit={create} bind:this={formEl}>
    {#if editing}<p class="small editing"><Trans key="coachTasks.editing" values={{ title: editing.title }}>{#snippet strong(s: string)}<strong>{s}</strong>{/snippet}</Trans></p>{/if}
    <AudiencePicker errorId={error === tr('coachTasks.chooseWho') ? 'coachTasks-error' : undefined} {members} {groups} bind:memberIds bind:groupIds />
    <div class="form-grid">
      <label>{tr('coachTasks.task')} <input bind:value={form.title} maxlength="120" required placeholder={tr('coachTasks.eG20Min')} /></label>
      {#if canAuto}
        <label>{tr('coachTasks.tickOff')}
          <select bind:value={form.auto}><option value="">{tr('coachTasks.member')}</option><option value="steps">{tr('coachTasks.automaticallyStepCount')}</option><option value="workout">{tr('coachTasks.automaticallyWhenWorkoutLogged')}</option></select>
        </label>
        {#if form.auto === 'steps'}<label>{tr('coachTasks.steps')} <input type="number" min="100" max="100000" step="100" bind:value={form.steps} required /></label>{/if}
      {/if}
    </div>
    <TaskFields bind:form={fields} allowParts />
    <div class="details"><span class="lbl">{tr('coachTasks.detailsOptional')}</span>
      <RichEditor bind:value={form.details} bind:photos={fields.photos} maxPhotos={4 - fields.files.length} label={tr('coachTasks.details')} rows={3} maxlength={10000} placeholder={tr('coachTasks.eGHipOpeners')} /></div>
    <div class="row">
      <PhotoAttach bind:photos={fields.photos} label={tr('coachTasks.addPicture')} max={4 - fields.files.length} disabled={busy || uploading} />
      {#key editing}<FileAttach bind:files={fields.files} photos={fields.photos.length} bind:uploading disabled={busy} />{/key}
    </div>
    {#if error}<p class="error small" id="coachTasks-error" role="alert">{error} <button type="button" onclick={() => { error = ''; load(); }}>{tr('common.reload')}</button></p>{/if}
    <p class="small" role="status" class:sr-only={!saved}>{saved}</p>
    <div class="row">
      <button class="primary" disabled={uploading || busy || !members.length}>{editing ? tr('coachTasks.saveChanges') : tr('coachTasks.setTask')}</button>
      {#if editing}<button type="button" onclick={cancelEdit}>{tr('common.cancel')}</button>{/if}
    </div>
  </form>

  {#if progress.length}
    <h3>{tr('coachTasks.today')}</h3>
    <ul>
      {#each progress as p (p.task.id)}
        <li>
          {#each p.task.files ?? [] as file (file.id)}<FileChip {file} />{/each}
          <div class="spread"><strong>{p.task.title}</strong>{#if p.done.length || p.notDone.length}<span class="small">{tr('coachTasks.doneOf', { done: p.done.length, count: p.done.length + p.notDone.length })}</span>{/if}</div>
          {#if p.done.length || p.notDone.length}
          <div class="bar" aria-hidden="true"><span style:width={`${(p.done.length / (p.done.length + p.notDone.length)) * 100}%`}></span></div>
          <div class="small muted">{#if p.done.length}{tr('coachTasks.done', { names: names(p, p.done) })}{/if}{#if p.done.length && p.notDone.length} · {/if}{#if p.notDone.length}{tr('coachTasks.notYet', { names: names(p, p.notDone) })}{/if}</div>
          {/if}
          {#if p.notShared?.length}<div class="small muted">{tr('viewing.tileNotShared')} · {names(p, p.notShared)}</div>{/if}
        </li>
      {/each}
    </ul>
  {/if}

  {#if tasks.length}
    <h3>{tr('coachTasks.tasksGroupsTasks')}</h3>
    <ul>
      {#each tasks as t (t.id)}
        <li class="spread">
          {#each t.files ?? [] as file (file.id)}<FileChip {file} />{/each}
          <span><strong>{t.title}</strong> <span class="small muted">· {who(t)} · {repeatLabel(t)}{t.until ? tr('tasks.today.until', { date: calendarDate(t.until) }) : ''}{t.auto ? tr('coachTasks.autoPart', { text: autoLabel(t.auto) ?? '' }) : ''}{shape(t)}{t.createdBy && t.createdBy.id !== session.me?.userId ? tr('coachTasks.setBy', { name: t.createdBy.displayName || t.createdBy.email }) : ''}</span></span>
          <span class="row">
            <button class="small-btn" onclick={() => startEdit(t)}>{tr('common.edit')}</button>
            <button class="small-btn danger" onclick={() => remove(t)}>{tr('common.delete')}</button>
          </span>
        </li>
      {/each}
    </ul>
  {/if}
</section>

<style>
  section { margin-top: 16px; }
  .form { display: grid; gap: 10px; }
  .details { display: grid; gap: 4px; }
  .lbl { font-size: 0.85rem; color: var(--text-secondary); }
  h3 { font-size: 0.85rem; margin: 18px 0 6px; color: var(--text-secondary); font-weight: 600; text-transform: uppercase; letter-spacing: 0.04em; }
  ul { list-style: none; padding: 0; margin: 0; }
  li { border-top: 1px solid var(--border); padding: 8px 0; display: grid; gap: 4px; }
  li.spread { display: flex; gap: 12px; }
  .bar { height: 8px; background: var(--surface-2); border-radius: 4px; overflow: hidden; }
  .bar span { display: block; height: 100%; background: var(--good-text); }
  .row { display: flex; gap: 8px; align-items: center; }
  .editing { background: var(--surface-2); border-radius: 6px; padding: 6px 10px; margin: 0; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
</style>
