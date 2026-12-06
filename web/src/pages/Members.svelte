<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- The members a coach is assigned to (by an admin). Viewing one shows their data, read-only. -->
<script lang="ts">
  import { api } from '../lib/api';
  import { duration, relativeTime } from '../lib/format';
  import { go } from '../lib/router.svelte';
  import { session, viewMember, type PersonRef } from '../lib/session.svelte';

  let members = $state<PersonRef[] | null>(null);
  let error = $state('');
  let q = $state('');
  api.get<PersonRef[]>('/coach/members').then((m) => (members = m)).catch((e) => (error = e instanceof Error ? e.message : 'Could not load'));

  interface Summary {
    member: PersonRef; from: string; to: string; tasksDone: number; tasksTotal: number; workouts: number | null; workoutMinutes: number | null;
    foodDays: number | null; avgSteps: number | null; lastEntry: string | null; notShared: string[];
  }
  let days = $state(7);
  let summaries = $state<Record<string, Summary>>({});
  $effect(() => {
    const d = days;
    api.get<Summary[]>(`/coach/overview?days=${d}`).then((list) => (summaries = Object.fromEntries(list.map((x) => [x.member.id, x])))).catch(() => {});
  });
  function facts(x: Summary): string[] {
    const out: string[] = [];
    if (x.tasksTotal) out.push(`Tasks ${x.tasksDone}/${x.tasksTotal}`);
    if (x.workouts != null) out.push(x.workouts ? `${x.workouts} workout${x.workouts > 1 ? 's' : ''} (${duration(x.workoutMinutes ?? 0)})` : 'No workouts');
    if (x.foodDays != null) out.push(`Food logged ${x.foodDays} of ${days} days`);
    if (x.avgSteps != null) out.push(`${x.avgSteps.toLocaleString()} steps a day`);
    out.push(x.lastEntry ? `Last entry ${relativeTime(x.lastEntry)}` : `Nothing logged in ${days} days`);
    return out;
  }
  const shown = $derived((members ?? []).filter((m) => `${m.displayName} ${m.email}`.toLowerCase().includes(q.trim().toLowerCase())));

  async function view(m: PersonRef) {
    error = '';
    try { await viewMember(m); go('today'); }
    catch (e) { error = e instanceof Error ? e.message : 'Could not open'; }
  }
</script>

<h1>Members</h1>
<p class="muted">
  Members an admin has assigned to you. You can view their data, read-only; you can't see anyone else's.
  {#if session.me?.isAdmin}As an admin you need an assignment too (Server admin → Coach assignments).{/if}
</p>
{#if error}<p class="error" role="alert">{error}</p>{/if}
<section class="card">
  {#if members == null}<p class="muted small">Loading…</p>
  {:else if !members.length}<p class="muted">No members are assigned to you yet. Ask your server's admin.</p>
  {:else}
    <div class="spread top">
      {#if members.length > 8}<label class="search">Search <input bind:value={q} placeholder="Name or email" /></label>{:else}<span></span>{/if}
      <div class="seg small" role="group" aria-label="Summary period">
        {#each [7, 30] as d}<button class:active={days === d} aria-pressed={days === d} onclick={() => (days = d)}>Last {d} days</button>{/each}
      </div>
    </div>
    <ul>
      {#each shown as m (m.id)}
        <li class="spread">
          <span class="who">
            <span><strong>{m.displayName || m.email}</strong>{#if m.displayName}<span class="small muted">{` · ${m.email}`}</span>{/if}</span>
            {#if summaries[m.id]}
              <span class="small facts">{facts(summaries[m.id]).join(' · ')}</span>
              {#if summaries[m.id].notShared.length}<span class="small muted">Not shared with coaches: {summaries[m.id].notShared.join(', ')}</span>{/if}
            {/if}
          </span>
          <span class="row">
            <button onclick={() => go('messages', { to: m.id })}>Message</button>
            <button onclick={() => go('coaching', { tab: 'tasks', to: `m:${m.id}` })}>Give a task</button>
            <button class="primary" onclick={() => view(m)}>View data</button>
          </span>
        </li>
      {/each}
    </ul>
  {/if}
</section>

{#if members?.length}
  <p class="small muted more">Announcements, tasks and groups are on <a href="#/coaching">Coaching</a>.</p>
{/if}

<style>
  ul { list-style: none; padding: 0; margin: 0; display: grid; }
  li { padding: 10px 0; border-top: 1px solid var(--border); gap: 12px; }
  li:first-child { border-top: 0; }
  .search { display: block; max-width: 320px; margin-bottom: 8px; }
  .top { margin-bottom: 4px; align-items: end; }
  .who { display: grid; gap: 2px; }
  .facts { color: var(--text-secondary); }
  .more { margin-top: 12px; }
  .seg { display: flex; gap: 0; }
  .seg button { border-radius: 0; padding: 4px 10px; }
  .seg button:first-child { border-radius: 6px 0 0 6px; }
  .seg button:last-child { border-radius: 0 6px 6px 0; border-left: 0; }
  .seg button.active { background: var(--surface-2); font-weight: 600; }
</style>
