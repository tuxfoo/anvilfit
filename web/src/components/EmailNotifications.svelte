<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Notifications by email: confirm the address first, then each one as it happens or a morning
     digest, for the kinds chosen. Shown only when the server sends email. -->
<script lang="ts">
  import Resource from './Resource.svelte';
  import { onceWhileBusy } from '../lib/resilience';
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { session } from '../lib/session.svelte';
  import type { UserSettings } from '../lib/types';

  let { kinds }: { kinds: string[][] } = $props();
  interface EmailStatus { address: string; verified: boolean; serverSends: boolean }
  let status = $state<EmailStatus | null>(null);
  let msg = $state('');
  let error = $state('');
  let busy = $state(false);

  const pref = $derived(session.settings?.email ?? { mode: 'off' as const, off: [] });

  async function sendLink() {
    if (busy) return;
    busy = true; msg = error = '';
    try { await api.post('/account/email/confirm'); msg = t('emailNotify.linkSent', { address: status!.address }); }
    catch (e) { error = e instanceof Error ? e.message : t('common.somethingWrong'); }
    finally { busy = false; }
  }
  const save = onceWhileBusy(async (next: UserSettings['email']) => {
    if (!session.settings) return;
    error = '';
    try { session.settings = await api.put<UserSettings>('/settings', { ...session.settings, email: next }); }
    catch (e) { error = e instanceof Error ? e.message : t('common.couldNotSave'); }
  });
  function setKind(kind: string, on: boolean) {
    const off = new Set(pref.off);
    if (on) off.delete(kind); else off.add(kind);
    save({ ...pref, off: [...off] });
  }
</script>

<Resource read={() => api.get<EmailStatus>('/account/email')} apply={(s) => { status = s; }} />

{#if status?.serverSends}
  <section class="card section">
    <h2>{t('emailNotify.title')}</h2>
    {#if !status.verified}
      <p class="small">{t('emailNotify.confirmFirst', { address: status.address })}</p>
      <button class="primary" disabled={busy} onclick={sendLink}>{t('emailNotify.sendLink')}</button>
    {:else}
      <p class="small muted">{t('emailNotify.intro', { address: status.address })}</p>
      <fieldset class="modes">
        <legend class="sr-only">{t('emailNotify.title')}</legend>
        {#each ['off', 'instant', 'daily'] as const as m (m)}
          <label class="check"><input type="radio" name="email-mode" value={m} checked={pref.mode === m} onchange={() => save({ ...pref, mode: m })} /> {t(`emailNotify.mode.${m}`)}</label>
        {/each}
      </fieldset>
      {#if pref.mode !== 'off'}
        <fieldset class="share">
          <legend class="small">{t('emailNotify.which')}</legend>
          {#each kinds as [k, label] (k)}
            <label class="check"><input type="checkbox" checked={!pref.off.includes(k)} onchange={(e) => setKind(k, e.currentTarget.checked)} /> {label}</label>
          {/each}
        </fieldset>
        <p class="small muted">{t('emailNotify.english')}</p>
      {/if}
    {/if}
    {#if msg}<p class="small" role="status">{msg}</p>{/if}
    {#if error}<p class="small error" role="alert">{error}</p>{/if}
  </section>
{/if}

<style>
  .section { margin-top: 16px; }
  .modes, .share { border: 0; padding: 0; margin: 8px 0; display: grid; gap: 2px; }
  .check { display: flex; gap: 8px; align-items: center; color: var(--text-primary); font-size: 0.9rem; margin: 4px 0; }
</style>
