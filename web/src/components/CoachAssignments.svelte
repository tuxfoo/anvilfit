<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Admins: who coaches whom. Pick a coach, then tick members (searched on the server) or a whole group. -->
<script lang="ts">
  import { intlLocale } from '../lib/i18n.svelte';
  import { api } from '../lib/api';

  interface Person { id: string; email: string; displayName: string }
  interface UserSummary extends Person { role: 'MEMBER' | 'COACH' | 'ADMIN'; disabled: boolean }
  interface Assignment { coach: Person; member: Person; createdAt: string; notify?: boolean }
  interface Group { id: string; name: string; members: number; createdBy: Person | null }

  let { coaches, assignments = $bindable() }: { coaches: UserSummary[]; assignments: Assignment[] } = $props();

  let coachId = $state('');
  let error = $state('');
  let message = $state('');
  let busy = $state(false);
  const name = (p: Person) => p.displayName || p.email;
  const countFor = (id: string) => assignments.filter((a) => a.coach.id === id).length;

  // Members already with this coach.
  const assigned = $derived(assignments.filter((a) => a.coach.id === coachId).map((a) => ({ ...a.member, notify: a.notify !== false })));
  /** New assignments: whether this coach is told about the members' entries (off for a coach who only helps out). */
  let notify = $state(true);
  const assignedIds = $derived(new Set(assigned.map((m) => m.id)));

  // Add: a server-side search over members, a page at a time.
  const PAGE = 20;
  let q = $state('');
  let offset = $state(0);
  let found = $state<{ total: number; users: UserSummary[] } | null>(null);
  let picked = $state<Record<string, boolean>>({});
  const pickedIds = $derived(Object.keys(picked).filter((id) => picked[id]));
  let seq = 0;
  let timer: ReturnType<typeof setTimeout> | undefined;
  $effect(() => {
    const params = new URLSearchParams({ q: q.trim(), role: 'member', status: 'active', limit: String(PAGE), offset: String(offset) });
    if (!coachId) return;
    clearTimeout(timer);
    timer = setTimeout(async () => {
      const s = ++seq;
      try { const r = await api.get<{ total: number; users: UserSummary[] }>(`/admin/users/search?${params}`); if (s === seq) found = r; }
      catch (e) { error = e instanceof Error ? e.message : 'Could not search'; }
    }, 200);
  });
  const selectable = $derived((found?.users ?? []).filter((u) => !assignedIds.has(u.id) && u.id !== coachId));
  const allPicked = $derived(selectable.length > 0 && selectable.every((u) => picked[u.id]));
  function pickAll(on: boolean) { for (const u of selectable) picked[u.id] = on; }

  let groups = $state<Group[]>([]);
  let groupId = $state('');
  api.get<Group[]>('/admin/groups').then((g) => (groups = g)).catch(() => {});

  // Remove: tick assigned members.
  let rq = $state('');
  let unpick = $state<Record<string, boolean>>({});
  const shownAssigned = $derived(assigned.filter((m) => `${m.displayName} ${m.email}`.toLowerCase().includes(rq.trim().toLowerCase())));
  const unpickIds = $derived(Object.keys(unpick).filter((id) => unpick[id] && assignedIds.has(id)));

  function chooseCoach(id: string) { coachId = id; picked = {}; unpick = {}; q = ''; rq = ''; offset = 0; found = null; message = ''; error = ''; }

  async function bulk(path: 'bulk' | 'remove' | 'notify', body: { memberIds?: string[]; groupIds?: string[]; notify?: boolean }, done: (n: number) => string) {
    busy = true; error = ''; message = '';
    try {
      const r = await api.post<{ changed: number; assignments: Assignment[] }>(`/admin/assignments/${path}`, { coachId, ...body });
      assignments = r.assignments;
      message = done(r.changed);
    } catch (e) { error = e instanceof Error ? e.message : 'Could not save'; }
    finally { busy = false; }
  }
  const plural = (n: number) => `${n} member${n === 1 ? '' : 's'}`;
  const coachName = $derived(coaches.find((c) => c.id === coachId)?.email ?? '');
  const addPicked = () => bulk('bulk', { memberIds: pickedIds, notify }, (n) => { picked = {}; return `Assigned ${plural(n)} to ${coachName}.`; });
  const addGroup = () => {
    const g = groups.find((x) => x.id === groupId);
    return bulk('bulk', { groupIds: [groupId], notify }, (n) => { groupId = ''; return n ? `Assigned ${plural(n)} from ${g?.name} to ${coachName}.` : `Everyone in ${g?.name} already has ${coachName}.`; });
  };
  const removePicked = () => bulk('remove', { memberIds: unpickIds }, (n) => { unpick = {}; return `Removed ${plural(n)} from ${coachName}.`; });
  const notifyPicked = (on: boolean) => bulk('notify', { memberIds: unpickIds, notify: on }, (n) => {
    unpick = {}; return `${coachName} is ${on ? 'now' : 'no longer'} told about ${plural(n)}' entries.`;
  });
</script>

