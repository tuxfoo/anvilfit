<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- The members a coach is assigned to (by an admin). Viewing one shows their data, read-only. -->
<script lang="ts">
  import { api } from '../lib/api';
  import { go } from '../lib/router.svelte';
  import { session, viewMember, type PersonRef } from '../lib/session.svelte';
  import CoachGroups from '../components/CoachGroups.svelte';
  import CoachTasks from '../components/CoachTasks.svelte';
  import type { Group } from '../lib/tasks';

  let groups = $state<Group[]>([]);

  let members = $state<PersonRef[] | null>(null);
  let error = $state('');
  let q = $state('');
  api.get<PersonRef[]>('/coach/members').then((m) => (members = m)).catch((e) => (error = e instanceof Error ? e.message : 'Could not load'));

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
    {#if members.length > 8}<label class="search">Search <input bind:value={q} placeholder="Name or email" /></label>{/if}
    <ul>
      {#each shown as m (m.id)}
        <li class="spread">
          <span><strong>{m.displayName || m.email}</strong>{#if m.displayName}<span class="small muted">{` · ${m.email}`}</span>{/if}</span>
          <span class="row"><button onclick={() => go('messages', { to: m.id })}>Message</button><button class="primary" onclick={() => view(m)}>View data</button></span>
        </li>
      {/each}
    </ul>
  {/if}
</section>

{#if members?.length}
  <CoachTasks {members} {groups} />
  <CoachGroups {members} bind:groups />
{/if}

<style>
  ul { list-style: none; padding: 0; margin: 0; display: grid; }
  li { padding: 10px 0; border-top: 1px solid var(--border); gap: 12px; }
  li:first-child { border-top: 0; }
  .search { display: block; max-width: 320px; margin-bottom: 8px; }
</style>
