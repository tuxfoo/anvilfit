<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<script lang="ts">
  import { intlLocale } from './lib/i18n.svelte';
  import { setRulesNeededHandler, setUnauthorizedHandler } from './lib/api';
  import { route, type Page } from './lib/router.svelte';
  import { loadSession, rulesPrompt, session, SHARE_CATEGORIES, shareLabel, signOut, stopViewing } from './lib/session.svelte';
  import { t, type MessageKey } from './lib/i18n.svelte';
  import Trans from './components/Trans.svelte';
  import RulesDialog from './components/RulesDialog.svelte';
  import { go } from './lib/router.svelte';
  import Login from './pages/Login.svelte';
  import ResetPassword from './pages/ResetPassword.svelte';
  import Today from './pages/Today.svelte';
  import HeartRate from './pages/HeartRate.svelte';
  import Energy from './pages/Energy.svelte';
  import Log from './pages/Log.svelte';
  import CheckIns from './pages/CheckIns.svelte';
  import Settings from './pages/Settings.svelte';
  import Account from './pages/Account.svelte';
  import Admin from './pages/Admin.svelte';
  import Members from './pages/Members.svelte';
  import Coaching from './pages/Coaching.svelte';
  import Sleep from './pages/Sleep.svelte';
  import Records from './pages/Records.svelte';
  import MealPlans from './pages/MealPlans.svelte';
  import Schedule from './pages/Schedule.svelte';
  import Goals from './pages/Goals.svelte';
  import VerifyEmail from './pages/VerifyEmail.svelte';
  import Mood from './pages/Mood.svelte';
  import Vitals from './pages/Vitals.svelte';
  import Join from './pages/Join.svelte';
  import Messages from './pages/Messages.svelte';
  import Groups from './pages/Groups.svelte';
  import Exercises from './pages/Exercises.svelte';
  import Workouts from './pages/Workouts.svelte';
  import BrandMark from './components/BrandMark.svelte';
  import Bell from './components/Bell.svelte';
  import { loadBranding } from './lib/branding.svelte';

  setUnauthorizedHandler(signOut);
  setRulesNeededHandler(() => { if (session.me) session.me.mustAcceptRules = true; rulesPrompt.open = true; });
  loadSession();
  loadBranding();

  const baseNav: { page: Page; label: MessageKey }[] = [
    { page: 'today', label: 'nav.today' },
    { page: 'records', label: 'nav.records' },
    { page: 'heart', label: 'nav.heart' },
    { page: 'sleep', label: 'nav.sleep' },
    { page: 'mood', label: 'nav.mood' },
    { page: 'vitals', label: 'nav.vitals' },
    { page: 'energy', label: 'nav.energy' },
    { page: 'log', label: 'nav.log' },
    { page: 'meal-plans', label: 'nav.mealPlans' },
    { page: 'exercises', label: 'nav.exercises' },
    { page: 'workouts', label: 'nav.workouts' },
    { page: 'checkins', label: 'nav.checkins' },
    { page: 'messages', label: 'nav.messages' },
    { page: 'groups', label: 'nav.groups' },
    { page: 'schedule', label: 'nav.schedule' },
    { page: 'settings', label: 'nav.settings' },
    { page: 'account', label: 'nav.account' },
  ];
  // While viewing a member: only their data pages. Staff also get Members and the admin/portal page.
  // Scheduling only where the server has it on.
  const own = $derived(baseNav.filter((n) => n.page !== 'schedule' || session.me?.bookings !== false));
  const nav = $derived(session.viewing
    ? own.filter((n) => n.page !== 'account' && n.page !== 'messages' && n.page !== 'groups' && n.page !== 'schedule' && n.page !== 'exercises' && n.page !== 'workouts')
    : session.me?.isStaff
      ? [...own, { page: 'members' as Page, label: 'nav.members' as MessageKey }, { page: 'coaching' as Page, label: 'nav.coaching' as MessageKey },
         { page: 'admin' as Page, label: (session.me.isAdmin ? 'nav.serverAdmin' : 'nav.portal') as MessageKey }]
      : own);
  const backToMine = () => { stopViewing(); go('members'); };
  /** From a member's data to writing them a task or announcement. */
  const coachFor = (tab: string) => { const id = session.viewing!.id; stopViewing(); go('coaching', { tab, to: `m:${id}` }); };
</script>

