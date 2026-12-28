<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Coaches: announcements, tasks and groups for their members. ?tab=announcements|tasks|groups,
     and ?to=m:<id>,g:<id> to start with those members or groups chosen. -->
<script lang="ts">
  import { latestOnly } from '../lib/latest';
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { go, route } from '../lib/router.svelte';
  import { session, type PersonRef } from '../lib/session.svelte';
  import type { Group } from '../lib/tasks';
  import CoachAnnouncements from '../components/CoachAnnouncements.svelte';
  import CoachTasks from '../components/CoachTasks.svelte';
  import CoachGroups from '../components/CoachGroups.svelte';
  import InviteLinks from '../components/InviteLinks.svelte';

  type Tab = 'announcements' | 'tasks' | 'groups' | 'invites';
  const TABS = $derived((['announcements', 'tasks', 'groups', 'invites'] as const).map((k): [Tab, string] => [k, t(`coaching.tab.${k}`)]));
  const tab = $derived<Tab>((TABS.find(([t]) => t === route.params.get('tab'))?.[0]) ?? 'announcements');
  const preset = $derived.by(() => {
    const to = (route.params.get('to') ?? '').split(',').filter(Boolean);
    return { memberIds: to.filter((x) => x.startsWith('m:')).map((x) => x.slice(2)), groupIds: to.filter((x) => x.startsWith('g:')).map((x) => x.slice(2)) };
  });

  let members = $state<PersonRef[] | null>(null);
  let groups = $state<Group[]>([]);
  let error = $state('');
  const gate = latestOnly();
  async function load() {
    const run = gate.start();
    try {
      const data = await Promise.all([api.get<PersonRef[]>('/coach/members'), api.get<Group[]>('/coach/groups')]);
      if (gate.stale(run)) return;
      [members, groups] = data;
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : t('coaching.couldNotLoad'); }
  }
  load();

  const show = (t: Tab, to?: string) => go('coaching', { tab: t, ...(to ? { to } : {}) });
</script>

<h1>{t('coaching.coaching')}</h1>
<p class="muted">{session.me?.isAdmin ? t('coaching.introAdmin') : t('coaching.announcementsTasksGroupsMembers')}</p>
{#if error}<p class="error" role="alert">{error} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.reload')}</button></p>{/if}

<div class="tabs" role="group" aria-label={t('coaching.coaching')}>
  {#each TABS as [t, label] (t)}
    <button aria-pressed={tab === t} class:active={tab === t} onclick={() => show(t)}>{label}</button>
  {/each}
</div>

{#if tab === 'invites'}
  <InviteLinks groups={groups.map((g) => ({ id: g.id, name: g.name, coachIds: (g.coaches ?? []).map((c) => c.id) }))} />
{:else if members == null}
  {#if !error}<p class="muted small">{t('common.loading')}</p>{/if}
<!-- Admins look after every group even when they coach no one. -->
{:else if !members.length && !session.me?.isAdmin}
  <section class="card"><p class="muted">{t('coaching.noMembersAreAssigned')}</p></section>
{:else}
  <!-- Keyed on the preset so following a "Give a task" link starts with those people chosen. -->
  {#key `${tab}|${route.params.get('to') ?? ''}`}
    {#if tab === 'announcements'}<CoachAnnouncements {members} {groups} {preset} />
    {:else if tab === 'tasks'}<CoachTasks {members} {groups} {preset} />
    {:else}<CoachGroups {members} bind:groups onannounce={(g) => show('announcements', `g:${g.id}`)} ontask={(g) => show('tasks', `g:${g.id}`)} />
    {/if}
  {/key}
{/if}

<style>
  .tabs { display: flex; gap: 4px; border-bottom: 1px solid var(--border); margin: 12px 0 16px; overflow-x: auto; scrollbar-width: none; }
  .tabs button { white-space: nowrap; flex-shrink: 0; }
  .tabs button { border: 0; border-bottom: 2px solid transparent; border-radius: 0; background: none; padding: 8px 14px; color: var(--text-secondary); font-weight: 500; }
  .tabs button.active { color: var(--text-primary); border-bottom-color: var(--accent-text); }
  .tabs button:hover { color: var(--text-primary); }
  /* after the rules above, so the tighter padding wins on narrow screens */
  @media (max-width: 480px) { .tabs { mask-image: linear-gradient(to right, #000 calc(100% - 28px), transparent); } .tabs button { padding: 8px 10px; } .tabs button:last-child { margin-right: 20px; } }
</style>
