<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- The members a coach is assigned to (by an admin). Viewing one shows their data, read-only. Several
     coaches can share a member; each chooses whether they're told about that member's entries. -->
<script lang="ts">
  import Avatar from '../components/Avatar.svelte';
  import { latestOnly } from '../lib/latest';
  import { onceWhileBusy } from '../lib/resilience';
  import Trans from '../components/Trans.svelte';
  import { intlLocale, t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { duration, relativeTime } from '../lib/format';
  import { go } from '../lib/router.svelte';
  import { session, viewMember, type PersonRef } from '../lib/session.svelte';

  import { memberSearch, type Member } from '../lib/members';
  let members = $state.raw<Member[] | null>(null);
  let error = $state('');
  let q = $state('');
  let onlyNotified = $state(false);
  const gate = latestOnly();
  async function load() {
    const run = gate.start();
    try {
      const list = await api.get<Member[]>('/coach/members');
      if (!gate.stale(run)) members = list;
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : t('members.couldNotLoad'); }
  }

  load();
  interface Summary {
    member: PersonRef; from: string; to: string; tasksDone: number; tasksTotal: number; workouts: number | null; workoutMinutes: number | null;
    foodDays: number | null; avgSteps: number | null; lastEntry: string | null; notShared: string[];
  }
  let attempt = $state(0);
  let days = $state(7);
  let summaries = $state.raw<Record<string, Summary>>({});
  $effect(() => { void days; summaries = {}; });
  $effect(() => {
    void attempt;
    const d = days;
    let live = true;
    api.get<Summary[]>(`/coach/overview?days=${d}`).then((list) => {
      if (live) summaries = Object.fromEntries(list.map((x) => [x.member.id, x]));
    }).catch((e) => { if (live) error = e.message; });
    return () => { live = false; };
  });
  function facts(x: Summary): string[] {
    const out: string[] = [];
    if (x.tasksTotal) out.push(t('members.tasks', { done: x.tasksDone, total: x.tasksTotal }));
    if (x.workouts != null) out.push(x.workouts ? t('members.workouts', { count: x.workouts, time: duration(x.workoutMinutes ?? 0) }) : t('members.noWorkouts'));
    if (x.foodDays != null) out.push(t('members.food', { count: x.foodDays, days }));
    if (x.avgSteps != null) out.push(t('members.steps', { count: x.avgSteps }));
    out.push(x.lastEntry ? t('members.lastEntry', { when: relativeTime(x.lastEntry) }) : t('members.nothing', { days }));
    return out;
  }
  const search = $derived(memberSearch(members ?? []));
  const matches = $derived(search(q, onlyNotified));
  const batch = 50;
  let limit = $state(batch);
  const shown = $derived(matches.slice(0, limit));
  const shared = $derived((members ?? []).some((m) => m.notify === false));

  const setNotify = onceWhileBusy(async (m: Member, notify: boolean) => {
    error = '';
    gate.start();
    try { members = await api.put<Member[]>(`/coach/members/${m.id}/notify`, { notify }); }
    catch (e) { error = e instanceof Error ? e.message : t('members.couldNotChange'); }
  });

  async function view(m: PersonRef) {
    error = '';
    try { if (await viewMember(m)) go('today'); }
    catch (e) { error = e instanceof Error ? e.message : t('members.couldNotOpen'); }
  }
</script>

<h1>{t('members.members')}</h1>
<p class="muted">
  {t('members.intro')}
  {#if session.me?.isAdmin}{t('members.introAdmin')}{/if}
</p>
{#if error}<p class="error" role="alert">{error} <button type="button" onclick={() => { error = ''; attempt++; load(); }}>{t('common.reload')}</button></p>{/if}
<section class="card">
  {#if members == null}{#if !error}<p class="muted small">{t('common.loading')}</p>{/if}
  {:else if !members.length}<p class="muted">{t('members.noMembersAreAssigned')}</p>
  {:else}
    <div class="spread top">
      {#if members.length > 8}<label class="search">{t('members.search')} <input bind:value={q} oninput={() => (limit = batch)} placeholder={t('members.nameEmail')} /></label>{:else}<span></span>{/if}
      <div class="row">
      {#if shared}
        <div class="seg small" role="group" aria-label={t('members.whichMembers')}>
          <button class:active={!onlyNotified} aria-pressed={!onlyNotified} onclick={() => { onlyNotified = false; limit = batch; }}>{t('members.all')}</button>
          <button class:active={onlyNotified} aria-pressed={onlyNotified} onclick={() => { onlyNotified = true; limit = batch; }} title={t('members.membersWhoseEntriesYoure')}>{t('members.notified')}</button>
        </div>
      {/if}
      <div class="seg small" role="group" aria-label={t('members.summaryPeriod')}>
        {#each [7, 30] as d}<button class:active={days === d} aria-pressed={days === d} onclick={() => (days = d)}>{t('common.lastDays', { count: d })}</button>{/each}
      </div>
      </div>
    </div>
    <ul>
      {#each shown as m (m.id)}
        <li class="spread">
          <span class="who">
            <span><Avatar id={m.id} picture={m.picture} name={m.displayName || m.email} /><strong>{m.displayName || m.email}</strong>{#if m.displayName && m.displayName !== m.email}<span class="small muted">{` · ${m.email}`}</span>{/if}</span>
            {#if summaries[m.id]}
              <span class="small facts">{facts(summaries[m.id]).join(' · ')}</span>
              {#if summaries[m.id].notShared.length}<span class="small muted">{t('members.notShared', { list: summaries[m.id].notShared.join(', ') })}</span>{/if}
            {/if}
          </span>
          <span class="row">
            <button class="bell" aria-pressed={m.notify !== false} onclick={() => setNotify(m, m.notify === false)}
              title={t(m.notify === false ? 'members.notifyOffTitle' : 'members.notifyOnTitle', { name: m.displayName || m.email })}>
              {m.notify === false ? t('members.notifyOff') : t('members.notifyOn')}
            </button>
            <button onclick={() => go('messages', { to: m.id })}>{t('members.message')}</button>
            <button onclick={() => go('coaching', { tab: 'tasks', to: `m:${m.id}` })}>{t('members.giveTask')}</button>
            <button class="primary" onclick={() => view(m)}>{t('members.viewData')}</button>
          </span>
        </li>
      {/each}
    </ul>
    {#if matches.length > limit}
      <button onclick={() => (limit += batch)}>{t('members.showMore')}</button>
    {/if}
  {/if}
</section>

{#if members?.length}
  <p class="small muted more"><Trans key="members.more">{#snippet link(s: string)}<a href="#/coaching">{s}</a>{/snippet}</Trans></p>
{/if}

<style>
  ul { list-style: none; padding: 0; margin: 0; display: grid; }
  li { padding: 10px 0; border-top: 1px solid var(--border); gap: 12px; }
  li:first-child { border-top: 0; }
  .search { display: block; max-width: 320px; margin-bottom: 8px; }
  .top { margin-bottom: 4px; align-items: end; }
  .who { display: grid; gap: 2px; flex: 1 1 16rem; min-width: 0; overflow-wrap: anywhere; }
  li > .row { flex: 0 1 auto; min-width: 0; margin-left: auto; flex-wrap: wrap; justify-content: flex-end; }
  .facts { color: var(--text-secondary); }
  .more { margin-top: 12px; }
  .seg { display: flex; gap: 0; }
  .seg button { border-radius: 0; padding: 4px 10px; }
  .seg button:first-child { border-radius: 6px 0 0 6px; }
  .seg button:last-child { border-radius: 0 6px 6px 0; border-left: 0; }
  .seg button.active { background: var(--surface-2); font-weight: 600; }
  /* On and off differ in shape (filled vs dashed, bell vs crossed bell), not just in colour. */
  .bell[aria-pressed='true'] { color: var(--accent-text); border-color: var(--accent-text); }
  .bell[aria-pressed='false'] { color: var(--text-secondary); border-style: dashed; }
  .bell::before { content: '🔔 '; }
  .bell[aria-pressed='false']::before { content: '🔕 '; }
</style>
