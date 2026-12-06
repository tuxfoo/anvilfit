<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Tasks a coach sets for any mix of members and groups (details with formatting and videos), and today's progress on them. -->
<script lang="ts">
  import { untrack } from 'svelte';
  import { api } from '../lib/api';
  import { todayIn } from '../lib/format';
  import { tz, type PersonRef } from '../lib/session.svelte';
  import { audienceLabel, autoLabel, repeatLabel, type Group, type Repeat, type Task, type TaskProgress } from '../lib/tasks';
  import AudiencePicker from './AudiencePicker.svelte';
  import RichEditor from './RichEditor.svelte';

  let { members, groups, preset }: { members: PersonRef[]; groups: Group[]; preset?: { memberIds: string[]; groupIds: string[] } } = $props();

  let tasks = $state<Task[]>([]);
  let progress = $state<TaskProgress[]>([]);
  let error = $state('');
  let saved = $state('');
  let busy = $state(false);
  const blank = () => ({ title: '', details: '', target: '', date: todayIn(tz()), repeat: 'ONCE' as Repeat, until: '', auto: '' as '' | 'steps' | 'workout', steps: 10000 as number | null });
  let form = $state(blank());
  let memberIds = $state<string[]>(untrack(() => preset?.memberIds ?? []));
  let groupIds = $state<string[]>(untrack(() => preset?.groupIds ?? []));
  let editing = $state<Task | null>(null);

  async function load() {
    [tasks, progress] = await Promise.all([
      api.get<Task[]>('/coach/tasks').catch(() => tasks),
      api.get<TaskProgress[]>('/coach/tasks/progress').catch(() => progress),
    ]);
  }
  load();

  async function create(e: SubmitEvent) {
    e.preventDefault();
    error = ''; saved = '';
    if (!memberIds.length && !groupIds.length) { error = 'Choose who the task is for.'; return; }
    busy = true;
    const body = {
      title: form.title, details: form.details || null, date: form.date, repeat: form.repeat, until: (form.repeat !== 'ONCE' && form.until) || null,
      auto: form.auto === 'steps' ? { kind: 'steps', target: form.steps } : form.auto === 'workout' ? { kind: 'workout' } : null,
    };
    try {
      if (editing) await api.put(`/coach/tasks/${editing.id}`, { ...body, memberIds, groupIds });
      else await api.post('/coach/tasks', { ...body, memberIds, groupIds });
      saved = editing ? `Task "${form.title}" updated.` : `Task "${form.title}" set.`;
      form = blank(); editing = null; memberIds = []; groupIds = [];
      await load();
    } catch (err) { error = err instanceof Error ? err.message : 'Could not save'; }
    finally { busy = false; }
  }
  function startEdit(t: Task) {
    editing = t; saved = ''; error = '';
    memberIds = (t.members ?? (t.member ? [t.member] : [])).map((m) => m.id);
    groupIds = (t.groups ?? (t.group ? [t.group] : [])).map((g) => g.id);
    form = { title: t.title, details: t.details ?? '', target: '', date: t.date, repeat: t.repeat, until: t.until ?? '',
      auto: t.auto?.kind ?? '', steps: t.auto?.target ?? 10000 };
    formEl?.scrollIntoView({ behavior: 'smooth', block: 'start' });
  }
  function cancelEdit() { editing = null; form = blank(); memberIds = []; groupIds = []; }
  let formEl = $state<HTMLFormElement>();
  async function remove(t: Task) {
    if (!confirm(`Delete the task "${t.title}"? It disappears for everyone it was for.`)) return;
    try { await api.del(`/coach/tasks/${t.id}`); await load(); } catch (err) { error = err instanceof Error ? err.message : 'Could not delete'; }
  }
  const who = (t: Task) => audienceLabel(t.members ?? (t.member ? [t.member] : []), t.groups ?? (t.group ? [t.group] : []));
  const names = (ps: PersonRef[], streaks?: Record<string, number>) =>
    ps.map((p) => `${p.displayName || p.email}${(streaks?.[p.id] ?? 0) > 1 ? ` (${streaks![p.id]} days in a row)` : ''}`).join(', ');
</script>

<section class="card">
  <h2>Tasks</h2>
  <form class="form" onsubmit={create} bind:this={formEl}>
    {#if editing}<p class="small editing">Editing <strong>{editing.title}</strong>. Days already ticked off stay ticked off.</p>{/if}
    <AudiencePicker {members} {groups} bind:memberIds bind:groupIds />
    <div class="form-grid">
      <label>Task <input bind:value={form.title} maxlength="120" required placeholder="e.g. 20 min mobility" /></label>
      <label>Starts <input type="date" bind:value={form.date} required /></label>
      <label>Repeat
        <select bind:value={form.repeat}><option value="ONCE">Once</option><option value="DAILY">Every day</option><option value="WEEKDAYS">Weekdays</option></select>
      </label>
      {#if form.repeat !== 'ONCE'}<label>Until (optional) <input type="date" bind:value={form.until} min={form.date} /></label>{/if}
      <label>Tick off
        <select bind:value={form.auto}><option value="">By the member</option><option value="steps">Automatically at a step count</option><option value="workout">Automatically when a workout is logged</option></select>
      </label>
      {#if form.auto === 'steps'}<label>Steps <input type="number" min="100" max="100000" step="100" bind:value={form.steps} required /></label>{/if}
    </div>
    <div class="details"><span class="lbl">Details (optional)</span>
      <RichEditor bind:value={form.details} label="Task details" rows={3} maxlength={10000} placeholder="e.g. hip openers, couch stretch, 90/90. Add a video to show how." /></div>
    {#if error}<p class="error small" role="alert">{error}</p>{/if}
    {#if saved}<p class="small" role="status">{saved}</p>{/if}
    <div class="row">
      <button class="primary" disabled={busy || !members.length}>{editing ? 'Save changes' : 'Set task'}</button>
      {#if editing}<button type="button" onclick={cancelEdit}>Cancel</button>{/if}
    </div>
  </form>

  {#if progress.length}
    <h3>Today</h3>
    <ul>
      {#each progress as p (p.task.id)}
        <li>
          <div class="spread"><strong>{p.task.title}</strong><span class="small">{p.done.length} of {p.done.length + p.notDone.length} done</span></div>
          <div class="bar" aria-hidden="true"><span style:width={`${(p.done.length / (p.done.length + p.notDone.length)) * 100}%`}></span></div>
          <div class="small muted">{#if p.done.length}Done: {names(p.done, p.streaks)}{/if}{#if p.done.length && p.notDone.length} · {/if}{#if p.notDone.length}Not yet: {names(p.notDone, p.streaks)}{/if}</div>
        </li>
      {/each}
    </ul>
  {/if}

  {#if tasks.length}
    <h3>All your tasks</h3>
    <ul>
      {#each tasks as t (t.id)}
        <li class="spread">
          <span><strong>{t.title}</strong> <span class="small muted">· {who(t)} · {repeatLabel(t)}{t.until ? ` until ${t.until}` : ''}{t.auto ? ` · ${autoLabel(t.auto)}` : ''}</span></span>
          <span class="row">
            <button class="small-btn" onclick={() => startEdit(t)}>Edit</button>
            <button class="small-btn danger" onclick={() => remove(t)}>Delete</button>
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
