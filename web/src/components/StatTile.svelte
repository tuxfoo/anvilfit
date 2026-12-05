<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<script lang="ts">
  let { label, value, note = '' }: { label: string; value: string; note?: string } = $props();
</script>

<div class="card tile">
  <div class="label small muted">{label}</div>
  <div class="value">{value}</div>
  {#if note}<div class="small muted">{note}</div>{/if}
</div>

<style>
  .tile { display: grid; gap: 2px; align-content: start; }
  .value { font-size: 1.6rem; font-weight: 650; }
</style>