{#if !session.ready}
  <p class="muted loading">{t('common.loading')}</p>
{:else if route.page === 'reset'}
  <ResetPassword />
{:else if route.page === 'verify-email'}
  <VerifyEmail />
{:else if route.page === 'join'}
  <Join />
{:else if !session.me}
  <Login />
{:else}
  <div class="shell">
    <nav aria-label={t('nav.main')}>
      <div class="top"><div class="brand"><BrandMark /></div><Bell /></div>
      <ul>
        {#each nav as item}
          <li><a href={`#/${item.page}`} aria-current={route.page === item.page ? 'page' : undefined}>{t(item.label)}</a></li>
        {/each}
      </ul>
      <div class="who small muted">
        <span>{session.me.email}</span>
        <button onclick={signOut}>{t('common.signOut')}</button>
      </div>
    </nav>
    <main data-readonly={session.viewing ? '' : undefined}>
      {#if session.viewing}
        <div class="viewing" role="status">
          <span><Trans key="viewing.banner" values={{ name: session.viewing.displayName || session.viewing.email }}>{#snippet strong(text: string)}<strong>{text}</strong>{/snippet}</Trans></span>
          {#if session.settings?.hiddenFromCoaches?.length}<span class="small">{t('viewing.notShared', { list: SHARE_CATEGORIES.filter((c) => session.settings?.hiddenFromCoaches?.includes(c)).map((c) => shareLabel(c).toLocaleLowerCase(intlLocale())).join(', ') })}</span>{/if}
          <span class="row">
            <button onclick={backToMine}>{t('viewing.back')}</button>
            <button onclick={() => coachFor('tasks')}>{t('viewing.giveTask')}</button>
            <button onclick={() => coachFor('announcements')}>{t('viewing.announce')}</button>
          </span>
        </div>
      {/if}
      {#key session.viewing?.id}
      {#if route.page === 'today'}<Today />
      {:else if route.page === 'heart'}<HeartRate />
      {:else if route.page === 'sleep'}<Sleep />
      {:else if route.page === 'records'}<Records />
      {:else if route.page === 'goals'}<Goals />
      {:else if route.page === 'meal-plans'}<MealPlans />
      {:else if route.page === 'exercises' && !session.viewing}<Exercises />
      {:else if route.page === 'workouts' && !session.viewing}<Workouts />
      {:else if route.page === 'schedule'}<Schedule />
      {:else if route.page === 'mood'}<Mood />
      {:else if route.page === 'vitals'}<Vitals />
      {:else if route.page === 'energy'}<Energy />
      {:else if route.page === 'log'}<Log />
      {:else if route.page === 'checkins'}<CheckIns />
      {:else if route.page === 'settings'}<Settings />
      {:else if route.page === 'admin' && !session.viewing}<Admin />
      {:else if route.page === 'members' && !session.viewing}<Members />
      {:else if route.page === 'coaching' && !session.viewing}<Coaching />
      {:else if route.page === 'account' && !session.viewing}<Account />
      {:else if route.page === 'messages' && !session.viewing}<Messages />
      {:else if route.page === 'groups' && !session.viewing}<Groups />
      {/if}
      {/key}
    </main>
  </div>
  <RulesDialog />
{/if}

<style>
  .loading { padding: 24px; }
  .viewing {
    display: flex; gap: 12px; align-items: center; justify-content: space-between; flex-wrap: wrap;
    background: var(--surface-2); border: 1px solid var(--accent); border-radius: var(--radius); padding: 8px 12px; margin-bottom: 16px;
  }
  .shell { display: grid; grid-template-columns: 220px 1fr; min-height: 100vh; }
  nav {
    background: var(--surface-1);
    border-right: 1px solid var(--border);
    padding: 16px 12px;
    display: flex;
    flex-direction: column;
    gap: 16px;
    position: sticky;
    top: 0;
    height: 100vh;
  }
  .top { display: flex; align-items: flex-start; justify-content: space-between; gap: 4px; }
  .brand { padding: 0 8px; min-width: 0; }
  ul { list-style: none; margin: 0; padding: 0; display: grid; gap: 2px; }
  ul a { display: block; padding: 8px 10px; border-radius: 8px; color: var(--text-primary); text-decoration: none; }
  ul a:hover { background: var(--surface-2); }
  ul a[aria-current='page'] { background: var(--surface-2); font-weight: 600; }
  .who { margin-top: auto; display: grid; gap: 6px; padding: 0 8px; word-break: break-all; }
  main { padding: 24px; min-width: 0; max-width: 1400px; }

  /* Phones and narrow windows: navigation becomes a scrollable bar on top. */
  @media (max-width: 760px) {
    .shell { grid-template-columns: 1fr; grid-template-rows: auto 1fr; }
    nav { position: sticky; height: auto; flex-direction: row; align-items: center; border-right: 0; border-bottom: 1px solid var(--border); padding: 8px; z-index: 10; overflow-x: auto; }
    ul { display: flex; }
    ul a { white-space: nowrap; }
    .who span { display: none; }
    .brand :global(.powered) { display: none; }
    .brand :global(img) { max-height: 32px; }
    .brand :global(.name) { font-size: 1rem; white-space: nowrap; }
    nav > * { flex-shrink: 0; }
    .top { align-items: center; }
    .who { margin: 0 0 0 auto; padding: 0; word-break: normal; }
    .who button { white-space: nowrap; }
    main { padding: 16px; }
  }
</style>