<section class="card">
  <h2>Coach assignments</h2>
  <p class="small muted">A coach works only with the members assigned here: they see their data, comment, set tasks, and add check-ins and progress photos for them. Admins need an assignment too.</p>
  <p class="small muted">Several coaches can share members (say, every coach of a program does the first check-in). Leave "Notify" ticked for each member's main coach only: the others get the same access without being told about every entry. Coaches can change it for themselves on Members.</p>
  {#if !coaches.length}
    <p class="small">No coaches yet: set an account's role to Coach in Accounts.</p>
  {:else}
    <label class="coach">Coach
      <select value={coachId} onchange={(e) => chooseCoach(e.currentTarget.value)}>
        <option value="" disabled>Choose a coach…</option>
        {#each coaches as c (c.id)}<option value={c.id}>{name(c)} ({c.email}) · {countFor(c.id)} member{countFor(c.id) === 1 ? '' : 's'}</option>{/each}
      </select>
    </label>
    {#if error}<p class="error small" role="alert">{error}</p>{/if}
    {#if message}<p class="small" role="status">{message}</p>{/if}

    {#if coachId}
      <div class="panes">
        <div class="pane">
          <h3>Add members</h3>
          <input type="search" placeholder="Search members by name or email" bind:value={q} oninput={() => (offset = 0)} aria-label="Search members" />
          {#if found}
            <label class="check head"><input type="checkbox" checked={allPicked} disabled={!selectable.length} onchange={(e) => pickAll(e.currentTarget.checked)} /> Select all on this page</label>
            <ul class="list">
              {#each found.users as u (u.id)}
                {@const has = assignedIds.has(u.id)}
                <li><label class="check" class:muted={has}>
                  <input type="checkbox" disabled={has || u.id === coachId} checked={has || !!picked[u.id]} onchange={(e) => (picked[u.id] = e.currentTarget.checked)} />
                  <span>{name(u)} <span class="small muted">{u.email}{has ? ' · already assigned' : ''}</span></span>
                </label></li>
              {:else}<li class="small muted">No members match.</li>{/each}
            </ul>
            {#if found.total > PAGE}
              <div class="pager small">
                <span>{offset + 1}–{offset + found.users.length} of {found.total.toLocaleString(intlLocale())}</span>
                <button class="small-btn" disabled={offset === 0} onclick={() => (offset = Math.max(0, offset - PAGE))}>Previous</button>
                <button class="small-btn" disabled={offset + PAGE >= found.total} onclick={() => (offset += PAGE)}>Next</button>
              </div>
            {/if}
          {/if}
          <label class="check"><input type="checkbox" bind:checked={notify} /> Notify: tell this coach about these members' new entries and comments</label>
          <button class="primary" disabled={busy || !pickedIds.length} onclick={addPicked}>Assign {pickedIds.length || ''} selected</button>
          {#if groups.length}
            <div class="row group">
              <label class="grow">Or a whole group
                <select bind:value={groupId}>
                  <option value="">Choose a group…</option>
                  {#each groups as g (g.id)}<option value={g.id}>{g.name} · {g.members} member{g.members === 1 ? '' : 's'}{g.createdBy ? ` (${name(g.createdBy)})` : ''}</option>{/each}
                </select>
              </label>
              <button disabled={busy || !groupId} onclick={addGroup}>Assign group</button>
            </div>
          {/if}
        </div>

        <div class="pane">
          <h3>Assigned ({assigned.length})</h3>
          {#if assigned.length}
            {#if assigned.length > 8}<input type="search" placeholder="Filter" bind:value={rq} aria-label="Filter assigned members" />{/if}
            <ul class="list">
              {#each shownAssigned as m (m.id)}
                <li><label class="check"><input type="checkbox" checked={!!unpick[m.id]} onchange={(e) => (unpick[m.id] = e.currentTarget.checked)} />
                  <span>{name(m)} <span class="small muted">{m.email}{m.notify ? '' : ' · not notified'}</span></span></label></li>
              {/each}
            </ul>
            <div class="row wrap">
              <button disabled={busy || !unpickIds.length} onclick={() => notifyPicked(true)}>Notify</button>
              <button disabled={busy || !unpickIds.length} onclick={() => notifyPicked(false)}>Don't notify</button>
              <button class="danger" disabled={busy || !unpickIds.length} onclick={removePicked}>Remove {unpickIds.length || ''} selected</button>
            </div>
          {:else}
            <p class="small muted">No members yet.</p>
          {/if}
        </div>
      </div>
    {/if}
  {/if}
</section>

<style>
  .coach { display: block; max-width: 520px; margin: 8px 0; }
  .panes { display: grid; gap: 16px; grid-template-columns: repeat(auto-fit, minmax(300px, 1fr)); margin-top: 8px; }
  .pane { display: grid; gap: 8px; align-content: start; min-width: 0; border: 1px solid var(--border); border-radius: 8px; padding: 12px; }
  h3 { margin: 0; font-size: 1rem; }
  .list { list-style: none; padding: 0; margin: 0; max-height: 360px; overflow-y: auto; display: grid; gap: 2px; }
  .check { display: flex; gap: 8px; align-items: center; color: var(--text-primary); font-size: 0.9rem; }
  .check.muted { color: var(--text-secondary); }
  .head { border-bottom: 1px solid var(--border); padding-bottom: 4px; }
  .pager { display: flex; gap: 6px; align-items: center; justify-content: flex-end; }
  .group { align-items: end; margin-top: 4px; }
  .grow { flex: 1; min-width: 180px; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
  .wrap { flex-wrap: wrap; }
</style>
