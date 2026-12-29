<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Pictures to attach to a post, task or announcement: uploads to the writer's own photos (the server
     shrinks them and strips their metadata, including location), with a preview and a remove button. -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';
  import { uploadPhoto } from '../lib/media';
  import Photo from './Photo.svelte';

  let { photos = $bindable([]), max = 4, disabled = false, label = t('photos.add') }: {
    photos?: string[]; max?: number; disabled?: boolean; label?: string;
  } = $props();
  let busy = $state(false);
  const errorId = $props.id();
  let error = $state('');

  async function add(e: Event) {
    const input = e.currentTarget as HTMLInputElement;
    const files = [...(input.files ?? [])].slice(0, max - photos.length);
    input.value = '';
    if (busy) return;
    busy = true; error = '';
    try { for (const f of files) photos = [...photos, (await uploadPhoto(f)).id]; }
    catch (err) { error = err instanceof Error ? err.message : t('photos.couldNotUpload'); }
    finally { busy = false; }
  }
</script>

<div class="attach-row">
  {#each photos as p (p)}
    <span class="pending"><Photo id={p} thumb alt={t('photos.toAttach')} size={64} /><button type="button" class="x" aria-label={t('photos.remove')} onclick={() => (photos = photos.filter((x) => x !== p))}>✕</button></span>
  {/each}
  {#if photos.length < max}
    <label class="pick small" class:disabled={disabled || busy}>
      {busy ? t('photos.uploading') : t('photos.addLabel', { label })}
      <input aria-describedby={error ? errorId : undefined} type="file" accept="image/*" multiple onchange={add} disabled={disabled || busy} />
    </label>
  {/if}
</div>
{#if error}<p class="error small" id={errorId} role="alert">{error}</p>{/if}

<style>
  .attach-row { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
  .pending { position: relative; }
  .x { position: absolute; top: -6px; right: -6px; width: 22px; height: 22px; padding: 0; border-radius: 50%; font-size: 0.7rem; line-height: 1; }
  .pick { display: inline-flex; align-items: center; min-height: var(--target); border: 1px dashed var(--border); border-radius: 8px; padding: 6px 10px; cursor: pointer; color: var(--text-secondary); }
  .pick:focus-within { outline: 2px solid var(--focus); }
  .pick.disabled { opacity: 0.5; cursor: default; }
  .pick input { position: absolute; width: 1px; height: 1px; opacity: 0; }
</style>
