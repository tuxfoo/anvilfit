<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<script lang="ts">
  import { num } from '../lib/format';
  import type { Snippet } from 'svelte';
  import { t } from '../lib/i18n.svelte';

  let { count, label, children }: { count: number; label: string; children: Snippet<[number]> } = $props();
  // Long heart-rate series can contain thousands of samples.
  const size = 50;
  let open = $state(false);
  let page = $state(0);
  const pages = $derived(Math.ceil(count / size));
  const start = $derived(Math.min(page, pages - 1) * size);
</script>

{#if count}
  <details class="small" bind:open>
    <summary>{t('common.chartValues')} · {label}</summary>
    {#if open}
      {#if pages > 1}
        <label>{t('common.readingRange')}
          <select value={start / size} onchange={(e) => (page = Number(e.currentTarget.value))}>
            {#each Array(pages) as _, i}
              <option value={i}>{num(i * size + 1)}–{num(Math.min(count, (i + 1) * size))}</option>
            {/each}
          </select>
        </label>
      {/if}
      <ol start={start + 1}>
        {#each Array(Math.min(size, count - start)) as _, i}
          <li>{@render children(start + i)}</li>
        {/each}
      </ol>
    {/if}
  </details>
{/if}
