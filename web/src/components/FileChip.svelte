<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<script lang="ts">
  import { onDestroy } from 'svelte';
  import { api } from '../lib/api';
  import type { StoredFile } from '../lib/attachments';
  import { t } from '../lib/i18n.svelte';
  import { num } from '../lib/format';

  let { file, memberId, remove }: { file: StoredFile; memberId?: string; remove?: () => void } = $props();
  const path = $derived('/media/files/' + encodeURIComponent(file.id) + (memberId ? '?member=' + encodeURIComponent(memberId) : ''));
  const audio = $derived(file.type.startsWith('audio/'));
  const video = $derived(file.type.startsWith('video/'));
  const icon = $derived(audio ? '🎧' : video ? '🎬' : /[.](csv|xlsx|ods)$/.test(file.name) ? '📊' : '📄');
  let src = $state('');
  let error = $state('');
  let busy = $state(false);
  let live = true;
  function playbackError() { error = t('files.playbackError'); }
  onDestroy(() => { live = false; if (src) URL.revokeObjectURL(src); });

  async function fetchFile(play: boolean) {
    busy = true; error = '';
    try {
      if (!play) await api.download(path, file.name);
      else {
        const blob = await api.blob(path);
        if (blob.type !== file.type || !(audio || video)) throw new Error();
        if (live) src = URL.createObjectURL(blob);
      }
    } catch { error = t('common.downloadFailed'); }
    finally { busy = false; }
  }
</script>

<div class="file-chip small">
  <span aria-hidden="true">{icon}</span>
  <bdi>{file.name}</bdi>
  <span class="muted">{file.size < 1024 ? num(file.size) + ' B' : file.size < 1048576 ? num(Math.ceil(file.size / 1024)) + ' KB' : num(file.size / 1048576, 1) + ' MB'}</span>
  {#if remove}
    <button type="button" aria-label={t('files.remove', { name: file.name })} onclick={remove}>✕</button>
  {:else}
    <button type="button" class="download" aria-label={t('files.downloadName', { name: file.name })} disabled={busy} onclick={() => fetchFile(false)}>{t('files.download')}</button>
    {#if src}
      {#if audio}
        <audio controls {src} onerror={playbackError} aria-label={file.name}></audio>
      {:else}
        <!-- User-uploaded clips have no separate captions track. -->
        <!-- svelte-ignore a11y_media_has_caption -->
        <video controls playsinline {src} onerror={playbackError} aria-label={file.name}></video>
      {/if}
    {:else if audio || video}
      <button type="button" disabled={busy} onclick={() => fetchFile(true)} aria-label={t('files.loadName', { name: file.name })}>{t('files.load')}</button>
    {/if}
    {#if busy}<span role="status">{t('common.loading')}</span>{/if}
    {#if error}<span class="error" role="alert">{error}</span>{/if}
  {/if}
</div>

<style>
  .file-chip { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; min-width: 0; max-width: 100%; padding: 5px 8px; border-radius: 10px; background: var(--surface-2); }
  bdi { overflow-wrap: anywhere; min-width: 0; }
  button { min-height: var(--target); padding: 6px 10px; }
  audio, video { display: block; width: 100%; max-width: 480px; max-height: 360px; }
</style>
