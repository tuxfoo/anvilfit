<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- For another app's entry the member changed in AnvilFit: undo the change and go back to that app's
     own (latest) version, which also lets the app's later changes through again. -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { originLabel } from '../lib/format';
  import { session } from '../lib/session.svelte';
  import { ORIGIN_ANVILFIT, type SyncRecord } from '../lib/types';

  let { record, onreverted }: { record: SyncRecord; onreverted?: (r: SyncRecord) => void } = $props();
  let busy = $state(false);
  let error = $state('');
  const show = $derived(!!record.userEdited && !session.viewing && record.provenance.origin !== ORIGIN_ANVILFIT && !record.provenance.origin.startsWith('import:'));
  const app = $derived(originLabel(record.provenance.origin));

  async function revert() {
    if (!confirm(t('revert.confirm', { app }))) return;
    if (busy) return;
    busy = true; error = '';
    try { onreverted?.(await api.post<SyncRecord>(`/records/${record.id}/revert`, {})); }
    catch (err) {
      error = err instanceof Error && /kept/.test(err.message)
        ? t('revert.notKept', { app })
        : err instanceof Error ? err.message : t('revert.couldNot');
    } finally { busy = false; }
  }
</script>

{#if show}
  <button type="button" class="small-btn writes" disabled={busy} onclick={revert} title={t('revert.title', { app })}>{t('revert.button', { app })}</button>
  {#if error}<p class="error small" role="alert">{error}</p>{/if}
{/if}

<style>
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
</style>
