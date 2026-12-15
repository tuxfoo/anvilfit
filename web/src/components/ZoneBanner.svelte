<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- When the account's time zone isn't this device's, days start at the wrong hour. An account still
     on UTC (the old default) is switched quietly; otherwise (travel) it offers to switch with one
     tap, or to keep it (asked again only for another zone). -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { session } from '../lib/session.svelte';
  import type { UserSettings } from '../lib/types';

  const device = (() => { try { return Intl.DateTimeFormat().resolvedOptions().timeZone; } catch { return null; } })();
  const key = 'anvilfit.zoneKept';
  let kept = $state(localStorage.getItem(key));
  let busy = $state(false);
  let error = $state('');
  const account = $derived(session.settings?.timeZone ?? 'UTC');
  /** Same offset now and in six months: the same clock, whatever the name (UTC vs Etc/UTC). */
  function sameClock(a: string, b: string): boolean {
    const off = (z: string, d: Date) => new Intl.DateTimeFormat('en-US', { timeZone: z, timeZoneName: 'longOffset' }).formatToParts(d).find((p) => p.type === 'timeZoneName')?.value;
    try { const now = new Date(), later = new Date(Date.now() + 182 * 86_400_000); return off(a, now) === off(b, now) && off(a, later) === off(b, later); }
    catch { return a === b; }
  }
  const differs = $derived(!!device && !session.viewing && !!session.settings && !sameClock(account, device));
  // UTC is what accounts were left on before they took the zone of the device that made them: not a
  // choice anyone made, so switch without asking. Another zone (travelling) is asked about.
  const leftOnUtc = $derived(differs && sameClock(account, 'UTC'));
  let tried = false;
  $effect(() => { if (leftOnUtc && !tried) { tried = true; use(); } });
  const show = $derived(differs && !leftOnUtc && kept !== `${account}|${device}`);

  async function use() {
    if (busy) return;
    busy = true; error = '';
    try { session.settings = await api.put<UserSettings>('/settings/time-zone', { timeZone: device }); }
    catch (e) { error = e instanceof Error ? e.message : t('common.couldNotSave'); }
    finally { busy = false; }
  }
  function keep() { kept = `${account}|${device}`; localStorage.setItem(key, kept); }
</script>

{#if show}
  <div class="zone" role="status">
    <span>{t('zone.differs', { account, device: device! })}</span>
    <span class="row">
      <button class="primary" disabled={busy} onclick={use}>{t('zone.use', { zone: device! })}</button>
      <button onclick={keep}>{t('zone.keep', { zone: account })}</button>
    </span>
    {#if error}<span class="error small" role="alert">{error}</span>{/if}
  </div>
{/if}

<style>
  .zone {
    display: flex; gap: 12px; align-items: center; justify-content: space-between; flex-wrap: wrap;
    background: var(--surface-2); border: 1px solid var(--accent); border-radius: var(--radius); padding: 8px 12px; margin-bottom: 16px;
  }
  .row { display: flex; gap: 8px; flex-wrap: wrap; }
</style>
