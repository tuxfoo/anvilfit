<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- A coach's groups of members, for giving tasks to several members at once. -->
<script lang="ts">
  import { api } from '../lib/api';
  import type { PersonRef } from '../lib/session.svelte';
  import type { Group } from '../lib/tasks';

  let { members, groups = $bindable([]) }: { members: PersonRef[]; groups?: Group[] } = $props();
  let editing = $state<{ id: string | null; name: string; memberIds: string[] } | null>(null);
  let error = $state('');
  let busy = $state(false);
  // Announcements: the group being posted to, and its recent posts.
  interface Post { id: string; body: string; createdAt: string }
  let posting = $state<string | null>(null);
  let postBody = $state('');
  let posts = $state<Record<string, Post[]>>({});
  async function openPosts(g: Group) {
    posting = posting === g.id ? null : g.id; postBody = '';
    if (posting) posts[g.id] = await api.get<Post[]>(`/coach/groups/${g.id}/posts`).catch(() => []);
  }
  async function sendPost(e: SubmitEvent, g: Group) {
    e.preventDefault();
    busy = true; error = '';
    try {
      await api.post(`/coach/groups/${g.id}/posts`, { body: postBody });
      postBody = '';
      posts[g.id] = await api.get<Post[]>(`/coach/groups/${g.id}/posts`);
    } catch (err) { error = err instanceof Error ? err.message : 'Could not post'; }
    finally { busy = false; }
  }
  async function deletePost(g: Group, p: Post) {
    if (!confirm('Delete this announcement?')) return;
    await api.del(`/coach/posts/${p.id}`).catch(() => {});
    posts[g.id] = (posts[g.id] ?? []).filter((x) => x.id !== p.id);
  }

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
            <button class="small-btn" aria-expanded={posting === g.id} onclick={() => openPosts(g)}>Announce</button>
            <button class="small-btn" onclick={() => (editing = { id: g.id, name: g.name, memberIds: g.members.map((m) => m.id) })}>Edit</button>
            <button class="small-btn danger" onclick={() => remove(g)}>Delete</button>
          </span>
        </li>
        {#if posting === g.id}
          <li class="posts">
            <form onsubmit={(e) => sendPost(e, g)}>
              <textarea bind:value={postBody} rows="2" maxlength="4000" placeholder={`Announcement to ${g.name} (Markdown). Members reply to you privately.`} aria-label="Announcement"></textarea>
              <div><button class="primary" disabled={busy || !postBody.trim()}>Post to {g.members.length} member{g.members.length === 1 ? '' : 's'}</button></div>
            </form>
            {#each posts[g.id] ?? [] as p (p.id)}
              <div class="post small"><span>{p.body}</span><span class="muted">{new Date(p.createdAt).toLocaleDateString()}</span><button class="link danger" onclick={() => deletePost(g, p)}>Delete</button></div>
            {/each}
          </li>
        {/if}
      {/each}
    </ul>
  {:else if !editing}
    <p class="small muted">Group members to give them tasks together.</p>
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
  .posts { display: grid; gap: 6px; }
  .posts form { display: grid; gap: 6px; }
  .posts textarea { width: 100%; font: inherit; }
  .post { display: grid; grid-template-columns: 1fr auto auto; gap: 8px; align-items: baseline; }
  .link { border: 0; background: none; padding: 0; cursor: pointer; color: var(--danger); }
</style>
