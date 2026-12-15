<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Shows Markdown (see lib/markdown.ts). A video becomes a player only when someone presses play. -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';
  import { renderMarkdown } from '../lib/markdown';

  let { source, class: cls = '' }: { source: string; class?: string } = $props();
  const html = $derived(renderMarkdown(source));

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
<div class="md {cls}" onclick={play}>{@html html}</div>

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
</style>
