<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Pictures to attach to a post, task or announcement: uploads to the writer's own photos (the server
     shrinks them and strips their metadata, including location), with a preview and a remove button. -->
<script lang="ts">
  import { uploadPhoto } from '../lib/media';
  import Photo from './Photo.svelte';

  let { photos = $bindable([]), max = 4, disabled = false, label = 'Add a picture' }: {
    photos?: string[]; max?: number; disabled?: boolean; label?: string;
  } = $props();
  let busy = $state(false);
  let error = $state('');

  async function add(e: Event) {
    const input = e.currentTarget as HTMLInputElement;
    const files = [...(input.files ?? [])].slice(0, max - photos.length);
    input.value = '';
    busy = true; error = '';
    try { for (const f of files) photos = [...photos, (await uploadPhoto(f)).id]; }
    catch (err) { error = err instanceof Error ? err.message : 'Could not upload the picture'; }
    finally { busy = false; }
  }
</script>

<div class="attach-row">
  {#each photos as p (p)}
    <span class="pending"><Photo id={p} thumb alt="Picture to attach" size={64} /><button type="button" class="x" aria-label="Remove picture" onclick={() => (photos = photos.filter((x) => x !== p))}>✕</button></span>
  {/each}
  {#if photos.length < max}
    <label class="pick small" class:disabled={disabled || busy}>
      {busy ? 'Uploading…' : `+ ${label}`}
      <input type="file" accept="image/*" multiple onchange={add} disabled={disabled || busy} />
    </label>
  {/if}
</div>
{#if error}<p class="error small" role="alert">{error}</p>{/if}

<style>
  .attach-row { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
  .pending { position: relative; }
  .x { position: absolute; top: -6px; right: -6px; width: 22px; height: 22px; padding: 0; border-radius: 50%; font-size: 0.7rem; line-height: 1; }
  .pick { border: 1px dashed var(--border); border-radius: 8px; padding: 6px 10px; cursor: pointer; color: var(--text-secondary); }
  .pick:focus-within { outline: 2px solid var(--accent); }
  .pick.disabled { opacity: 0.5; cursor: default; }
  .pick input { position: absolute; width: 1px; height: 1px; opacity: 0; }
</style>
