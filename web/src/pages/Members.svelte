<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- The members a coach is assigned to (by an admin). Viewing one shows their data, read-only. Several
     coaches can share a member; each chooses whether they're told about that member's entries. -->
<script lang="ts">
  import { intlLocale, t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { duration, relativeTime } from '../lib/format';
  import { go } from '../lib/router.svelte';
  import { session, viewMember, type PersonRef } from '../lib/session.svelte';

  type Member = PersonRef & { notify?: boolean };
  let members = $state<Member[] | null>(null);
  let error = $state('');
  let q = $state('');
  let onlyNotified = $state(false);
  api.get<Member[]>('/coach/members').then((m) => (members = m)).catch((e) => (error = e instanceof Error ? e.message : 'Could not load'));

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
    if (x.avgSteps != null) out.push(`${x.avgSteps.toLocaleString(intlLocale())} steps a day`);
    out.push(x.lastEntry ? `Last entry ${relativeTime(x.lastEntry)}` : `Nothing logged in ${days} days`);
    return out;
  }
  const shown = $derived((members ?? []).filter((m) => (!onlyNotified || m.notify !== false) && `${m.displayName} ${m.email}`.toLowerCase().includes(q.trim().toLowerCase())));
  const shared = $derived((members ?? []).some((m) => m.notify === false));

  async function setNotify(m: Member, notify: boolean) {
    error = '';
    try { members = await api.put<Member[]>(`/coach/members/${m.id}/notify`, { notify }); }
    catch (e) { error = e instanceof Error ? e.message : 'Could not change it'; }
  }

  async function view(m: PersonRef) {
    error = '';
    try { await viewMember(m); go('today'); }
    catch (e) { error = e instanceof Error ? e.message : 'Could not open'; }
  }
</script>

<h1>{t('members.members')}</h1>
<p class="muted">
  Members an admin has assigned to you. You can view their data, read-only; you can't see anyone else's.
  When several coaches share a member, only those with notifications on are told about their new entries and comments.
  {#if session.me?.isAdmin}As an admin you need an assignment too (Server admin → Coach assignments).{/if}
</p>
{#if error}<p class="error" role="alert">{error}</p>{/if}
<section class="card">
  {#if members == null}<p class="muted small">{t('common.loading')}</p>
  {:else if !members.length}<p class="muted">{t('members.noMembersAreAssigned')}</p>
  {:else}
    <div class="spread top">
      {#if members.length > 8}<label class="search">{t('members.search')} <input bind:value={q} placeholder={t('members.nameEmail')} /></label>{:else}<span></span>{/if}
      <div class="row">
      {#if shared}
        <div class="seg small" role="group" aria-label={t('members.whichMembers')}>
          <button class:active={!onlyNotified} aria-pressed={!onlyNotified} onclick={() => (onlyNotified = false)}>{t('members.all')}</button>
          <button class:active={onlyNotified} aria-pressed={onlyNotified} onclick={() => (onlyNotified = true)} title={t('members.membersWhoseEntriesYoure')}>{t('members.notified')}</button>
        </div>
      {/if}
      <div class="seg small" role="group" aria-label={t('members.summaryPeriod')}>
        {#each [7, 30] as d}<button class:active={days === d} aria-pressed={days === d} onclick={() => (days = d)}>Last {d} days</button>{/each}
      </div>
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
            <button class="bell" aria-pressed={m.notify !== false} onclick={() => setNotify(m, m.notify === false)}
              title={m.notify === false ? `You have access but aren't told about ${m.displayName || m.email}'s entries and comments. Turn on to be told.` : `You're told about ${m.displayName || m.email}'s new entries and comments. Turn off if another coach looks after them.`}>
              {m.notify === false ? 'Notifications off' : 'Notifications on'}
            </button>
            <button onclick={() => go('messages', { to: m.id })}>{t('members.message')}</button>
            <button onclick={() => go('coaching', { tab: 'tasks', to: `m:${m.id}` })}>{t('members.giveTask')}</button>
            <button class="primary" onclick={() => view(m)}>{t('members.viewData')}</button>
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
  .bell[aria-pressed='false'] { color: var(--text-secondary); }
</style>
