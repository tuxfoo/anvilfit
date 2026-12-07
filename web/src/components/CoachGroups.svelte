<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- A coach's groups of members, for giving tasks and announcements to several members at once. -->
<script lang="ts">
  import { api } from '../lib/api';
  import type { PersonRef } from '../lib/session.svelte';
  import type { Group } from '../lib/tasks';
  import { go } from '../lib/router.svelte';

  let { members, groups = $bindable([]), onannounce, ontask }: {
    members: PersonRef[]; groups?: Group[]; onannounce?: (g: Group) => void; ontask?: (g: Group) => void;
  } = $props();
  let editing = $state<{ id: string | null; name: string; memberIds: string[] } | null>(null);
  let error = $state('');
  let busy = $state(false);
  async function load() { groups = await api.get<Group[]>('/coach/groups').catch(() => groups); }
  load();

  async function save(e: SubmitEvent) {
    e.preventDefault();
    if (!editing) return;
    busy = true; error = '';
    try {
      const body = { name: editing.name, memberIds: editing.memberIds };
      if (editing.id) await api.put(`/coach/groups/${editing.id}`, body); else await api.post('/coach/groups', body);
      editing = null; await load();
    } catch (err) { error = err instanceof Error ? err.message : 'Could not save'; }
    finally { busy = false; }
  }
  async function remove(g: Group) {
    if (!confirm(`Delete the group "${g.name}"? Its tasks are deleted too.`)) return;
    try { await api.del(`/coach/groups/${g.id}`); await load(); } catch (err) { error = err instanceof Error ? err.message : 'Could not delete'; }
  }
  async function setChat(g: Group, enabled: boolean) {
    if (!enabled && !confirm(`Turn off the chat for "${g.name}"? Members won't see it any more; posts are kept if you turn it back on.`)) return;
    try { groups = await api.put<Group[]>(`/coach/groups/${g.id}/chat`, { enabled }); } catch (err) { error = err instanceof Error ? err.message : 'Could not change the chat'; }
  }
  const toggle = (id: string) => {
    if (!editing) return;
    editing.memberIds = editing.memberIds.includes(id) ? editing.memberIds.filter((x) => x !== id) : [...editing.memberIds, id];
  };
</script>

<section class="card">
  <div class="spread">
    <h2>Groups</h2>
    {#if !editing}<button onclick={() => (editing = { id: null, name: '', memberIds: [] })} disabled={!members.length}>New group</button>{/if}
  </div>
  {#if editing}
    <form class="edit" onsubmit={save}>
      <label>Name <input bind:value={editing.name} maxlength="80" required placeholder="e.g. 12-week program, January" /></label>
      <fieldset>
        <legend class="small">Members</legend>
        {#each members as m (m.id)}
          <label class="row small"><input type="checkbox" checked={editing.memberIds.includes(m.id)} onchange={() => toggle(m.id)} /> {m.displayName || m.email}</label>
        {/each}
      </fieldset>
      <div class="row"><button type="button" onclick={() => (editing = null)}>Cancel</button><button class="primary" disabled={busy}>Save group</button></div>
    </form>
  {/if}
  {#if groups.length}
    <ul>
      {#each groups as g (g.id)}
        <li class="spread">
          <span><strong>{g.name}</strong> <span class="small muted">{g.members.length} member{g.members.length === 1 ? '' : 's'}{g.members.length ? `: ${g.members.map((m) => m.displayName || m.email).join(', ')}` : ''}</span></span>
          <span class="row">
            {#if onannounce}<button class="small-btn" onclick={() => onannounce(g)}>Announce</button>{/if}
            {#if ontask}<button class="small-btn" onclick={() => ontask(g)}>Give a task</button>{/if}
            {#if g.chatEnabled}
              <button class="small-btn" onclick={() => go('groups', { g: g.id })}>Open chat</button>
              <button class="small-btn" onclick={() => setChat(g, false)}>Turn off chat</button>
            {:else}
              <button class="small-btn" onclick={() => setChat(g, true)} title="Members of the group can post, comment and react; you can delete anything">Turn on chat</button>
            {/if}
            <button class="small-btn" onclick={() => (editing = { id: g.id, name: g.name, memberIds: g.members.map((m) => m.id) })}>Edit</button>
            <button class="small-btn danger" onclick={() => remove(g)}>Delete</button>
          </span>
        </li>
      {/each}
    </ul>
  {:else if !editing}
    <p class="small muted">Group members to give them tasks and announcements together, or to give them a group chat.</p>
  {/if}
  {#if error}<p class="error small" role="alert">{error}</p>{/if}
</section>

<style>
  section { margin-top: 16px; }
  .edit { display: grid; gap: 10px; margin: 8px 0; max-width: 520px; }
  fieldset { border: 1px solid var(--border); border-radius: 8px; display: grid; gap: 4px; max-height: 220px; overflow: auto; }
  ul { list-style: none; padding: 0; margin: 8px 0 0; }
  li { border-top: 1px solid var(--border); padding: 8px 0; gap: 12px; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
</style>
