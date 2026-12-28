<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';
  let { label, value, note = '', onclick }: { label: string; value: string; note?: string; onclick?: () => void } = $props();
</script>

{#if onclick}
  <button class="card tile clickable" {onclick} aria-label={note ? t('common.tileLabelNote', { label, value, note }) : t('common.tileLabel', { label, value })}>
    <span class="label small muted">{label}</span>
    <span class="value">{value}</span>
    {#if note}<span class="small muted">{note}</span>{/if}
  </button>
{:else}
  <div class="card tile">
    <div class="label small muted">{label}</div>
    <div class="value">{value}</div>
    {#if note}<div class="small muted">{note}</div>{/if}
  </div>
{/if}

<style>
  .tile { min-width: 0; overflow-wrap: anywhere; display: grid; gap: 2px; align-content: start; }
  .value { font-size: 1.6rem; font-weight: 650; }
  .clickable { text-align: left; font: inherit; color: inherit; cursor: pointer; }
  .clickable:hover { border-color: var(--accent-text); }
</style>
