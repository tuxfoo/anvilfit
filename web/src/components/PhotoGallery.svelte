<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Pictures on a post, task or announcement: thumbnails that open full size. -->
<script lang="ts">
  import { showDialog } from '../lib/dialog';
  import { t } from '../lib/i18n.svelte';
  import Photo from './Photo.svelte';

  let { photos, alt = t('photos.picture'), size = 96 }: { photos: string[]; alt?: string; size?: number } = $props();
  const headingId = $props.id();
  let dialog: HTMLDialogElement;
  let open = $state<string | null>(null);
  function show(p: string) { open = p; showDialog(dialog); }
</script>

{#if photos.length}
  <div class="gallery">
    {#each photos as p, i (p)}
      <button type="button" class="thumb" onclick={() => show(p)} aria-label={t('photos.open', { name: alt, n: i + 1, count: photos.length })}>
        <Photo id={p} thumb {alt} {size} />
      </button>
    {/each}
  </div>
{/if}
<dialog bind:this={dialog} onclose={() => (open = null)} aria-labelledby={headingId}>
  <h2 id={headingId} class="sr-only">{alt}</h2>
  {#if open}<Photo id={open} {alt} />{/if}
  <button type="button" class="close" onclick={() => dialog.close()}>{t('common.close')}</button>
</dialog>

<style>
  .gallery { display: flex; gap: 6px; flex-wrap: wrap; }
  .thumb { padding: 0; border: 0; background: none; cursor: zoom-in; border-radius: 8px; }
  dialog { border: 0; padding: 8px; background: var(--surface-1); border-radius: var(--radius); max-width: min(900px, 96vw); }
  dialog::backdrop { background: rgba(0, 0, 0, 0.7); }
  dialog :global(img) { max-height: 80vh; margin: 0 auto; }
  .close { display: block; margin: 8px auto 0; }
</style>
