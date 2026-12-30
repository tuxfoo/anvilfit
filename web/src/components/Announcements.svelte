<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Recent announcements from coaches to the member's groups. Replies go to the coach privately. -->
<script lang="ts">
  import FileChip from './FileChip.svelte';
  import type { StoredFile } from '../lib/attachments';
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import Markdown from './Markdown.svelte';
  import { relativeTime } from '../lib/format';
  import { session, type PersonRef } from '../lib/session.svelte';
  import { go } from '../lib/router.svelte';
  import ReportDialog from './ReportDialog.svelte';
  import PhotoGallery from './PhotoGallery.svelte';
  import { galleryPhotos } from '../lib/markdown';

  interface Post { id: string; group: { id: string; name: string } | null; author: PersonRef | null; body: string; createdAt: string; photos?: string[]; files?: StoredFile[] }
  let posts = $state<Post[]>([]);
  const DAYS = 14;
  let error = $state('');
  const load = () => api.get<Post[]>('/announcements').then((p) => (posts = p.filter((x) => Date.now() - Date.parse(x.createdAt) < DAYS * 86_400_000).slice(0, 3))).catch((e) => (error = e.message));
  load();
  let reportDialog: ReportDialog;
</script>

{#if error}<p class="error" role="alert">{error} <button onclick={() => { error = ''; load(); }}>{t('common.retry')}</button></p>{/if}

{#if posts.length}
  <section class="card ann" aria-labelledby="ann-h">
    <h2 id="ann-h">{t('announcements.title')}</h2>
    {#each posts as p (p.id)}
      <article>
        <div class="small muted">{p.author?.displayName || p.author?.email || t('announcements.coach')} · {p.group?.name ?? t('announcements.toYou')} · {relativeTime(p.createdAt)}</div>
        <Markdown source={p.body} photos={p.photos} />
        {#each p.files ?? [] as file (file.id)}<FileChip {file} />{/each}
        <PhotoGallery photos={galleryPhotos(p.photos, p.body)} alt={t('announcements.picture')} size={120} />
        {#if !session.viewing && p.author}
          <div class="acts">
            <button class="link small" onclick={() => go('messages', { to: p.author!.id })}>{t('announcements.reply')}</button>
            <button class="link small" onclick={() => reportDialog.open({ kind: 'announcement', id: p.id, label: t('announcements.this'), person: p.author })}>{t('announcements.report')}</button>
          </div>
        {/if}
      </article>
    {/each}
  </section>
{/if}
<ReportDialog bind:this={reportDialog} onblocked={load} />

<style>
  .ann { margin: 0; display: grid; gap: 10px; }
  .ann h2 { margin: 0; }
  article { border-top: 1px solid var(--border); padding-top: 8px; display: grid; gap: 2px; }
  .acts { display: flex; gap: 14px; }
  .link { justify-self: start; border: 0; background: none; padding: 0; color: var(--accent-text); cursor: pointer; }
</style>
