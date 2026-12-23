<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<script lang="ts">
  import type { Component } from 'svelte';
  import { intlLocale } from './lib/i18n.svelte';
  import { setRulesNeededHandler, setUnauthorizedHandler } from './lib/api';
  import { route, type Page } from './lib/router.svelte';
  import { expireSession, sessionIssue, loadSession, notSharedWithMe, rulesPrompt, session, SHARE_CATEGORIES, shareLabel, signOut, stopViewing } from './lib/session.svelte';
  import { t, type MessageKey } from './lib/i18n.svelte';
  import Trans from './components/Trans.svelte';
  import { go } from './lib/router.svelte';
  import DraftNotice from './components/DraftNotice.svelte';
  import { clearDrafts } from './lib/recovery.svelte';
  import BrandMark from './components/BrandMark.svelte';
  import ZoneBanner from './components/ZoneBanner.svelte';
  import Bell from './components/Bell.svelte';
  import { brandName, loadBranding } from './lib/branding.svelte';

  setUnauthorizedHandler(expireSession);
  setRulesNeededHandler(() => { if (session.me) session.me.mustAcceptRules = true; rulesPrompt.open = true; });
  loadSession();
  loadBranding();

  type PageModule = Promise<{ default: Component }>;
  const pageLoaders: Record<Page | 'login', () => PageModule> = {
    'login': () => import('./pages/Login.svelte'),
    'reset': () => import('./pages/ResetPassword.svelte'),
    'verify-email': () => import('./pages/VerifyEmail.svelte'),
    'join': () => import('./pages/Join.svelte'),
    'today': () => import('./pages/Today.svelte'),
    'heart': () => import('./pages/HeartRate.svelte'),
    'energy': () => import('./pages/Energy.svelte'),
    'log': () => import('./pages/Log.svelte'),
    'checkins': () => import('./pages/CheckIns.svelte'),
    'settings': () => import('./pages/Settings.svelte'),
    'account': () => import('./pages/Account.svelte'),
    'admin': () => import('./pages/Admin.svelte'),
    'members': () => import('./pages/Members.svelte'),
    'coaching': () => import('./pages/Coaching.svelte'),
    'sleep': () => import('./pages/Sleep.svelte'),
    'records': () => import('./pages/Records.svelte'),
    'meal-plans': () => import('./pages/MealPlans.svelte'),
    'schedule': () => import('./pages/Schedule.svelte'),
    'goals': () => import('./pages/Goals.svelte'),
    'mood': () => import('./pages/Mood.svelte'),
    'vitals': () => import('./pages/Vitals.svelte'),
    'messages': () => import('./pages/Messages.svelte'),
    'groups': () => import('./pages/Groups.svelte'),
    'exercises': () => import('./pages/Exercises.svelte'),
    'workouts': () => import('./pages/Workouts.svelte'),
  };
  // Coach-only pages aren't shown while viewing a member's data.
  const ownOnly: Page[] = ['settings', 'goals', 'exercises', 'workouts', 'admin', 'members', 'coaching', 'account', 'messages', 'groups', 'schedule'];
  // Staff pages for a member (an old link, a bookmark): their Today instead of a server error.
  const staffOnly: Page[] = ['members', 'coaching'];
  const shown = $derived(session.viewing && ownOnly.includes(route.page) ? 'today'
    : staffOnly.includes(route.page) && session.me && !session.me.isStaff ? 'today' : route.page);
  /** Pages that show one kind of data only: when the member keeps it from coaches, say so instead of an empty page. */
  const ONE_KIND: Partial<Record<Page, (typeof SHARE_CATEGORIES)[number]>> = { sleep: 'sleep', heart: 'heart', vitals: 'vitals', mood: 'mood' };
  const hiddenPage = $derived(shown && ONE_KIND[shown] && notSharedWithMe(ONE_KIND[shown]!) ? ONE_KIND[shown]! : null);
  // Resolve public routes before loading a dashboard page for a signed-out visitor.
  const publicPage = $derived(route.page === 'reset' || route.page === 'verify-email' || route.page === 'join'
    ? route.page : null);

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
    ? own.filter((n) => !ownOnly.includes(n.page))
    : session.me?.isStaff
      ? [...own, { page: 'members' as Page, label: 'nav.members' as MessageKey }, { page: 'coaching' as Page, label: 'nav.coaching' as MessageKey },
         { page: 'admin' as Page, label: (session.me.isAdmin ? 'nav.serverAdmin' : 'nav.portal') as MessageKey }]
      : own);
  // On phones the links are a sideways-scrolling row: keep the current page's link in view.
  let links = $state<HTMLUListElement>();
  $effect(() => {
    void route.page;
    const a = links?.querySelector<HTMLElement>('a[aria-current="page"]');
    if (a && links && links.scrollWidth > links.clientWidth) links.scrollLeft = a.offsetLeft - (links.clientWidth - a.offsetWidth) / 2;
  });
  // The tab title names the page (history, bookmarks, screen readers): "Sleep · Gym name".
  const pageLabel = $derived(session.me ? (route.page === 'goals' ? 'goals.title' as MessageKey : nav.find((n) => n.page === route.page)?.label) : undefined);
  $effect(() => {
    document.title = pageLabel ? `${t(pageLabel)} · ${brandName()}` : brandName();
  });
  const backToMine = () => { stopViewing(); go('members'); };
  /** From a member's data to writing them a task or announcement. */
  const coachFor = (tab: string) => { const id = session.viewing!.id; stopViewing(); go('coaching', { tab, to: `m:${id}` }); };
