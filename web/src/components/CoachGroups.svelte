<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Groups of members, for giving tasks and announcements to several members at once. A group's coaches are
     the people ticked as its coaches (who made it doesn't matter): each works with all its members as if
     assigned to them, edits or deletes it, runs its chat, and can leave. Admins see every group and can
     edit or delete any, with any member, without coaching it; they coach one only by adding themselves. -->
<script lang="ts">
  import { keepDraft } from '../lib/recovery.svelte';
  import { focusOnOpen } from '../lib/focus';
  import Avatar from '../components/Avatar.svelte';
  import { latestOnly } from '../lib/latest';
  import { onceWhileBusy } from '../lib/resilience';
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { session, type PersonRef } from '../lib/session.svelte';
  import type { Group } from '../lib/tasks';
  import { go } from '../lib/router.svelte';

  let { members, groups = $bindable([]), onannounce, ontask }: {
    members: PersonRef[]; groups?: Group[]; onannounce?: (g: Group) => void; ontask?: (g: Group) => void;
  } = $props();
  let editing = $state<{ id: string | null; name: string; memberIds: string[]; coachIds: string[]; others: PersonRef[] } | null>(null);
  let staff = $state<PersonRef[]>([]);
  const me = () => session.me?.userId ?? '';
  const who = (p: PersonRef) => p.displayName || p.email || t('common.member');
  const isAdmin = $derived(!!session.me?.isAdmin);
  /** One of its coaches: an admin can look after a group without coaching it. */
  const coaching = (g: Group) => (g.coaches ?? []).some((c) => c.id === me());
  let everyone = $state<PersonRef[]>([]);
  /** Who can be put in a group: members assigned to me, or for an admin every member. */
  const pickable = $derived(isAdmin && everyone.length ? everyone : members);
  const editGate = latestOnly();
  async function edit(g: Group | null, restored?: NonNullable<typeof editing>) {
    const run = editGate.start();
    if (isAdmin && !everyone.length) {
      const people = (await api.get<(PersonRef & { role: string; disabled?: boolean })[]>('/admin/users').catch((e) => { if (!editGate.stale(run)) error = e.message; return []; }))
        .filter((u) => u.role === 'MEMBER' && !u.disabled).map((u) => ({ id: u.id, email: u.email, displayName: u.displayName, picture: u.picture }));
      if (editGate.stale(run)) return;
      everyone = people;
    }
    editing = restored ?? (g
      ? { id: g.id, name: g.name, memberIds: g.members.map((m) => m.id), coachIds: (g.coaches ?? []).map((c) => c.id),
          others: g.members.filter((m) => !pickable.some((x) => x.id === m.id)) }
      // A coach making a group coaches it (the server insists); an admin chooses.
      : { id: null, name: '', memberIds: [], coachIds: isAdmin ? [] : [me()], others: [] });
    if (!staff.length) {
      try {
        const coaches = await api.get<PersonRef[]>('/coach/coaches');
        if (!editGate.stale(run)) staff = coaches;
      } catch (e) { if (!editGate.stale(run)) error = e instanceof Error ? e.message : t('common.somethingWrong'); }
    }
  }
  const leave = onceWhileBusy(async (g: Group) => {
    if (!confirm(t('coachGroups.confirmLeave', { name: g.name }))) return;
    try { groups = await api.post<Group[]>(`/coach/groups/${g.id}/leave`, {}); } catch (err) { error = err instanceof Error ? err.message : t('coachGroups.couldNotLeave'); }
  });
  let error = $state('');
  let busy = $state(false);
  const gate = latestOnly();
  async function load() {
    const run = gate.start();
    try {
      const data = await api.get<Group[]>('/coach/groups');
      if (gate.stale(run)) return;
      groups = data;
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : t('common.somethingWrong'); }
  }
  load();

  async function save(e: SubmitEvent) {
    e.preventDefault();
    if (!editing) return;
    if (busy) return;
    busy = true; error = '';
    try {
      const body = { name: editing.name, memberIds: editing.memberIds, coachIds: editing.coachIds };
      if (editing.id) await api.put(`/coach/groups/${editing.id}`, body); else await api.post('/coach/groups', body);
      editing = null; await load();
    } catch (err) { error = err instanceof Error ? err.message : t('common.couldNotSave'); }
    finally { busy = false; }
  }
  const remove = onceWhileBusy(async (g: Group) => {
    if (!confirm(t('coachGroups.confirmDelete', { name: g.name }))) return;
    try { await api.del(`/coach/groups/${g.id}`); await load(); } catch (err) { error = err instanceof Error ? err.message : t('common.couldNotDelete'); }
  });
  const setChat = onceWhileBusy(async (g: Group, enabled: boolean) => {
    if (!enabled && !confirm(t('coachGroups.confirmChatOff', { name: g.name }))) return;
    try { groups = await api.put<Group[]>(`/coach/groups/${g.id}/chat`, { enabled }); } catch (err) { error = err instanceof Error ? err.message : t('coachGroups.couldNotChangeChat'); }
  });
  const toggle = (id: string) => {
    if (!editing) return;
    editing.memberIds = editing.memberIds.includes(id) ? editing.memberIds.filter((x) => x !== id) : [...editing.memberIds, id];
  };
  const toggleCoach = (id: string) => {
    if (!editing) return;
    editing.coachIds = editing.coachIds.includes(id) ? editing.coachIds.filter((x) => x !== id) : [...editing.coachIds, id];
  };

  keepDraft('CoachGroups', () => editing ? { editing } : undefined, (draft) => {
    ({ editing } = draft);
    if (editing) edit(null, editing);
  });
</script>

<section class="card">
  <div class="spread">
    <h2>{t('coachGroups.groups')}</h2>
    {#if !editing}<button onclick={() => edit(null)}>{t('coachGroups.newGroup')}</button>{/if}
  </div>
  {#if editing}
    <form class="edit" onsubmit={save}>
      <label>{t('coachGroups.name')} <input use:focusOnOpen bind:value={editing.name} maxlength="80" required placeholder={t('coachGroups.eG12Week')} /></label>
      <fieldset>
        <legend class="small">{t('coachGroups.members')}</legend>
        {#if !pickable.length && !editing.others.length}
          <!-- Groups hold members assigned to you: say so rather than offering nothing. -->
          <p class="small muted">{session.me?.isAdmin ? t('coachGroups.noMembersAdmin') : t('coachGroups.noMembers')}</p>
          {#if session.me?.isAdmin}<p><button type="button" class="small-btn" onclick={() => go('admin')}>{t('coachGroups.assignInAdmin')}</button></p>{/if}
        {/if}
        {#each pickable as m (m.id)}
          <label class="row small"><input type="checkbox" checked={editing.memberIds.includes(m.id)} onchange={() => toggle(m.id)} /> <Avatar id={m.id} picture={m.picture} name={who(m)} />{m.displayName || m.email}</label>
        {/each}
        {#each editing.others as m (m.id)}
          <label class="row small" title={t('coachGroups.addedAnotherCoachGroup')}><input type="checkbox" checked={editing.memberIds.includes(m.id)} onchange={() => toggle(m.id)} /> {who(m)} <span class="muted">{t('coachGroups.anotherCoachsMember')}</span></label>
        {/each}
      </fieldset>
      <fieldset>
        <legend class="small">{t('coachGroups.coachesLegend')}</legend>
        <p class="small muted">{t('coachGroups.everyCoachGroupSees')}</p>
        {#each staff as s (s.id)}
          <!-- A coach can't make a group they don't coach: their own box stays ticked until it exists. -->
          <label class="row small"><input type="checkbox" checked={editing.coachIds.includes(s.id)} disabled={!isAdmin && !editing.id && s.id === me()} onchange={() => toggleCoach(s.id)} /> <Avatar id={s.id} picture={s.picture} name={who(s)} />{s.displayName || s.email}{s.id === me() ? ` (${t('common.you')})` : ''}</label>
        {/each}
      </fieldset>
      <div class="row"><button type="button" onclick={() => (editing = null)}>{t('common.cancel')}</button><button class="primary" disabled={busy}>{t('coachGroups.saveGroup')}</button></div>
    </form>
  {/if}
  {#if groups.length}
    <ul>
      {#each groups as g (g.id)}
        <li class="spread">
          <span><strong>{g.name}</strong> <span class="small muted">{g.members.length ? t('coachGroups.memberList', { members: t('common.members', { count: g.members.length }), names: g.members.map(who).join(', ') }) : t('common.members', { count: 0 })}</span>
            <br /><span class="small muted">{g.coaches?.length ? t('coachGroups.coaches', { names: g.coaches.map((c) => c.id === me() ? t('common.you') : who(c)).join(', ') }) : t('coachGroups.noCoaches')}</span>
          </span>
          <span class="row">
            {#if onannounce}<button class="small-btn" onclick={() => onannounce(g)}>{t('coachGroups.announce')}</button>{/if}
            {#if ontask}<button class="small-btn" onclick={() => ontask(g)}>{t('coachGroups.giveTask')}</button>{/if}
            {#if g.chatEnabled}
              <button class="small-btn" onclick={() => go('groups', { g: g.id })}>{t('coachGroups.openChat')}</button>
              <button class="small-btn" onclick={() => setChat(g, false)}>{t('coachGroups.turnOffChat')}</button>
            {:else}
              <button class="small-btn" onclick={() => setChat(g, true)} title={t('coachGroups.membersCoachesGroupCan')}>{t('coachGroups.turnChat')}</button>
            {/if}
            <button class="small-btn" onclick={() => edit(g)}>{t('common.edit')}</button>
            {#if coaching(g) || isAdmin}<button class="small-btn danger" onclick={() => remove(g)}>{t('common.delete')}</button>{/if}
            {#if coaching(g)}<button class="small-btn" onclick={() => leave(g)}>{t('coachGroups.leave')}</button>{/if}
          </span>
        </li>
      {/each}
    </ul>
  {:else if !editing}
    <p class="small muted">{t('coachGroups.groupMembersGiveThem')}</p>
  {/if}
  {#if error}<p class="error small" role="alert">{error} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.reload')}</button></p>{/if}
</section>

<style>
  section { margin-top: 16px; }
  .edit { display: grid; gap: 10px; margin: 8px 0; max-width: 520px; }
  fieldset { border: 1px solid var(--border); border-radius: 8px; display: grid; gap: 4px; max-height: 220px; overflow: auto; }
  ul { list-style: none; padding: 0; margin: 8px 0 0; }
  li { border-top: 1px solid var(--border); padding: 8px 0; gap: 12px; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
</style>
