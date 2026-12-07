<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- A message with tags rendered by snippets, so a translation can put a link anywhere in its sentence:
     en.json: "more": "Check-ins are on the <link>Check-ins page</link>."
     <Trans key="today.more">{#snippet link(text)}<a href="#/checkins">{text}</a>{/snippet}</Trans>
     Tags without a snippet show as plain text. -->
<script lang="ts">
  import type { Snippet } from 'svelte';
  import { parts, type MessageKey, type Values } from '../lib/i18n.svelte';

  let { key, values, ...snippets }: { key: MessageKey; values?: Values; [tag: string]: Snippet<[string]> | unknown } = $props();
  const segs = $derived(parts(key, values));
</script>

{#each segs as s, i (i)}{#if s.tag && typeof snippets[s.tag] === 'function'}{@render (snippets[s.tag] as Snippet<[string]>)(s.text)}{:else}{s.text}{/if}{/each}
