<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- How much of the start and end of shared routes is hidden from coaches. One setting for every route,
     saved as soon as it's changed (on Account and next to "Share this route" on a workout). -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { session } from '../lib/session.svelte';
  import type { UserSettings } from '../lib/types';

  let { busy = $bindable(false), hint = false }: { busy?: boolean; hint?: boolean } = $props();
  const METRES = [0, 100, 200, 500, 1000];
  let error = $state('');
  let saved = $state(false);
  const name = (m: number) => (m === 0 ? t('account.dontHide') : m === 1000 ? t('account.n1Km') : t('units.metres', { v: m }));

  async function set(select: HTMLSelectElement) {
    if (!session.settings) return;
    if (busy) return;
    busy = true; error = ''; saved = false;
    try { session.settings = await api.put<UserSettings>('/settings', { ...session.settings, routePrivacyM: +select.value }); saved = true; }
    catch (e) {
      select.value = String(session.settings.routePrivacyM ?? 200);
      error = e instanceof Error ? e.message : t('common.couldNotSave');
    }
    finally { busy = false; }
  }
</script>

<label class="privacy small">{t('account.hideStartEndShared')}
  <select value={String(session.settings?.routePrivacyM ?? 200)} disabled={busy} onchange={(e) => set(e.currentTarget)}>
    {#each METRES as m (m)}<option value={String(m)}>{name(m)}</option>{/each}
  </select>
  {#if saved}<span class="muted" role="status">{t('routePrivacy.saved')}</span>{/if}
</label>
{#if hint}<p class="small muted">{t('routePrivacy.hint')}</p>{/if}
{#if error}<p class="small error" role="alert">{error}</p>{/if}

<style>
  .privacy { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
</style>
