<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- A coach's groups of members, for giving tasks and announcements to several members at once. A group can
     have several coaches (e.g. a gym's program): any of them edits it and runs its chat; only the one who
     made it deletes it, and the others can leave. -->
<script lang="ts">
  import { api } from '../lib/api';
  import { session, type PersonRef } from '../lib/session.svelte';
  import type { Group } from '../lib/tasks';
  import { go } from '../lib/router.svelte';

  let { members, groups = $bindable([]), onannounce, ontask }: {
    members: PersonRef[]; groups?: Group[]; onannounce?: (g: Group) => void; ontask?: (g: Group) => void;
  } = $props();
  let editing = $state<{ id: string | null; name: string; memberIds: string[]; coachIds: string[]; owner: string | null; others: PersonRef[] } | null>(null);
  let staff = $state<PersonRef[]>([]);
  const me = () => session.me?.userId ?? '';
  const who = (p: PersonRef) => p.displayName || p.email || 'A member';
  const mine = (g: Group) => !g.createdBy || g.createdBy.id === me();
  async function edit(g: Group | null) {
    editing = g
      ? { id: g.id, name: g.name, memberIds: g.members.map((m) => m.id), coachIds: (g.coaches ?? []).map((c) => c.id), owner: g.createdBy?.id ?? null,
          others: g.members.filter((m) => !members.some((x) => x.id === m.id)) }
      : { id: null, name: '', memberIds: [], coachIds: [], owner: me(), others: [] };
    if (!staff.length) staff = await api.get<PersonRef[]>('/coach/coaches').catch(() => []);
  }
  async function leave(g: Group) {
    if (!confirm(`Stop coaching "${g.name}"? You won't see it or its chat any more; your members stay assigned to you.`)) return;
    try { groups = await api.post<Group[]>(`/coach/groups/${g.id}/leave`, {}); } catch (err) { error = err instanceof Error ? err.message : 'Could not leave'; }
  }
  let error = $state('');
  let busy = $state(false);
  async function load() { groups = await api.get<Group[]>('/coach/groups').catch(() => groups); }
  load();

  async function save(e: SubmitEvent) {
    e.preventDefault();
    if (!editing) return;
    busy = true; error = '';
    try {
      const body = { name: editing.name, memberIds: editing.memberIds, coachIds: editing.coachIds };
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
  const toggleCoach = (id: string) => {
    if (!editing) return;
    editing.coachIds = editing.coachIds.includes(id) ? editing.coachIds.filter((x) => x !== id) : [...editing.coachIds, id];
  };
</script>

<section class="card">
  <div class="spread">
    <h2>Groups</h2>
    {#if !editing}<button onclick={() => edit(null)} disabled={!members.length}>New group</button>{/if}
  </div>
  {#if editing}
    <form class="edit" onsubmit={save}>
      <label>Name <input bind:value={editing.name} maxlength="80" required placeholder="e.g. 12-week program, January" /></label>
      <fieldset>
        <legend class="small">Members</legend>
        {#each members as m (m.id)}
          <label class="row small"><input type="checkbox" checked={editing.memberIds.includes(m.id)} onchange={() => toggle(m.id)} /> {m.displayName || m.email}</label>
        {/each}
        {#each editing.others as m (m.id)}
          <label class="row small" title="Added by another coach of the group"><input type="checkbox" checked={editing.memberIds.includes(m.id)} onchange={() => toggle(m.id)} /> {who(m)} <span class="muted">(another coach's member)</span></label>
        {/each}
      </fieldset>
      {#if staff.some((s) => s.id !== editing?.owner)}
        <fieldset>
          <legend class="small">Other coaches</legend>
          <p class="small muted">Every coach of the group sees, edits and follows the progress of its tasks and announcements, edits the group and runs its chat, so one can cover for another. They work with the members assigned to them.</p>
          {#each staff.filter((s) => s.id !== editing?.owner) as s (s.id)}
            <label class="row small"><input type="checkbox" checked={editing.coachIds.includes(s.id)} onchange={() => toggleCoach(s.id)} /> {s.displayName || s.email}{s.id === me() ? ' (you)' : ''}</label>
          {/each}
        </fieldset>
      {/if}
      <div class="row"><button type="button" onclick={() => (editing = null)}>Cancel</button><button class="primary" disabled={busy}>Save group</button></div>
    </form>
  {/if}
  {#if groups.length}
    <ul>
      {#each groups as g (g.id)}
        <li class="spread">
          <span><strong>{g.name}</strong> <span class="small muted">{g.members.length} member{g.members.length === 1 ? '' : 's'}{g.members.length ? `: ${g.members.map(who).join(', ')}` : ''}</span>
            {#if g.coaches?.length || !mine(g)}<br /><span class="small muted">Coaches: {[g.createdBy, ...(g.coaches ?? [])].filter((c): c is PersonRef => !!c).map((c) => c.id === me() ? 'you' : who(c)).join(', ')}</span>{/if}
          </span>
          <span class="row">
            {#if onannounce}<button class="small-btn" onclick={() => onannounce(g)}>Announce</button>{/if}
            {#if ontask}<button class="small-btn" onclick={() => ontask(g)}>Give a task</button>{/if}
            {#if g.chatEnabled}
              <button class="small-btn" onclick={() => go('groups', { g: g.id })}>Open chat</button>
              <button class="small-btn" onclick={() => setChat(g, false)}>Turn off chat</button>
            {:else}
              <button class="small-btn" onclick={() => setChat(g, true)} title="Members and coaches of the group can post, comment and react; coaches can delete anything">Turn on chat</button>
            {/if}
            <button class="small-btn" onclick={() => edit(g)}>Edit</button>
            {#if mine(g)}<button class="small-btn danger" onclick={() => remove(g)}>Delete</button>
            {:else}<button class="small-btn" onclick={() => leave(g)}>Leave</button>{/if}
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
