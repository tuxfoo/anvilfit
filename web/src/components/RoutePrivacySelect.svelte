<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- How much of the start and end of shared routes is hidden from coaches. One setting for every route,
     saved as soon as it's changed (on Account and next to "Share this route" on a workout). -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';
  import { saveSettings, session } from '../lib/session.svelte';

  let { busy = $bindable(false), hint = false }: { busy?: boolean; hint?: boolean } = $props();
  const METRES = [0, 100, 200, 500, 1000];
  const errorId = $props.id();
  let error = $state('');
  let saved = $state(false);
  const name = (m: number) => (m === 0 ? t('account.dontHide') : m === 1000 ? t('account.n1Km') : t('units.metres', { v: m }));

  async function set(select: HTMLSelectElement) {
    if (!session.settings) return;
    if (busy) return;
    busy = true; error = ''; saved = false;
    try { await saveSettings({ set: { routePrivacyM: +select.value } }); saved = true; }
    catch (e) {
      select.value = String(session.settings.routePrivacyM ?? 200);
      error = e instanceof Error ? e.message : t('common.couldNotSave');
    }
    finally { busy = false; }
  }
</script>

<label class="privacy small">{t('account.hideStartEndShared')}
  <select aria-describedby={error ? errorId : undefined} value={String(session.settings?.routePrivacyM ?? 200)} disabled={busy} onchange={(e) => set(e.currentTarget)}>
    {#each METRES as m (m)}<option value={String(m)}>{name(m)}</option>{/each}
  </select>
  <span class="muted" role="status" class:sr-only={!saved}>{saved ? t('routePrivacy.saved') : ''}</span>
</label>
{#if hint}<p class="small muted">{t('routePrivacy.hint')}</p>{/if}
{#if error}<p class="small error" id={errorId} role="alert">{error}</p>{/if}

<style>
  .privacy { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
</style>
