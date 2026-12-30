<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Admins: who coaches whom. Pick a coach, then tick members (searched on the server) or a whole group. -->
<script lang="ts">
  import { keepDraft } from '../lib/recovery.svelte';
  import Resource from './Resource.svelte';
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';

  interface Person { id: string; email: string; displayName: string }
  interface UserSummary extends Person { role: 'MEMBER' | 'COACH' | 'ADMIN'; disabled: boolean }
  interface Assignment { coach: Person; member: Person; createdAt: string; notify?: boolean }
  interface Group { id: string; name: string; members: number; coaches: Person[] }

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
  let attempt = $state(0);
  let timer: ReturnType<typeof setTimeout> | undefined;
  $effect(() => {
    void attempt;
    const params = new URLSearchParams({ q: q.trim(), role: 'member', status: 'active', limit: String(PAGE), offset: String(offset) });
    if (!coachId) return;
    clearTimeout(timer);
    timer = setTimeout(async () => {
      const s = ++seq;
      try { const r = await api.get<{ total: number; users: UserSummary[] }>(`/admin/users/search?${params}`); if (s === seq) found = r; }
      catch (e) { if (s === seq) error = e instanceof Error ? e.message : t('assignments.couldNotSearch'); }
    }, 200);
    return () => { ++seq; clearTimeout(timer); };
  });
  const selectable = $derived((found?.users ?? []).filter((u) => !assignedIds.has(u.id) && u.id !== coachId));
  const allPicked = $derived(selectable.length > 0 && selectable.every((u) => picked[u.id]));
  function pickAll(on: boolean) { for (const u of selectable) picked[u.id] = on; }

  let groups = $state<Group[]>([]);
  let groupId = $state('');

  // Remove: tick assigned members.
  let rq = $state('');
  let unpick = $state<Record<string, boolean>>({});
  const shownAssigned = $derived(assigned.filter((m) => `${m.displayName} ${m.email}`.toLowerCase().includes(rq.trim().toLowerCase())));
  const unpickIds = $derived(Object.keys(unpick).filter((id) => unpick[id] && assignedIds.has(id)));

  function chooseCoach(id: string) { coachId = id; groupId = ''; picked = {}; unpick = {}; q = ''; rq = ''; offset = 0; found = null; message = ''; error = ''; }

  async function bulk(path: 'bulk' | 'remove' | 'notify', body: { memberIds?: string[]; groupIds?: string[]; notify?: boolean }, done: (n: number) => string) {
    if (busy) return;
    busy = true; error = ''; message = '';
    try {
      const r = await api.post<{ changed: number; assignments: Assignment[] }>(`/admin/assignments/${path}`, { coachId, ...body });
      assignments = r.assignments;
      message = done(r.changed);
    } catch (e) { error = e instanceof Error ? e.message : t('common.couldNotSave'); }
    finally { busy = false; }
  }
  const plural = (n: number) => t('assignments.members', { count: n });
  const coachName = $derived(coaches.find((c) => c.id === coachId)?.email ?? '');
  const addPicked = () => bulk('bulk', { memberIds: pickedIds, notify }, (n) => { picked = {}; return t('assignments.assigned', { members: plural(n), coach: coachName }); });
  const addGroup = () => {
    const g = groups.find((x) => x.id === groupId);
    return bulk('bulk', { groupIds: [groupId], notify }, (n) => { groupId = ''; return n ? t('assignments.assignedGroup', { members: plural(n), group: g?.name ?? '', coach: coachName }) : t('assignments.allHave', { group: g?.name ?? '', coach: coachName }); });
  };
  const removePicked = () => confirm(t('assignments.confirmRemove', { count: unpickIds.length, coach: coachName })) && bulk('remove', { memberIds: unpickIds }, (n) => { unpick = {}; return t('assignments.removed', { members: plural(n), coach: coachName }); });
  const notifyPicked = (on: boolean) => bulk('notify', { memberIds: unpickIds, notify: on }, (n) => {
    unpick = {}; return t(on ? 'assignments.nowTold' : 'assignments.noLongerTold', { coach: coachName, members: plural(n) });
  });

  keepDraft('CoachAssignments', () => pickedIds.length || unpickIds.length || groupId ? { coachId, picked, unpick, notify, groupId } : undefined, (draft) => {
    ({ coachId, picked, unpick, notify, groupId } = draft);
  });
</script>

<Resource read={() => api.get<Group[]>('/admin/groups')} apply={(g) => { groups = g; }} />

