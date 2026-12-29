<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Direct messages: a member with each of their coaches; a coach with each of their members. -->
<script lang="ts">
  import { selectConversation, focusConversation } from '../lib/focus';
  import Avatar from '../components/Avatar.svelte';
  import { latestOnly } from '../lib/latest';
  import { onceWhileBusy } from '../lib/resilience';
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { num, relativeTime } from '../lib/format';
  import { go, route } from '../lib/router.svelte';
  import { refreshBell } from '../lib/notifications.svelte';
  import type { Comment } from '../lib/comments';
  import type { PersonRef } from '../lib/session.svelte';
  import CommentThread from '../components/CommentThread.svelte';
  import ReportDialog from '../components/ReportDialog.svelte';

  let reportDialog: ReportDialog;
  /** Blocking hides the conversation (and their comments); unblock from the Account page. */
  const block = onceWhileBusy(async (p: PersonRef) => {
    if (!confirm(t('messages.confirmBlock', { name: name(p) }))) return;
    try { await api.post('/blocks', { userId: p.id }); go('messages'); await load(); }
    catch (e) { error = e instanceof Error ? e.message : t('messages.couldNotBlock'); }
  });

  interface Conversation { id: string; with: PersonRef; memberId: string; unread: number; last?: Comment | null }
  let list = $state.raw<Conversation[] | null>(null);
  let error = $state('');
  const selected = $derived(list?.find((c) => c.id === route.params.get('c')) ?? null);

  const gate = latestOnly();
  async function load() {
    const run = gate.start();
    try {
      const data = await api.get<Conversation[]>('/messages');
      if (gate.stale(run)) return;
      list = data;
      // ?to=<person id> (from the Members page): open the conversation with them.
      const to = route.params.get('to');
      const c = to && list.find((x) => x.with.id === to);
      if (c) go('messages', { c: c.id });
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : t('messages.couldNotLoad'); }
  }
  load();

  // Opening a thread marks it read. Keep the inbox if its preview is already current.
  function read(last?: Comment) {
    const preview = selected?.last;
    if (selected?.unread || preview?.id !== last?.id || preview?.body !== last?.body || preview?.voice !== last?.voice) {
      load();
    }
    refreshBell();
  }

  const name = (p: PersonRef) => p.displayName || p.email;
  const plain = (md: string) => md.replace(/[*_`#>]+/g, '').replace(/^\s*[-+]\s+/gm, '').replace(/\s+/g, ' ').trim();
  const preview = (c: Conversation) => c.last ? ((s: string) => c.last!.mine ? t('messages.you', { text: s }) : s)(plain(c.last.body) || (c.last.voice ? t('messages.voice') : c.last.files?.[0]?.name ?? t('messages.photo'))) : t('messages.none');
</script>

<h1>{t('messages.messages')}</h1>
{#if error}<p class="error" role="alert">{error} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.reload')}</button></p>{/if}

{#if list && !list.length}
  <p class="muted">{t('messages.noOneMessageYet')}</p>
{:else if list}
  <div class="layout" class:open={!!selected}>
    <ul class="list card" aria-label={t('messages.conversations')}>
      {#each list as c (c.id)}
        <li><button aria-current={selected?.id === c.id} onclick={(e) => selectConversation(e.currentTarget, () => go('messages', { c: c.id }))}>
          <span class="spread"><strong><Avatar id={c.with.id} picture={c.with.picture} name={name(c.with)} />{name(c.with)}</strong>{#if c.last}<span class="small muted">{relativeTime(c.last.createdAt)}</span>{/if}</span>
          <span class="small muted prev">{preview(c)}</span>
          {#if c.unread}<span class="unread" aria-label={t('messages.unreadCount', { count: c.unread })}>{num(c.unread)}</span>{/if}
        </button></li>
      {/each}
    </ul>
    <section class="card chat">
      {#if selected}
        <div class="spread">
          {#key selected.id}<h2 tabindex="-1" use:focusConversation><Avatar id={selected.with.id} picture={selected.with.picture} name={name(selected.with)} />{name(selected.with)}</h2>{/key}
          <span class="acts">
            <button class="small-btn" onclick={() => reportDialog.open({ kind: 'user', id: selected!.with.id, label: name(selected!.with), person: selected!.with })}>{t('messages.report')}</button>
            <button class="small-btn danger" onclick={() => block(selected!.with)}>{t('messages.block')}</button>
            <button class="back" onclick={() => go('messages')}>{t('messages.allMessages')}</button>
          </span>
        </div>
        {#key selected.id}
          <CommentThread recordId={selected.id} memberId={selected.memberId} title={t('messages.messages')} reactToThread={false} senderOnly
            placeholder={t('messages.placeholder', { name: name(selected.with) })} empty={t('messages.empty')}
            onread={read} onchange={() => { load(); refreshBell(); }} />
        {/key}
      {:else}
        <p class="muted">{t('messages.chooseConversation')}</p>
      {/if}
    </section>
  </div>
{/if}
<ReportDialog bind:this={reportDialog} onblocked={() => { go('messages'); load(); }} />

<style>
  .acts { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
  .layout { display: grid; grid-template-columns: minmax(220px, 300px) 1fr; gap: 16px; align-items: start; }
  .list { list-style: none; margin: 0; padding: 6px; display: grid; gap: 2px; }
  .list button { position: relative; display: grid; gap: 2px; width: 100%; text-align: left; border: 0; background: none; padding: 10px; border-radius: 8px; color: var(--text-primary); font: inherit; cursor: pointer; }
  .list button:hover, .list button[aria-current="true"] { background: var(--surface-2); }
  .prev { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; padding-right: 26px; }
  .list button[aria-current="true"] strong { text-decoration: underline; }
  .unread { position: absolute; right: 10px; bottom: 10px; min-width: 18px; height: 18px; border-radius: 9px; background: var(--accent); color: var(--accent-ink); font-size: 0.7rem; font-weight: 700; display: grid; place-items: center; padding: 0 5px; }
  .chat h2 { margin: 0 0 8px; }
  .back { display: none; }
  @media (max-width: 760px) {
    .layout { grid-template-columns: 1fr; }
    .layout.open .list { display: none; }
    .layout:not(.open) .chat { display: none; }
    .back { display: inline-block; }
  }
</style>
