<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- The one Attach button for posts, messages, tasks and announcements. Pictures (the most common) go up as photos:
     the server shrinks them and strips their metadata, including location. Other files go up as attachments. -->
<script lang="ts">
  import { onDestroy } from 'svelte';
  import { uploadFile, type StoredFile } from '../lib/attachments';
  import { uploadPhoto } from '../lib/media';
  import { t } from '../lib/i18n.svelte';
  import FileChip from './FileChip.svelte';
  import Photo from './Photo.svelte';

  let { files = $bindable([]), photos = $bindable([]), uploading = $bindable(false), disabled = false, max = 4,
    previews = true, memberId, asMember = false }: {
    files?: StoredFile[]; photos?: string[]; uploading?: boolean; disabled?: boolean; max?: number;
    /** Show thumbnails of the pictures here (off when the caller shows them itself). */
    previews?: boolean;
    /** Whose account pictures go to: the member a coach is writing on (see uploadPhoto). */
    memberId?: string; asMember?: boolean;
  } = $props();
  let percent = $state(0);
  let error = $state('');
  const errorId = $props.id();
  const controller = new AbortController();
  onDestroy(() => { controller.abort(); uploading = false; });
  // Pictures first: they are what people attach most.
  const pictureExtensions = ['.png', '.jpg', '.jpeg', '.jfif', '.gif', '.bmp'];
  const accept = 'image/*,' + pictureExtensions.join(',') + ',.pdf,.txt,.csv,.docx,.xlsx,.pptx,.odt,.ods,.odp,.mp3,.m4a,.aac,.ogg,.opus,.mp4,.webm';
  let picture = $state(false);
  const full = $derived(photos.length + files.length >= max);

  function hasRoom() {
    if (full) error = t('files.overflow', { count: max });
    return !full;
  }

  async function add(e: Event) {
    const input = e.currentTarget as HTMLInputElement;
    const selected = [...(input.files ?? [])];
    input.value = '';
    if (uploading || disabled) return;
    uploading = true; error = '';
    try {
      for (const file of selected) {
        if (!hasRoom()) break;
        percent = 0;
        picture = file.type.startsWith('image/') ||
          ((!file.type || file.type === 'application/octet-stream') && pictureExtensions.some(ext => file.name.toLowerCase().endsWith(ext)));
        // The editor can finish an inline picture while this upload is in flight.
        if (picture) {
          const id = (await uploadPhoto(file, { memberId, asMember, signal: controller.signal })).id;
          if (controller.signal.aborted || !hasRoom()) return;
          photos = [...photos, id];
        } else {
          const stored = await uploadFile(file, p => percent = p, controller.signal);
          if (controller.signal.aborted || !hasRoom()) return;
          files = [...files, stored];
        }
      }
    } catch (e) {
      if (!controller.signal.aborted) error = e instanceof Error ? e.message : t('files.failed');
    }
    finally { if (!controller.signal.aborted) uploading = false; }
  }
</script>

{#if previews}
  {#each photos as p (p)}
    <span class="pending"><Photo id={p} thumb alt={t('photos.toAttach')} size={64} {memberId} /><button type="button" class="x" aria-label={t('photos.remove')} onclick={() => (photos = photos.filter((x) => x !== p))}>✕</button></span>
  {/each}
{/if}
{#each files as file (file.id)}
  <FileChip {file} remove={() => files = files.filter(f => f.id !== file.id)} />
{/each}
{#if !full}
  <label class="file-add small" class:disabled={disabled || uploading}>
    {t('files.add')}
    <input type="file" multiple onchange={add} disabled={disabled || uploading} aria-describedby={error ? errorId : undefined} {accept} />
  </label>
{/if}
{#if uploading}<span role="status" class="small">{picture ? t('photos.uploading') : t('files.uploading', { percent })}</span>{/if}
{#if error}<span id={errorId} class="error small" role="alert">{error}</span>{/if}

<style>
  .file-add { position: relative; display: inline-flex; align-items: center; border: 1px dashed var(--border); border-radius: 8px; padding: 6px 10px; min-height: var(--target); cursor: pointer; }
  .file-add:focus-within { outline: 2px solid var(--focus); }
  .disabled { opacity: 0.5; cursor: default; }
  input { position: absolute; width: 1px; height: 1px; opacity: 0; }
  .pending { position: relative; }
  .x { position: absolute; top: -6px; right: -6px; width: 22px; height: 22px; padding: 0; border-radius: 50%; font-size: 0.7rem; line-height: 1; }
</style>
