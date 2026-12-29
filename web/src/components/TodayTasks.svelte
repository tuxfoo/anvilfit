<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- The day's tasks, from coaches and the member's own: tick them off, record results (a plank time, reps
     in two minutes) with an optional timer, see how earlier attempts went, and talk about them. Coaches
     viewing a member see the coaches' tasks read-only (and can comment); a member's own tasks are theirs alone. -->
<script lang="ts">
  import FileChip from './FileChip.svelte';
  import FileAttach from './FileAttach.svelte';
  import { focusOverflow } from '../lib/focus';
  import { commentKey, hasDraft, keepDraft } from '../lib/recovery.svelte';
  import { onceWhileBusy } from '../lib/resilience';
  import { latestOnly } from '../lib/latest';
  import Trans from './Trans.svelte';
  import { intlLocale, t as tr } from '../lib/i18n.svelte';
  import { untrack } from 'svelte';
  import { api } from '../lib/api';
  import Markdown from './Markdown.svelte';
  import { session, units } from '../lib/session.svelte';
  import {
    autoLabel, formatResult, inputUnit, parseResult, repeatLabel, resultInput, streakLabel,
    type Measure, type PastResult, type Task, type TaskDay, type TaskPart,
  } from '../lib/tasks';
  import type { ThreadCount } from '../lib/comments';
  import CommentThread from './CommentThread.svelte';
  import CommentBadge from './CommentBadge.svelte';
  import TaskTimer from './TaskTimer.svelte';
  import { clock, closestWeight, targetText } from '../lib/workouts';
  import { calendarDate, weightUnit, fromKg } from '../lib/format';
  import { equipmentLabel, type ExerciseView } from '../lib/exercises';
  import PhotoAttach from './PhotoAttach.svelte';
  import PhotoGallery from './PhotoGallery.svelte';
  import { galleryPhotos } from '../lib/markdown';
  import TaskFields, { blankFields, fieldsBody, fieldsFrom, type TaskFieldsForm } from './TaskFields.svelte';

  let uploading = $state(false);

  let { date }: { date: string } = $props();
  let items = $state<TaskDay[]>([]);
  let counts = $state<Record<string, ThreadCount>>({});
  let open = $state<string | null>(null);
  let error = $state('');
  let invalidResult = $state<string | null>(null);
  let loaded = $state(false);
  const viewing = $derived(session.viewing);

  const gate = latestOnly();
  async function load() {
    const run = gate.start();
    try {
      const got = await api.get<TaskDay[]>(`/tasks/day?date=${date}`);
      if (gate.stale(run)) return;
      items = got;
      const thread = got.find((item) => hasDraft(commentKey(item.id)));
      if (thread) open = thread.id;
      loaded = true;
      loadCounts();
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : tr('tasks.today.couldNotLoad'); }
  }
  const countGate = latestOnly();
  async function loadCounts() {
    const run = countGate.start();
    const fresh = items.length ? await api.get<Record<string, ThreadCount>>(`/comments/counts?records=${items.map((i) => i.id).join(',')}`).catch((e) => { if (!countGate.stale(run)) error = e.message; return counts; }) : {};
    if (!countGate.stale(run)) counts = fresh;
  }
  $effect(() => { void date; items = []; loaded = false; load(); });

  // ---- for workouts: what each weighted exercise needs, for "closest you have" ----
  let needs = $state<Record<string, string[]>>({});
  const owned = $derived(session.settings?.equipment ?? []);
  $effect(() => {
    if (viewing || !owned.length) return;
    const ids = new Set(items.flatMap((i) => i.task.parts ?? []).filter((p) => p.exerciseId && p.target?.weightKg).map((p) => p.exerciseId!));
    for (const id of ids) {
      if (untrack(() => id in needs)) continue;
      needs[id] = [];
      api.get<ExerciseView>(`/exercises/${id}`).then((e) => (needs[id] = e.exercise.equipment)).catch((e) => { error = e.message; });
    }
  });
  /** The target weight in the box ("12 kg"), else the unit. */
  function targetHint(t: TaskDay, part: string, m: Measure): string {
    const kg = m.kind === 'weight' ? t.task.parts?.find((p) => p.id === part)?.target?.weightKg : null;
    return kg ? tr('units.value', { value: Math.round(fromKg(kg, units()) * 100) / 100, unit: inputUnit(m, units()) }) : inputUnit(m, units());
  }
  /** "Closest you have: 10 kg (kettlebells)", when it differs from the target. */
  function closestText(p: TaskPart): string {
    const kg = p.target?.weightKg;
    if (!kg || !p.exerciseId || viewing) return '';
    for (const k of needs[p.exerciseId] ?? []) {
      const c = closestWeight(owned, k, kg);
      if (c != null && Math.abs(c - kg) > 0.01) {
        const u = units();
        return tr('workouts.closestYouHave', { v: Math.round(fromKg(c, u) * 100) / 100, unit: weightUnit(u), what: equipmentLabel(k).toLocaleLowerCase(intlLocale()) });
      }
    }
    return '';
  }

  const toggle = onceWhileBusy(async (t: TaskDay) => {
    error = '';
    try { await api.post(`/tasks/${t.id}/done`, { done: !t.done }); await load(); }
    catch (e) { error = e instanceof Error ? e.message : tr('common.couldNotSave'); }
  });
  const knownCount = $derived(items.filter((i) => !i.notShared).length);
  const doneCount = $derived(items.filter((i) => i.done).length);

  // ---- results ----
  /** What's typed per task day and part: key `${dayId}/${partId}`. */
  let typed = $state<Record<string, string>>({});
  let editingResult = $state<Record<string, boolean>>({});
  const key = (t: TaskDay, part: string) => `${t.id}/${part}`;
  const resultOf = (t: TaskDay, part: string) => t.results?.find((r) => r.part === part);

  const record = onceWhileBusy(async (t: TaskDay, part: string, measure: Measure | null | undefined, done = true) => {
    error = '';
    if (!done && !confirm(tr('common.confirmClear'))) return;
    invalidResult = null;
    let value: number | null = null;
    if (done && measure) {
      value = parseResult(measure, typed[key(t, part)] ?? '', units());
      if (value == null) { invalidResult = key(t, part); error = measure.kind === 'time' ? tr('tasks.today.enterTime') : tr('tasks.today.enterNumber'); return; }
    }
    try {
      await api.post(`/tasks/${t.id}/result`, { part, value, done });
      typed[key(t, part)] = ''; editingResult[key(t, part)] = false;
      await load();
      if (history[t.id]) loadHistory(t);
    } catch (e) { error = e instanceof Error ? e.message : tr('common.couldNotSave'); }
  });
  function change(t: TaskDay, part: string, m: Measure, v: number) {
    typed[key(t, part)] = resultInput(m, v, units()); editingResult[key(t, part)] = true;
  }

  // ---- history ----
  let history = $state<Record<string, PastResult[] | undefined>>({});
  const historyRuns = new Map<string, number>();
  async function loadHistory(t: TaskDay) {
    const run = (historyRuns.get(t.id) ?? 0) + 1;
    historyRuns.set(t.id, run);
    try {
      const results = await api.get<PastResult[]>(`/tasks/${t.id}/history`);
      if (historyRuns.get(t.id) === run) history[t.id] = results;
    } catch (e) { if (historyRuns.get(t.id) === run) error = e instanceof Error ? e.message : tr('common.somethingWrong'); }
  }
  /** The best so far per part: t.best (the days before; the list stops at 200) and the listed results, today's included. */
  function bestsOf(t: TaskDay, h: PastResult[]): Record<string, number> {
    const task = t.task;
    const out: Record<string, number> = { ...(t.best ?? {}) };
    for (const r of h) {
      const cur = out[r.part], lower = measureOf(task, r.part)?.better === 'lower';
      if (cur == null || (lower ? r.value < cur : r.value > cur)) out[r.part] = r.value;
    }
    return out;
  }

  function toggleHistory(t: TaskDay) {
    if (history[t.id]) { historyRuns.set(t.id, (historyRuns.get(t.id) ?? 0) + 1); history[t.id] = undefined; } else loadHistory(t);
  }
  const partName = (task: Task, part: string) => (part ? task.parts?.find((p) => p.id === part)?.title ?? tr('tasks.today.part') : '');
  const measureOf = (task: Task, part: string) => (part ? task.parts?.find((p) => p.id === part)?.measure : task.measure);
  const measured = (task: Task) => !!task.measure || !!task.parts?.some((p) => p.measure);
  /** "Last time 1:32 · best 1:45" */
  function compare(t: TaskDay, part: string, m: Measure): string {
    const prev = t.previous?.[part], best = t.best?.[part];
    const out: string[] = [];
    if (prev != null) out.push(tr('tasks.today.lastTime', { value: formatResult(m, prev, units()) }));
    if (best != null && best !== prev) out.push(tr('tasks.today.best', { value: formatResult(m, best, units()) }));
    return out.join(' · ');
  }

  // ---- the member's own tasks ----
  let ownOpen = $state(false);
  let own = $state<Task[]>([]);
  let ownEditing = $state<Task | null>(null);
  let ownTitle = $state('');
  let ownDetails = $state('');
  let ownFields = $state<TaskFieldsForm>(blankFields(untrack(() => date)));
  let ownBusy = $state(false);
  let ownMsg = $state('');
  const ownGate = latestOnly();
  async function loadOwn() {
    const run = ownGate.start();
    try {
      const list = await api.get<Task[]>('/tasks/mine');
      if (!ownGate.stale(run)) own = list;
    } catch (e) { if (!ownGate.stale(run)) error = e instanceof Error ? e.message : tr('common.somethingWrong'); }
  }
  async function openOwn() {
    ownOpen = !ownOpen;
    if (ownOpen) await loadOwn();
  }
  async function saveOwn(e: SubmitEvent) {
    e.preventDefault();
    if (ownBusy || uploading) return;
    ownBusy = true; ownMsg = ''; error = '';
    const body = { title: ownTitle, details: ownDetails || null, ...fieldsBody(ownFields) }; // with the exercises of a task made from a workout
    try {
      if (ownEditing) await api.put(`/tasks/mine/${ownEditing.id}`, body); else await api.post('/tasks/mine', body);
      ownMsg = tr(ownEditing ? 'tasks.ownUpdated' : 'tasks.ownAdded', { title: ownTitle });
      resetOwn();
      await loadOwn();
      await load();
    } catch (err) { error = err instanceof Error ? err.message : tr('common.couldNotSave'); }
    finally { ownBusy = false; }
  }
  function editOwn(t: Task) {
    if (hasWork() && !confirm(tr('common.discardDraft'))) return;
    ownEditing = t; ownTitle = t.title; ownDetails = t.details ?? ''; ownFields = fieldsFrom(t); ownMsg = ''; }
  function resetOwn() { ownEditing = null; ownTitle = ''; ownDetails = ''; ownFields = blankFields(date); }
  const removeOwn = onceWhileBusy(async (t: Task) => {
    if (!confirm(tr('tasks.today.confirmDeleteOwn', { title: t.title }))) return;
    try { await api.del(`/tasks/mine/${t.id}`); ownGate.start(); own = own.filter((x) => x.id !== t.id); await load(); }
    catch (err) { error = err instanceof Error ? err.message : tr('common.couldNotDelete'); }
  });

  const initialDate = untrack(() => date);
  const hasWork = () => ownEditing || ownTitle || ownDetails || ownFields.parts.length || ownFields.photos.length
    || ownFields.files.length || ownFields.measure.kind || ownFields.until || ownFields.repeat !== 'ONCE' || ownFields.date !== initialDate;
  keepDraft('TodayTasks', () => hasWork() || Object.values(typed).some(Boolean) ? { ownOpen, ownTitle, ownDetails, ownFields, ownEditing, typed, editingResult } : undefined, (draft) => {
    ({ ownOpen, ownTitle, ownDetails, ownFields, ownEditing, typed, editingResult } = draft);
    if (ownOpen) loadOwn();
  });
