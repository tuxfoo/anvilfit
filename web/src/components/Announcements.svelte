<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Recent announcements from coaches to the member's groups. Replies go to the coach privately. -->
<script lang="ts">
  import { api } from '../lib/api';
  import { renderMarkdown } from '../lib/markdown';
  import { relativeTime } from '../lib/format';
  import { session, type PersonRef } from '../lib/session.svelte';
  import { go } from '../lib/router.svelte';

  interface Post { id: string; group: { id: string; name: string }; author: PersonRef | null; body: string; createdAt: string }
  let posts = $state<Post[]>([]);
  const DAYS = 14;
  api.get<Post[]>('/announcements').then((p) => (posts = p.filter((x) => Date.now() - Date.parse(x.createdAt) < DAYS * 86_400_000).slice(0, 3))).catch(() => {});
</script>

{#if posts.length}
  <section class="card ann" aria-labelledby="ann-h">
    <h2 id="ann-h">From your coach</h2>
    {#each posts as p (p.id)}
      <article>
        <div class="small muted">{p.author?.displayName || p.author?.email || 'Coach'} · {p.group.name} · {relativeTime(p.createdAt)}</div>
        <div class="md">{@html renderMarkdown(p.body)}</div>
        {#if !session.viewing && p.author}<button class="link small" onclick={() => go('messages', { to: p.author!.id })}>Reply privately</button>{/if}
      </article>
    {/each}
  </section>
{/if}

<style>
  .ann { margin: 16px 0 0; display: grid; gap: 10px; }
  .ann h2 { margin: 0; }
  article { border-top: 1px solid var(--border); padding-top: 8px; display: grid; gap: 2px; }
  .md :global(p) { margin: 0.2em 0; }
  .link { justify-self: start; border: 0; background: none; padding: 0; color: var(--accent-text); cursor: pointer; }
</style>
