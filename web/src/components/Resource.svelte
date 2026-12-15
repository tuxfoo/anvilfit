<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- An independent read, with its own retry so a failure doesn't reset the surrounding form. -->
<script lang="ts" generics="T">
  import { readWhileLive } from '../lib/resilience';
  import { t } from '../lib/i18n.svelte';
  let { read, apply }: { read: () => Promise<T>; apply: (value: T) => void } = $props();
  let error = $state('');
  let attempt = $state(0);
  $effect(() => {
    void attempt;
    error = '';
    return readWhileLive(read, apply, (e) => {
      error = e instanceof Error ? e.message : t('common.somethingWrong');
    });
  });
</script>

{#if error}
  <p class="error small" role="alert">{error} <button type="button" onclick={() => attempt++}>{t('common.retry')}</button></p>
{/if}
