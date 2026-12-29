<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Shows Markdown (see lib/markdown.ts). A video becomes a player only when someone presses play. Pictures in the
     text are the post's own photos, fetched with the sign-in like the gallery's ([memberId]: whose account they're in). -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';
  import { renderMarkdown } from '../lib/markdown';
  import { photoUrl } from '../lib/media';

  let { source, class: cls = '', memberId }: { source: string; class?: string; memberId?: string } = $props();
  const html = $derived(renderMarkdown(source));
  let root: HTMLDivElement;

  // Each render makes new <img>s: load them, and free the blob URLs when they go.
  $effect(() => {
    void html;
    const urls: string[] = [];
    let live = true;
    for (const fig of root.querySelectorAll<HTMLElement>('figure.inline-photo[data-photo]')) {
      const img = fig.querySelector('img');
      if (!img) continue;
      photoUrl(fig.dataset.photo!, false, memberId).then((u) => { if (live) { urls.push(u); img.src = u; } else URL.revokeObjectURL(u); },
        () => { fig.classList.add('missing'); img.alt = t('photos.notAvailable'); });
    }
    return () => { live = false; urls.forEach((u) => URL.revokeObjectURL(u)); };
  });

  function play(e: MouseEvent) {
    const btn = (e.target as HTMLElement).closest('.video-play');
    const box = btn?.closest<HTMLElement>('.video');
    const src = box?.dataset.embed;
    if (!box || !src || !/^https:\/\//.test(src)) return;
    const frame = document.createElement('iframe');
    frame.src = src;
    frame.title = t('video.chip', { provider: box.dataset.provider ?? '' });
    frame.allow = 'autoplay; fullscreen; picture-in-picture; encrypted-media';
    frame.allowFullscreen = true;
    frame.referrerPolicy = 'strict-origin-when-cross-origin';
    frame.setAttribute('sandbox', 'allow-scripts allow-same-origin allow-presentation allow-popups');
    btn!.replaceWith(frame);
  }
</script>

<!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_static_element_interactions (the play buttons inside are real buttons) -->
<div class="md {cls}" bind:this={root} onclick={play}>{@html html}</div>

<style>
  .md :global(p) { margin: 0.3em 0; }
  .md :global(h3) { font-size: 1.05rem; margin: 0.7em 0 0.2em; }
  .md :global(ul), .md :global(ol) { margin: 0.3em 0; padding-left: 1.4em; }
  .md :global(.video) { margin: 0.5em 0; max-width: 560px; display: grid; gap: 4px; }
  .md :global(.video-play), .md :global(.video iframe) {
    width: 100%; aspect-ratio: 16 / 9; border: 0; border-radius: 8px; display: block;
  }
  .md :global(.video-play) {
    background: #111; color: #fff; cursor: pointer; display: grid; place-content: center; justify-items: center; gap: 4px; font: inherit;
  }
  .md :global(.video-play:hover .video-icon), .md :global(.video-play:focus-visible .video-icon) { transform: scale(1.1); }
  .md :global(.video-icon) { font-size: 2rem; width: 64px; height: 64px; border-radius: 50%; background: rgba(255, 255, 255, 0.15); display: grid; place-content: center; transition: transform 0.1s; }
  .md :global(.video-note) { font-size: 0.75rem; opacity: 0.75; }
  .md :global(.video-link) { font-size: 0.8rem; justify-self: start; }
  .md :global(.inline-photo) { margin: 0.5em 0; }
  .md :global(.inline-photo img) { display: block; max-width: min(100%, 560px); max-height: 70vh; height: auto; border-radius: 8px; background: var(--surface-2); min-height: 48px; }
  .md :global(.inline-photo.missing img) { min-height: 0; padding: 8px; font-size: 0.85rem; color: var(--text-secondary); }
</style>
