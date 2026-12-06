<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Coaches: announcements, tasks and groups for their members. ?tab=announcements|tasks|groups,
     and ?to=m:<id>,g:<id> to start with those members or groups chosen. -->
<script lang="ts">
  import { api } from '../lib/api';
  import { go, route } from '../lib/router.svelte';
  import { session, type PersonRef } from '../lib/session.svelte';
  import type { Group } from '../lib/tasks';
  import CoachAnnouncements from '../components/CoachAnnouncements.svelte';
  import CoachTasks from '../components/CoachTasks.svelte';
  import CoachGroups from '../components/CoachGroups.svelte';
  import InviteLinks from '../components/InviteLinks.svelte';

  type Tab = 'announcements' | 'tasks' | 'groups' | 'invites';
  const TABS: [Tab, string][] = [['announcements', 'Announcements'], ['tasks', 'Tasks'], ['groups', 'Groups'], ['invites', 'Invite members']];
  const tab = $derived<Tab>((TABS.find(([t]) => t === route.params.get('tab'))?.[0]) ?? 'announcements');
  const preset = $derived.by(() => {
    const to = (route.params.get('to') ?? '').split(',').filter(Boolean);
    return { memberIds: to.filter((x) => x.startsWith('m:')).map((x) => x.slice(2)), groupIds: to.filter((x) => x.startsWith('g:')).map((x) => x.slice(2)) };
  });

  let members = $state<PersonRef[] | null>(null);
  let groups = $state<Group[]>([]);
  let error = $state('');
  api.get<PersonRef[]>('/coach/members').then((m) => (members = m)).catch((e) => (error = e instanceof Error ? e.message : 'Could not load'));
  api.get<Group[]>('/coach/groups').then((g) => (groups = g)).catch(() => {});

  const show = (t: Tab, to?: string) => go('coaching', { tab: t, ...(to ? { to } : {}) });
</script>

<h1>Coaching</h1>
<p class="muted">Announcements, tasks and groups for the members assigned to you.</p>
{#if error}<p class="error" role="alert">{error}</p>{/if}

<div class="tabs" role="tablist" aria-label="Coaching">
  {#each TABS as [t, label] (t)}
    <button role="tab" aria-selected={tab === t} class:active={tab === t} onclick={() => show(t)}>{label}</button>
  {/each}
</div>

{#if tab === 'invites'}
  <InviteLinks groups={groups.map((g) => ({ id: g.id, name: g.name, coachId: session.me?.userId ?? '' }))} />
{:else if members == null}
  <p class="muted small">Loading…</p>
{:else if !members.length}
  <section class="card"><p class="muted">No members are assigned to you yet. Invite some (Invite members), or ask your server's admin to assign them.</p></section>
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
  .tabs { display: flex; gap: 4px; border-bottom: 1px solid var(--border); margin: 12px 0 16px; }
  .tabs button { border: 0; border-bottom: 2px solid transparent; border-radius: 0; background: none; padding: 8px 14px; color: var(--text-secondary); font-weight: 500; }
  .tabs button.active { color: var(--text-primary); border-bottom-color: var(--accent); }
  .tabs button:hover { color: var(--text-primary); }
</style>
