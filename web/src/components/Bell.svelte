<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Notifications: comments, entries a coach added for you, and (for coaches) what members logged. -->
<script lang="ts">
  import { poll, onceWhileBusy } from '../lib/resilience';
  import { t } from '../lib/i18n.svelte';
  import { onDestroy } from 'svelte';
  import { num, relativeTime } from '../lib/format';
  import { bell, resetBell, describe, markRead, openNotification, refreshBell, type Notification } from '../lib/notifications.svelte';

  let open = $state(false);
  let error = $state('');
  let root: HTMLDivElement;

  if (!document.hidden) refreshBell();
  const stop = poll(60_000, refreshBell);
  const readAll = onceWhileBusy(async () => {
    error = '';
    try { await markRead('all'); }
    catch (e) { error = e instanceof Error ? e.message : t('common.somethingWrong'); }
  });
  onDestroy(() => { stop(); resetBell(); });

  function toggle() { open = !open; if (open) refreshBell(); }
  function onOutside(e: Event) { if (open && !root.contains(e.target as Node)) open = false; }
  function onKey(e: KeyboardEvent) {
    if (open && e.key === 'Escape' && root.contains(document.activeElement)) {
      e.preventDefault();
      open = false;
      root.querySelector('button')?.focus();
    }
  }

  async function choose(n: Notification) {
    open = false; error = '';
    try { await openNotification(n); } catch (e) { error = e instanceof Error ? e.message : t('bell.couldNotOpen'); }
  }
</script>

<svelte:document onclick={onOutside} onfocusin={onOutside} onkeydown={onKey} />

<div class="bell" bind:this={root}>
  <button class="icon" onclick={toggle} aria-expanded={open}
    aria-label={bell.unread ? t('bell.labelUnread', { count: bell.unread }) : t('bell.title')}>
    <svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true"><path fill="currentColor" d="M12 22a2.5 2.5 0 0 0 2.45-2h-4.9A2.5 2.5 0 0 0 12 22Zm7-6V11a7 7 0 0 0-5.5-6.84V3.5a1.5 1.5 0 0 0-3 0v.66A7 7 0 0 0 5 11v5l-2 2v1h18v-1Z" /></svg>
    {#if bell.unread}<span class="count" aria-hidden="true">{bell.unread > 99 ? `${num(99)}+` : num(bell.unread)}</span>{/if}
  </button>
  {#if open}
    <div class="panel" role="region" aria-label={t('bell.title')}>
      <div class="spread head">
        <strong>{t('bell.title')}</strong>
        {#if bell.unread}<button class="link small" onclick={readAll}>{t('bell.markAll')}</button>{/if}
      </div>
      {#if bell.error}<p class="error" role="alert">{bell.error} <button onclick={() => refreshBell()}>{t('common.retry')}</button></p>{/if}
      {#if bell.items.length}
        <ul>
          {#each bell.items as n (n.id)}
            <li><button class="item" class:unread={!n.read} onclick={() => choose(n)}>
              <span>{#if !n.read}<span class="sr-only">{t('bell.unread')} </span>{/if}{describe(n)}</span>
              <span class="small muted">{relativeTime(n.updatedAt)}</span>
            </button></li>
          {/each}
        </ul>
      {:else if !bell.error}
        <p class="small muted empty">{t('bell.empty')}</p>
      {/if}
    </div>
  {/if}
  {#if error}<p class="error small" role="alert">{error}</p>{/if}
</div>

<style>
  .bell { position: relative; }
  .icon { position: relative; border: 0; background: none; padding: 6px; border-radius: 8px; color: var(--text-primary); cursor: pointer; line-height: 0; }
  .icon:hover { background: var(--surface-2); }
  .count { position: absolute; top: 0; right: -2px; min-width: 16px; min-height: 16px; padding: 0 4px; box-sizing: border-box; border-radius: 8px;
    background: var(--accent); color: var(--accent-ink); font-size: 0.65rem; font-weight: 700; line-height: max(16px, 1.2em); text-align: center; }
  .panel { position: absolute; z-index: 50; top: calc(100% + 6px); left: 0; width: min(340px, calc(100vw - 24px)); max-height: 70vh; overflow: auto;
    background: var(--surface-1); border: 1px solid var(--border); border-radius: var(--radius); box-shadow: 0 8px 24px rgba(0,0,0,0.18); }
  .head { padding: 10px 12px; border-bottom: 1px solid var(--border); }
  ul { list-style: none; margin: 0; padding: 0; }
  .item { display: grid; gap: 2px; width: 100%; text-align: left; border: 0; border-bottom: 1px solid var(--border); background: none; padding: 10px 12px; color: var(--text-primary); font: inherit; cursor: pointer; }
  .item:hover { background: var(--surface-2); }
  .item.unread { border-left: 3px solid var(--accent); padding-left: 9px; font-weight: 500; }
  .empty { padding: 12px; margin: 0; }
  .link { border: 0; background: none; padding: 0; color: var(--accent-text); cursor: pointer; }
  @media (max-width: 760px) { .panel { position: fixed; top: 56px; left: 12px; right: 12px; width: auto; } }
</style>