</script>

<svelte:window onhashchange={() => { if (session.me) clearDrafts(); }} />

{#snippet lazy(module: PageModule, loading = false)}
  {#await module}
    {#if loading}<p class="muted loading">{t('common.loading')}</p>{/if}
  {:then m}<m.default />
  {:catch}
    <!-- Usually a new version on the server: this page's old files are gone. -->
    <p role="alert">{t('common.updated')} <button onclick={() => location.reload()}>{t('common.reload')}</button></p>
  {/await}
{/snippet}

{#if !session.ready}
  <p class="muted loading">{t('common.loading')}</p>
{:else if publicPage && !(publicPage === 'join' && sessionIssue.error)}
  {#key route.params}
    <main>{@render lazy(pageLoaders[publicPage](), true)}</main>
  {/key}
{:else if !session.me && sessionIssue.error}
  <main><p class="error" role="alert">{sessionIssue.error}</p>
    <button onclick={() => loadSession()}>{t('common.retry')}</button>
    <button onclick={async () => { await signOut(); sessionIssue.error = ''; }}>{t('common.signOut')}</button>
  </main>
{:else if !session.me}
  {#if sessionIssue.expired}<p class="banner" role="alert">{t('common.expired')}</p>{/if}
  <main>{@render lazy(pageLoaders.login(), true)}</main>
{:else}
  <div class="shell">
    <button class="skip" onclick={() => document.getElementById('content')?.focus()}>{t('common.skip')}</button>
    <nav aria-label={t('nav.main')}>
      <div class="top"><div class="brand"><BrandMark /></div><Bell /></div>
      <ul bind:this={links}>
        {#each nav as item}
          <li><a href={`#/${item.page}`} aria-current={route.page === item.page ? 'page' : undefined}>{t(item.label)}</a></li>
        {/each}
      </ul>
      <div class="who small muted">
        <span>{session.me.email}</span>
        <button onclick={signOut}>{t('common.signOut')}</button>
      </div>
    </nav>
    <main id="content" tabindex="-1" data-readonly={session.viewing ? '' : undefined}>
      {#if session.viewing}
        <div class="viewing" role="status">
          <span><Trans key="viewing.banner" values={{ name: session.viewing.displayName || session.viewing.email }}>{#snippet strong(text: string)}<strong>{text}</strong>{/snippet}</Trans></span>
          {#if session.memberSettings?.hiddenFromCoaches?.length}<span class="small">{t('viewing.notShared', { list: SHARE_CATEGORIES.filter((c) => session.memberSettings?.hiddenFromCoaches?.includes(c)).map((c) => shareLabel(c).toLocaleLowerCase(intlLocale())).join(', ') })}</span>{/if}
          <span class="row">
            <button onclick={backToMine}>{t('viewing.back')}</button>
            <button onclick={() => coachFor('tasks')}>{t('viewing.giveTask')}</button>
            <button onclick={() => coachFor('announcements')}>{t('viewing.announce')}</button>
          </span>
        </div>
      {/if}
      <DraftNotice />
      <ZoneBanner />
      {#key session.viewing?.id}
      {#if hiddenPage}<h1>{pageLabel ? t(pageLabel) : brandName()}</h1><p class="banner">{t('viewing.pageNotShared', { name: session.viewing?.displayName || session.viewing?.email || ''})}</p>
      {:else if shown}
        {@render lazy(pageLoaders[shown](), shown === 'today')}
      {/if}
      {/key}
    </main>
  </div>
  {#if rulesPrompt.open && !session.viewing}
    {@render lazy(import('./components/RulesDialog.svelte'))}
  {/if}
{/if}

<style>
  .skip { position: fixed; top: 6px; left: 6px; z-index: 100; }
  .skip:not(:focus) { transform: translateY(-150%); }
  ul a:focus-visible { outline-offset: -3px; }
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
    overflow-y: auto; /* short windows: the links scroll inside the sidebar */
  }
  .top { display: flex; align-items: flex-start; justify-content: space-between; gap: 4px; }
  .brand { padding: 0 8px; min-width: 0; }
  ul { list-style: none; margin: 0; padding: 0; display: grid; gap: 2px; }
  ul a { display: block; padding: 8px 10px; border-radius: 8px; color: var(--text-primary); text-decoration: none; }
  ul a:hover { background: var(--surface-2); }
  ul a[aria-current='page'] { background: var(--surface-2); font-weight: 600; }
  /* Shorter screens: tighter links so staff's longer menu still fits with Sign out showing. */
  @media (min-width: 761px) and (max-height: 1000px) { ul a { padding: 5px 10px; } nav { gap: 10px; } }
  .who { margin-top: auto; display: grid; gap: 6px; padding: 0 8px; word-break: break-all; }
  /* Wide and ultra-wide screens: the page stays a readable width, centred in the space beside the menu. */
  .shell main { padding: 24px; min-width: 0; width: 100%; max-width: 1400px; margin-inline: auto; box-sizing: border-box; }

  /* Phones and narrow windows: brand, bell and sign out on one row, the links on a sideways-scrolling
     row under it that fades at the edge so it reads as "more this way". */
  @media (max-width: 760px) {
    .shell { grid-template-columns: 1fr; grid-template-rows: auto 1fr; }
    nav {
      position: sticky; height: auto; overflow: visible; display: grid; grid-template-columns: minmax(0, 1fr) auto; grid-template-areas: 'top who' 'links links';
      align-items: center; gap: 4px 8px; border-right: 0; border-bottom: 1px solid var(--border); padding: 8px 8px 4px; z-index: 10;
    }
    .top { grid-area: top; align-items: center; min-width: 0; }
    ul {
      grid-area: links; display: flex; overflow-x: auto; scrollbar-width: none; scroll-behavior: smooth;
      mask-image: linear-gradient(to right, #000 calc(100% - 32px), transparent);
    }
    ul::-webkit-scrollbar { display: none; }
    ul li:last-child { padding-right: 24px; }
    ul a { white-space: nowrap; padding: 6px 10px; }
    .who { grid-area: who; margin: 0; padding: 0; word-break: normal; }
    .who span { display: none; }
    .who button { white-space: nowrap; }
    .brand { overflow: hidden; }
    .brand :global(.powered) { display: none; }
    .brand :global(img) { max-height: 32px; }
    .brand :global(.name) { font-size: 1rem; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
    .shell main { padding: 16px; }
    nav:focus-within ul { mask-image: none; }
  }
  @media (max-width: 760px) and (max-height: 30rem) {
    nav { position: static; }
  }
</style>
