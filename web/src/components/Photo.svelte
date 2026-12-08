<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- One private photo by media id. -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';
  import { photoUrl } from '../lib/media';

  /** size = square box; height (with size as width) = a portrait or landscape box. Photos are cropped to fill it. */
  let { id, thumb = false, alt, size, height, memberId }: {
    id: string; thumb?: boolean; alt: string; size?: number; height?: number;
    /** Whose account it's in, when that isn't the member being viewed. */
    memberId?: string;
  } = $props();
  let src = $state<string | null>(null);
  let failed = $state(false);
  $effect(() => {
    src = null; failed = false;
    photoUrl(id, thumb, memberId).then((u) => (src = u), () => (failed = true));
  });
</script>

{#if src}
  <img {src} {alt} style:width={size ? `${size}px` : undefined} style:height={size ? `${height ?? size}px` : undefined} class:sq={!!size} />
{:else}
  <span class="ph" style:width={size ? `${size}px` : undefined} style:height={size ? `${height ?? size}px` : undefined} role="img" aria-label={failed ? t('photos.unavailable', { alt }) : alt}></span>
{/if}

<style>
  img { display: block; max-width: 100%; border-radius: 8px; }
  img.sq { object-fit: cover; }
  .ph { display: block; background: var(--surface-2); border-radius: 8px; min-width: 24px; min-height: 24px; }
</style>
