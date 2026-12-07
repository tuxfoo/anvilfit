<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Comment count on an entry in a list; highlighted when some are unread. -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';
  import type { ThreadCount } from '../lib/comments';
  let { count }: { count?: ThreadCount } = $props();
</script>

{#if count?.total}
  <span class="cb" class:unread={count.unread > 0} title={count.unread ? t('comments.badgeNew', { count: count.unread }) : t('comments.badge', { count: count.total })}>
    <svg viewBox="0 0 16 16" width="12" height="12" aria-hidden="true"><path d="M2 3.5A1.5 1.5 0 0 1 3.5 2h9A1.5 1.5 0 0 1 14 3.5v6a1.5 1.5 0 0 1-1.5 1.5H7l-3 3v-3h-.5A1.5 1.5 0 0 1 2 9.5z" fill="currentColor" /></svg>
    {count.total}<span class="sr">{t('comments.badgeSr', { count: count.total })}{count.unread ? t('comments.badgeSrNew', { count: count.unread }) : ''}</span>
  </span>
{/if}

<style>
  .cb { display: inline-flex; align-items: center; gap: 3px; font-size: 0.75rem; color: var(--text-secondary); font-variant-numeric: tabular-nums; vertical-align: middle; margin-left: 4px; }
  .cb.unread { color: var(--accent-text); font-weight: 600; }
  .sr { position: absolute; width: 1px; height: 1px; overflow: hidden; clip: rect(0 0 0 0); }
</style>
