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
  import { recovery } from './lib/recovery.svelte';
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

  /** Menu sections, in order; '' is Today on its own at the top. */
  type Section = '' | 'health' | 'logging' | 'training' | 'people' | 'you' | 'coach';
  type NavItem = { page: Page; label: MessageKey; section: Section };
  const baseNav: NavItem[] = [
    { page: 'today', label: 'nav.today', section: '' },
    { page: 'heart', label: 'nav.heart', section: 'health' },
    { page: 'sleep', label: 'nav.sleep', section: 'health' },
    { page: 'mood', label: 'nav.mood', section: 'health' },
    { page: 'vitals', label: 'nav.vitals', section: 'health' },
    { page: 'energy', label: 'nav.energy', section: 'health' },
    { page: 'log', label: 'nav.log', section: 'logging' },
    { page: 'checkins', label: 'nav.checkins', section: 'logging' },
    { page: 'meal-plans', label: 'nav.mealPlans', section: 'logging' },
    { page: 'workouts', label: 'nav.workouts', section: 'training' },
    { page: 'exercises', label: 'nav.exercises', section: 'training' },
    { page: 'records', label: 'nav.records', section: 'training' },
    { page: 'messages', label: 'nav.messages', section: 'people' },
    { page: 'groups', label: 'nav.groups', section: 'people' },
    { page: 'schedule', label: 'nav.schedule', section: 'people' },
    { page: 'settings', label: 'nav.settings', section: 'you' },
    { page: 'account', label: 'nav.account', section: 'you' },
  ];
  // While viewing a member: only their data pages. Staff also get Members and the admin/portal page.
  // Scheduling only where the server has it on.
  const own = $derived(baseNav.filter((n) => n.page !== 'schedule' || session.me?.bookings !== false));
  const nav = $derived(session.viewing
    ? own.filter((n) => !ownOnly.includes(n.page))
    : session.me?.isStaff
      ? [...own, { page: 'members', label: 'nav.members', section: 'coach' }, { page: 'coaching', label: 'nav.coaching', section: 'coach' },
         { page: 'admin', label: session.me.isAdmin ? 'nav.serverAdmin' : 'nav.portal', section: 'coach' }] satisfies NavItem[]
      : own);
  const sections = $derived([...new Set(nav.map((n) => n.section))].map((section) => ({ section, items: nav.filter((n) => n.section === section) })));
  const SECTION_LABEL: Record<Exclude<Section, ''>, MessageKey> = {
    health: 'nav.sectionHealth', logging: 'nav.sectionLogging', training: 'nav.sectionTraining', people: 'nav.sectionPeople', you: 'nav.sectionYou', coach: 'nav.sectionCoach',
  };
  // Phones: the menu is a button that opens the whole list; picking a page (or Escape) closes it.
  let menuOpen = $state(false);
  let menuButton = $state<HTMLButtonElement>();
  let previousPage = route.page;
  $effect(() => {
    if (previousPage === route.page) return;
    previousPage = route.page;
    menuOpen = false;
    document.getElementById('content')?.focus({ preventScroll: true });
    window.scrollTo(0, 0);
  });
  function dismissMenu(e: KeyboardEvent) {
    if (menuOpen && e.key === 'Escape' && !e.defaultPrevented) {
      menuOpen = false;
      menuButton?.focus();
    }
  }
  // The tab title names the page (history, bookmarks, screen readers): "Sleep · Gym name".
  const pageLabel = $derived(session.me ? (route.page === 'goals' ? 'goals.title' as MessageKey : nav.find((n) => n.page === route.page)?.label) : undefined);
  $effect(() => {
    document.title = pageLabel ? `${t(pageLabel)} · ${brandName()}` : brandName();
  });
  const backToMine = () => { stopViewing(); go('members'); };
  /** From a member's data to writing them a task or announcement. */
  const coachFor = (tab: string) => { const id = session.viewing!.id; stopViewing(); go('coaching', { tab, to: `m:${id}` }); };
</script>