</script>

{#snippet partInfo(p: TaskPart)}
  {@const what = targetText(p.target, units())}
  {#if what || p.exerciseId || p.details}
    <span class="part-info small muted">
      {[what, p.details ?? ''].filter(Boolean).join(' · ')}{#if p.exerciseId}{what || p.details ? ' · ' : ''}<a class:standalone={!what && !p.details} href={`#/exercises?id=${p.exerciseId}`}>{tr('workouts.howTo')}</a>{/if}
    </span>
    {#if closestText(p)}<span class="part-info small muted">{closestText(p)}</span>{/if}
  {/if}
{/snippet}

{#snippet restTimer(p: TaskPart)}
  {#if p.target?.restSeconds && p.target.restSeconds >= 5 && !viewing}
    <TaskTimer seconds={p.target.restSeconds} label={tr('workouts.restTimer', { time: clock(p.target.restSeconds) })} />
  {/if}
{/snippet}

{#snippet resultEntry(t: TaskDay, part: string, m: Measure)}
  {@const r = resultOf(t, part)}
  {@const k = key(t, part)}
  <div class="result">
    {#if r?.value != null && !editingResult[k]}
      <span class="value">{formatResult(m, r.value, units())}</span>
      {#if !viewing}
        <button class="link small" onclick={() => change(t, part, m, r.value!)}>{tr('tasks.today.change')}</button>
        <button class="link small" onclick={() => record(t, part, m, false)}>{tr('tasks.today.clear')}</button>
      {/if}
    {:else if !viewing}
      <form class="entry" onsubmit={(e) => { e.preventDefault(); record(t, part, m); }}>
        <input aria-label={tr('tasks.today.resultLabel', { name: partName(t.task, part) || t.task.title, unit: inputUnit(m, units()) })} required bind:value={typed[k]} aria-invalid={!!error && invalidResult === k}
          aria-describedby={error && invalidResult === k ? 'task-error' : undefined} oninput={() => { if (invalidResult === k) { error = ''; invalidResult = null; } }}
          inputmode={m.kind === 'time' ? 'text' : 'decimal'} placeholder={targetHint(t, part, m)} size="8" />
        <button class="small-btn">{tr('common.save')}</button>
      </form>
      {#if m.timerSeconds || m.kind === 'time'}
        <TaskTimer seconds={m.timerSeconds ?? null} onuse={(s) => { typed[k] = resultInput({ ...m, kind: 'time' }, s, units()); }} />
      {/if}
    {:else}
      <span class="muted small">{tr('tasks.today.notRecorded')}</span>
    {/if}
    {#if compare(t, part, m)}<span class="small muted">{compare(t, part, m)}</span>{/if}
  </div>
{/snippet}

{#if error || items.length || (loaded && !viewing)}
  <section class="card tasks" aria-labelledby="tasks-h">
    <div class="spread">
      <h2 id="tasks-h">{tr('tasks.today.title')}</h2>
      <span class="row">
        {#if knownCount}<span class="small muted">{tr('tasks.today.doneOf', { done: doneCount, count: knownCount })}</span>{/if}
        {#if !viewing}<button class="small-btn" aria-expanded={ownOpen} onclick={openOwn}>{ownOpen ? tr('common.close') : tr('tasks.today.yourOwn')}</button>{/if}
      </span>
    </div>
    {#if !items.length && !ownOpen && !error}<p class="small muted"><Trans key="tasks.today.nothing">{#snippet em(s: string)}<em>{s}</em>{/snippet}</Trans></p>{/if}

    {#if ownOpen}
      <form class="own" onsubmit={saveOwn}>
        <p class="small muted">{tr('tasks.today.ownHint')}</p>
        <div class="form-grid">
          <label>{tr('tasks.today.task')} <input bind:value={ownTitle} maxlength="120" required placeholder={tr('tasks.today.taskPlaceholder')} /></label>
          <label>{tr('tasks.today.notes')} <input bind:value={ownDetails} maxlength="2000" /></label>
        </div>
        <TaskFields bind:form={ownFields} />
        <div class="row">
          <PhotoAttach bind:photos={ownFields.photos} max={4 - ownFields.files.length} disabled={ownBusy || uploading} />
          {#key ownEditing}<FileAttach bind:files={ownFields.files} photos={ownFields.photos.length} bind:uploading disabled={ownBusy} />{/key}
        </div>
        <div class="row">
          <button class="primary" disabled={uploading || ownBusy}>{ownEditing ? tr('tasks.today.saveChanges') : tr('tasks.today.add')}</button>
          {#if ownEditing}<button type="button" onclick={resetOwn}>{tr('common.cancel')}</button>{/if}
          <span class="small" role="status" class:sr-only={!ownMsg}>{ownMsg}</span>
        </div>
        {#if own.length}
          <ul class="own-list">
            {#each own as t (t.id)}
              <li class="spread">
                <span><strong>{t.title}</strong> <span class="small muted">· {repeatLabel(t)}{t.until ? tr('tasks.today.until', { date: calendarDate(t.until) }) : ''}</span></span>
                <span class="row">
                  <button type="button" class="small-btn" onclick={() => editOwn(t)}>{tr('common.edit')}</button>
                  <button type="button" class="small-btn danger" onclick={() => removeOwn(t)}>{tr('common.delete')}</button>
                </span>
              </li>
            {/each}
          </ul>
        {/if}
      </form>
    {/if}

    <ul>
      {#each items as t (t.id)}
        {@const parts = t.task.parts ?? []}
        {@const plain = !parts.length && !t.task.measure}
        <li class:done={t.done}>
          {#if t.notShared}
            <div class="check"><span class="title">{t.task.title}</span> · {tr('viewing.tileNotShared')}</div>
          {:else if plain}
            <label class="check">
              <input type="checkbox" checked={t.done} disabled={!!viewing || t.auto} onchange={() => toggle(t)} />
              <span class="title">{t.task.title}</span>
            </label>
          {:else}
            <div class="check"><span class="state" aria-hidden="true">{t.done ? '✓' : ''}</span><span class="title">{t.task.title}</span>
              {#if t.done}<span class="sr-only">{tr('tasks.today.done')}</span>{/if}</div>
          {/if}
          <div class="meta small muted">
            {#if (t.streak ?? 0) > 1}<span class="streak">{streakLabel(t.task, t.streak!)}</span>{' · '}{/if}
            {#if t.task.repeat === 'WEEKLY'}{tr('tasks.today.thisWeek')}{/if}
            {t.task.personal ? tr('tasks.today.ownTask') : tr('tasks.today.from', { name: t.task.createdBy?.displayName || t.task.createdBy?.email || tr('tasks.today.aCoach') })}{t.task.group ? ` · ${t.task.group.name}` : ''}
            {#if t.task.auto}· {t.auto ? tr('tasks.today.doneAuto') : autoLabel(t.task.auto)}{#if t.task.auto.kind === 'steps' && t.progress != null}{tr('tasks.today.soFar', { count: t.progress })}{/if}{/if}
          </div>
          {#if t.task.details}<div class="md small"><Markdown source={t.task.details} /></div>{/if}
          {#each t.task.files ?? [] as file (file.id)}<FileChip {file} />{/each}
          <PhotoGallery photos={galleryPhotos(t.task.photos, t.task.details)} alt={tr('tasks.today.picture')} size={88} />

          {#if t.task.measure && !parts.length}
            <div class="body">{@render resultEntry(t, '', t.task.measure)}</div>
          {/if}
          {#if parts.length}
            <ol class="parts">
              {#each parts as p (p.id)}
                {@const r = resultOf(t, p.id)}
                <li class:done={!!r}>
                  {#if p.measure}
                    <span class="part-title">{p.title}</span>
                    {@render partInfo(p)}
                    {@render resultEntry(t, p.id, p.measure)}
                    {@render restTimer(p)}
                  {:else}
                    <label class="check"><input type="checkbox" checked={!!r} disabled={!!viewing} onchange={() => record(t, p.id, null, !r)} /> <span>{p.title}</span></label>
                    {@render partInfo(p)}
                    {@render restTimer(p)}
                  {/if}
                </li>
              {/each}
            </ol>
          {/if}

          <div class="links">
            {#if measured(t.task)}
              <button class="link small" aria-expanded={!!history[t.id]} onclick={() => toggleHistory(t)}>{history[t.id] ? tr('tasks.today.hideHistory') : tr('tasks.today.history')}</button>
            {/if}
            {#if !t.task.personal}
              <button class="link small" aria-expanded={open === t.id} onclick={() => (open = open === t.id ? null : t.id)}>
                {open === t.id ? tr('tasks.today.hideComments') : tr('tasks.today.comments')}<CommentBadge count={counts[t.id]} />
              </button>
            {/if}
          </div>
          {#if history[t.id]}
            {@const h = history[t.id]!}
            {@const bests = bestsOf(t, h)}
            {#if !h.length}<p class="small muted body">{tr('tasks.today.noResults')}</p>
            {:else}
              <div use:focusOverflow class="table-scroll"><table class="history small body">
                <thead><tr><th scope="col">{tr('tasks.today.day')}</th>{#if parts.length}<th scope="col">{tr('tasks.today.part')}</th>{/if}<th scope="col" class="num">{tr('tasks.today.result')}</th></tr></thead>
                <tbody>
                  {#each [...h].reverse().slice(0, 20) as r (r.day + r.part)}
                    {@const m = measureOf(t.task, r.part)}
                    <tr class:best={bests[r.part] === r.value}><td>{calendarDate(r.day)}</td>{#if parts.length}<td>{partName(t.task, r.part)}</td>{/if}<td class="num">{formatResult(m, r.value, units())}</td></tr>
                  {/each}
                </tbody>
              </table></div>
            {/if}
          {/if}
          {#if open === t.id}<CommentThread recordId={t.id} onchange={loadCounts} />{/if}
        </li>
      {/each}
    </ul>
    {#if error}<p class="error small" id="task-error" role="alert">{error} <button type="button" onclick={() => { error = ''; load(); }}>{tr('common.reload')}</button></p>{/if}
  </section>
{/if}

<style>
  .tasks { margin: 0; }
  ul { list-style: none; padding: 0; margin: 8px 0 0; display: grid; gap: 4px; }
  li { border-top: 1px solid var(--border); padding: 10px 0 6px; display: grid; gap: 4px; }
  .check { display: flex; gap: 10px; align-items: center; cursor: pointer; color: var(--text-primary); font-size: 1rem; }
  .check input { width: 18px; height: 18px; margin: 0 2px; accent-color: var(--accent); flex: none; }
  .state { width: 18px; height: 18px; border: 2px solid var(--text-secondary); border-radius: 4px; display: inline-grid; place-items: center; font-size: 0.8rem; color: var(--good-text); flex: none; }
  .title { font-weight: 600; }
  .streak { color: var(--good-text); font-weight: 600; }
  li.done > .check .title { text-decoration: line-through; color: var(--text-secondary); }
  .meta, .md, .body, .links { padding-left: 28px; }
  .links { display: flex; gap: 14px; }
  .link { justify-self: start; border: 0; background: none; padding: 0; color: var(--accent-text); cursor: pointer; }
  li :global(.thread) { margin-left: 28px; }
  .result { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; }
  .value { font-weight: 600; font-variant-numeric: tabular-nums; }
  .entry { display: flex; gap: 6px; align-items: center; }
  .entry input { width: 7em; }
  .parts { margin: 2px 0 0 28px; padding: 0 0 0 18px; display: grid; gap: 6px; }
  .parts li { border: 0; padding: 0; display: grid; gap: 2px; }
  .parts li.done .part-title { color: var(--text-secondary); }
  .part-title { font-weight: 500; }
  .history { border-collapse: collapse; margin-left: 28px; max-width: 420px; }
  .history th, .history td { text-align: left; padding: 2px 10px 2px 0; border-bottom: 1px solid var(--border); }
  .history .num { text-align: right; font-variant-numeric: tabular-nums; }
  .history tr.best td { font-weight: 600; }
  .row { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
  .own { display: grid; gap: 10px; border: 1px solid var(--border); border-radius: 8px; padding: 12px; margin-top: 8px; }
  .own p { margin: 0; }
  .own-list li { padding: 6px 0; display: flex; gap: 12px; }
  .sr-only { position: absolute; width: 1px; height: 1px; overflow: hidden; clip: rect(0 0 0 0); }
</style>
