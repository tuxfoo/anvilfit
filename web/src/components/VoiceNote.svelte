<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- A voice note in a message: fetched with the sign-in token (it's private) and played from a blob URL. -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';
  import { voiceUrl } from '../lib/media';

  let { id, memberId, label = t('voice.note') }: {
    id: string;
    /** Whose account it's in, when that isn't the member being viewed. */
    memberId?: string;
    label?: string;
  } = $props();
  let src = $state<string | null>(null);
  let failed = $state(false);
  $effect(() => {
    let live = true;
    src = null; failed = false;
    const url = voiceUrl(id, memberId);
    url.then((u) => { if (live) src = u; }, () => { if (live) failed = true; });
    return () => {
      live = false;
      url.then((u) => URL.revokeObjectURL(u), () => {});
    };
  });
</script>

{#if src}
  <audio controls preload="metadata" {src} aria-label={label}></audio>
{:else}
  <span class="ph small muted" role="img" aria-label={failed ? t('voice.notAvailable') : label}>{failed ? t('voice.notAvailable') : '🎙 …'}</span>
{/if}

<style>
  audio { display: block; width: 100%; max-width: 320px; height: max(36px, var(--target)); }
  .ph { display: inline-block; padding: 8px 12px; background: var(--surface-2); border-radius: 18px; }
</style>
