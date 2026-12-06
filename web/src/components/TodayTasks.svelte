<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- The day's tasks from coaches: tick them off and talk about them. Coaches viewing a member see them read-only (and can comment). -->
<script lang="ts">
  import { api } from '../lib/api';
  import { renderMarkdown } from '../lib/markdown';
  import { session } from '../lib/session.svelte';
  import { autoLabel, type TaskDay } from '../lib/tasks';
  import type { ThreadCount } from '../lib/comments';
  import CommentThread from './CommentThread.svelte';
  import CommentBadge from './CommentBadge.svelte';

  let { date }: { date: string } = $props();
  let items = $state<TaskDay[]>([]);
  let counts = $state<Record<string, ThreadCount>>({});
  let open = $state<string | null>(null);
  let error = $state('');
  const viewing = $derived(session.viewing);

  async function load() {
    try {
      items = await api.get<TaskDay[]>(`/tasks/day?date=${date}`);
      loadCounts();
    } catch (e) { error = e instanceof Error ? e.message : 'Could not load tasks'; }
  }
  async function loadCounts() {
    counts = items.length ? await api.get<Record<string, ThreadCount>>(`/comments/counts?records=${items.map((i) => i.id).join(',')}`).catch(() => ({})) : {};
  }
  $effect(() => { void date; load(); });

  async function toggle(t: TaskDay) {
    error = '';
    try { await api.post(`/tasks/${t.id}/done`, { done: !t.done }); await load(); }
    catch (e) { error = e instanceof Error ? e.message : 'Could not save'; }
  }
  const doneCount = $derived(items.filter((i) => i.done).length);
</script>

{#if items.length}
  <section class="card tasks" aria-labelledby="tasks-h">
    <div class="spread">
      <h2 id="tasks-h">Tasks</h2>
      <span class="small muted">{doneCount} of {items.length} done</span>
    </div>
    <ul>
      {#each items as t (t.id)}
        <li class:done={t.done}>
          <label class="check">
            <input type="checkbox" checked={t.done} disabled={!!viewing || t.auto} onchange={() => toggle(t)} />
            <span class="title">{t.task.title}</span>
          </label>
          <div class="meta small muted">
            {#if (t.streak ?? 0) > 1}<span class="streak">{t.streak} days in a row</span>{' · '}{/if}From {t.task.createdBy?.displayName || t.task.createdBy?.email || 'a coach'}{t.task.group ? ` · ${t.task.group.name}` : ''}
            {#if t.task.auto}· {t.auto ? 'done automatically' : autoLabel(t.task.auto)}{#if t.task.auto.kind === 'steps' && t.progress != null}{` (${t.progress.toLocaleString()} so far)`}{/if}{/if}
          </div>
          {#if t.task.details}<div class="md small">{@html renderMarkdown(t.task.details)}</div>{/if}
          <button class="link small" aria-expanded={open === t.id} onclick={() => (open = open === t.id ? null : t.id)}>
            {open === t.id ? 'Hide comments' : 'Comments'}<CommentBadge count={counts[t.id]} />
          </button>
          {#if open === t.id}<CommentThread recordId={t.id} onchange={loadCounts} />{/if}
        </li>
      {/each}
    </ul>
    {#if error}<p class="error small" role="alert">{error}</p>{/if}
  </section>
{/if}

<style>
  .tasks { margin: 16px 0; }
  ul { list-style: none; padding: 0; margin: 8px 0 0; display: grid; gap: 4px; }
  li { border-top: 1px solid var(--border); padding: 10px 0 6px; display: grid; gap: 4px; }
  .check { display: flex; gap: 10px; align-items: center; cursor: pointer; }
  .check input { width: 18px; height: 18px; accent-color: var(--accent); }
  .title { font-weight: 600; }
  .streak { color: var(--good-text); font-weight: 600; }
  li.done .title { text-decoration: line-through; color: var(--text-secondary); }
  .meta, .md { padding-left: 28px; }
  .md :global(p) { margin: 0.2em 0; }
  .link { justify-self: start; margin-left: 28px; border: 0; background: none; padding: 0; color: var(--accent-text); cursor: pointer; }
  li :global(.thread) { margin-left: 28px; }
</style>
