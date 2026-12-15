<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';
  import { recovery } from '../lib/recovery.svelte';
  let { dialog = '' }: { dialog?: string } = $props();
</script>

{#if recovery.visible && recovery.dialog === dialog}
  <div class="banner spread" role="status">
    {t('common.draftRestored')}
    <button type="button" onclick={() => (recovery.visible = false)}>{t('common.dismiss')}</button>
  </div>
{/if}