<section class="card">
  <h2>{t('assignments.coachAssignments')}</h2>
  <p class="small muted">{t('assignments.coachWorksOnlyMembers')}</p>
  <p class="small muted">{t('assignments.severalCoachesCanShare')}</p>
  {#if !coaches.length}
    <p class="small">{t('assignments.noCoachesYetSet')}</p>
  {:else}
    <label class="coach">{t('assignments.coach')}
      <select value={coachId} onchange={(e) => chooseCoach(e.currentTarget.value)}>
        <option value="" disabled>{t('assignments.chooseCoach')}</option>
        {#each coaches as c (c.id)}<option value={c.id}>{t('assignments.coachOption', { name: name(c), email: c.email, members: t('common.members', { count: countFor(c.id) }) })}</option>{/each}
      </select>
    </label>
    {#if error}<p class="error small" role="alert">{error} <button type="button" onclick={() => { error = ''; attempt++; }}>{t('common.reload')}</button></p>{/if}
    <p class="small" role="status" class:sr-only={!message}>{message}</p>

    {#if coachId}
      <div class="panes">
        <div class="pane">
          <h3>{t('assignments.addMembers')}</h3>
          <input type="search" placeholder={t('assignments.searchMembersNameEmail')} bind:value={q} oninput={() => (offset = 0)} aria-label={t('assignments.searchMembers')} />
          {#if found}
            <label class="check head"><input type="checkbox" checked={allPicked} disabled={!selectable.length} onchange={(e) => pickAll(e.currentTarget.checked)} /> {t('assignments.selectAllPage')}</label>
            <ul class="list">
              {#each found.users as u (u.id)}
                {@const has = assignedIds.has(u.id)}
                <li><label class="check" class:muted={has}>
                  <input type="checkbox" disabled={has || u.id === coachId} checked={has || !!picked[u.id]} onchange={(e) => (picked[u.id] = e.currentTarget.checked)} />
                  <span>{name(u)} <span class="small muted">{u.email}{has ? ` · ${t('assignments.alreadyAssigned')}` : ''}</span></span>
                </label></li>
              {:else}<li class="small muted">{t('assignments.noMembersMatch')}</li>{/each}
            </ul>
            {#if found.total > PAGE}
              <div class="pager small">
                <span>{t('common.rangeOf', { first: offset + 1, last: offset + found.users.length, total: found.total })}</span>
                <button class="small-btn" disabled={offset === 0} onclick={() => (offset = Math.max(0, offset - PAGE))}>{t('assignments.previous')}</button>
                <button class="small-btn" disabled={offset + PAGE >= found.total} onclick={() => (offset += PAGE)}>{t('assignments.next')}</button>
              </div>
            {/if}
          {/if}
          <label class="check"><input type="checkbox" bind:checked={notify} /> {t('assignments.notifyTellCoachAbout')}</label>
          <button class="primary" disabled={busy || !pickedIds.length} onclick={addPicked}>{pickedIds.length ? t('assignments.assignSelected', { count: pickedIds.length }) : t('assignments.assignNone')}</button>
          {#if groups.length}
            <div class="row group">
              <label class="grow">{t('assignments.wholeGroup')}
                <select bind:value={groupId}>
                  <option value="">{t('assignments.chooseGroup')}</option>
                  {#each groups as g (g.id)}<option value={g.id}>{((s) => g.coaches.length ? t('assignments.coachedBy', { text: s, names: g.coaches.map(name).join(', ') }) : s)(t('assignments.groupOption', { name: g.name, members: t('common.members', { count: g.members }) }))}</option>{/each}
                </select>
              </label>
              <button disabled={busy || !groupId} onclick={addGroup}>{t('assignments.assignGroup')}</button>
            </div>
          {/if}
        </div>

        <div class="pane">
          <h3>{t('assignments.assigned2', { count: assigned.length })}</h3>
          {#if assigned.length}
            {#if assigned.length > 8}<input type="search" placeholder={t('assignments.filter')} bind:value={rq} aria-label={t('assignments.filterAssignedMembers')} />{/if}
            <ul class="list">
              {#each shownAssigned as m (m.id)}
                <li><label class="check"><input type="checkbox" checked={!!unpick[m.id]} onchange={(e) => (unpick[m.id] = e.currentTarget.checked)} />
                  <span>{name(m)} <span class="small muted">{m.email}{m.notify ? '' : ` · ${t('assignments.notNotified')}`}</span></span></label></li>
              {/each}
            </ul>
            <div class="row wrap">
              <button disabled={busy || !unpickIds.length} onclick={() => notifyPicked(true)}>{t('assignments.notify')}</button>
              <button disabled={busy || !unpickIds.length} onclick={() => notifyPicked(false)}>{t('assignments.dontNotify')}</button>
              <button class="danger" disabled={busy || !unpickIds.length} onclick={removePicked}>{unpickIds.length ? t('assignments.removeSelected', { count: unpickIds.length }) : t('assignments.removeNone')}</button>
            </div>
          {:else}
            <p class="small muted">{t('assignments.noMembersYet')}</p>
          {/if}
        </div>
      </div>
    {/if}
  {/if}
</section>

<style>
  .coach { display: block; max-width: 520px; margin: 8px 0; }
  .coach select { display: block; width: 100%; max-width: 100%; }
  .panes { display: grid; gap: 16px; grid-template-columns: repeat(auto-fit, minmax(min(100%, 300px), 1fr)); margin-top: 8px; }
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