<svelte:window onhashchange={() => { recovery.visible = false; recovery.dialog = ''; }} onkeydown={dismissMenu} />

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
  <main><h1>{brandName()}</h1><p class="error" role="alert">{sessionIssue.error}</p>
    <button onclick={() => loadSession()}>{t('common.retry')}</button>
    <button onclick={async () => { await signOut(); sessionIssue.error = ''; }}>{t('common.signOut')}</button>
  </main>
{:else if !session.me}
  {#if sessionIssue.expired}<p class="banner" role="alert">{t('common.expired')}</p>{/if}
  <main>{@render lazy(pageLoaders.login(), true)}</main>
{:else}
  <div class="shell">
    <button class="skip" onclick={() => document.getElementById('content')?.focus()}>{t('common.skip')}</button>
    <nav aria-label={t('nav.main')} onfocusout={(e) => {
      if (menuOpen && e.relatedTarget instanceof Node && !e.currentTarget.contains(e.relatedTarget)) menuOpen = false;
    }}>
      <div class="top"><div class="brand"><BrandMark /></div><Bell /></div>
      <button class="menu" bind:this={menuButton} aria-expanded={menuOpen} aria-controls="nav-links" onclick={() => (menuOpen = !menuOpen)}
        aria-label={pageLabel ? `${t('nav.menu')}: ${t(pageLabel)}` : t('nav.menu')}>
        <span class="current">{pageLabel ? t(pageLabel) : t('nav.menu')}</span><span aria-hidden="true">{menuOpen ? '▴' : '▾'}</span>
      </button>
      <div id="nav-links" class="links" class:open={menuOpen}>
        {#each sections as { section, items } (section)}
          <div class="section">
            {#if section}<h2 id={`nav-${section}`}>{t(SECTION_LABEL[section])}</h2>{/if}
            <ul aria-labelledby={section ? `nav-${section}` : undefined}>
              {#each items as item (item.page)}
                <li><a href={`#/${item.page}`} onclick={() => {
                  if (menuOpen && item.page === route.page) {
                    menuOpen = false;
                    document.getElementById('content')?.focus();
                  }
                }} aria-current={route.page === item.page ? 'page' : undefined}>{t(item.label)}</a></li>
              {/each}
            </ul>
          </div>
        {/each}
      </div>
      <div class="who small muted" class:open={menuOpen}>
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
  .menu { display: none; }
  .links { display: grid; gap: 10px; }
  .section h2 { font-size: 0.72rem; font-weight: 600; letter-spacing: 0.04em; text-transform: uppercase; color: var(--text-secondary); margin: 0 0 2px; padding: 0 10px; }
  ul { list-style: none; margin: 0; padding: 0; display: grid; gap: 2px; }
  ul a { display: block; min-height: var(--target); padding: 8px 10px; border-radius: 8px; color: var(--text-primary); text-decoration: none; }
  ul a:hover { background: var(--surface-2); }
  ul a[aria-current='page'] { background: var(--surface-2); font-weight: 600; }
  /* Shorter screens: tighter links so staff's longer menu still fits with Sign out showing. */
  @media (min-width: 761px) and (max-height: 1000px) { ul a { padding: 4px 10px; } nav { gap: 10px; } .links { gap: 4px; } .section h2 { margin: 0; } }
  .who { margin-top: auto; display: grid; gap: 6px; padding: 0 8px; word-break: break-all; }
  /* Wide and ultra-wide screens: the page stays a readable width, centred in the space beside the menu. */
  .shell main { padding: 24px; min-width: 0; width: 100%; max-width: 1400px; margin-inline: auto; box-sizing: border-box; }

  /* Phones and narrow windows: brand, bell and a Menu button (naming the current page) on one row;
     the button opens every page, grouped, with Sign out at the bottom. */
  @media (max-width: 760px) {
    .shell { grid-template-columns: 1fr; grid-template-rows: auto 1fr; }
    nav {
      position: sticky; height: auto; overflow: visible; display: grid; grid-template-columns: minmax(0, 1fr) auto;
      grid-template-areas: 'top menu' 'links links' 'who who';
      align-items: center; gap: 4px 8px; border-right: 0; border-bottom: 1px solid var(--border); padding: 8px; z-index: 10;
    }
    .top { grid-area: top; align-items: center; min-width: 0; }
    .menu { grid-area: menu; display: inline-flex; gap: 6px; align-items: center; max-width: 45vw; }
    .menu .current { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-weight: 600; }
    .links { grid-area: links; display: none; max-height: calc(100vh - 120px); overflow-y: auto; padding: 8px 0 4px; gap: 12px; }
    .links.open { display: grid; }
    .links ul { grid-template-columns: repeat(2, minmax(0, 1fr)); }
    .who { grid-area: who; display: none; margin: 0; padding: 8px 10px 4px; border-top: 1px solid var(--border); grid-template-columns: minmax(0, 1fr) auto; align-items: center; }
    .who.open { display: grid; }
    .who span { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; word-break: normal; }
    .who button { white-space: nowrap; }
    .brand { overflow: hidden; }
    .brand :global(.powered) { display: none; }
    .brand :global(img) { max-height: 32px; }
    .brand :global(.name) { font-size: 1rem; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
    .shell main { padding: 16px; }
  }
  @media (max-width: 760px) and (max-height: 30rem) {
    nav { position: static; }
  }
</style>
