<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Passkeys: sign in with the phone's or computer's lock (fingerprint, face, PIN) instead of a password. -->
<script lang="ts">
  import { accountStep } from '../lib/focus';
  import { latestOnly } from '../lib/latest';
  import { intlLocale, t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { browserName } from '../lib/device';
  import { relativeTime } from '../lib/format';
  import { addPasskey, passkeyError, passkeysAvailable, type Passkey } from '../lib/passkeys';

  let list = $state<Passkey[] | null>(null);
  let adding = $state(false);
  let password = $state('');
  let label = $state(browserName(navigator.userAgent));
  let busy = $state(false);
  let error = $state('');
  let message = $state('');

  const gate = latestOnly();
  async function load() {
    const run = gate.start();
    try {
      const data = await api.get<Passkey[]>('/account/passkeys');
      if (gate.stale(run)) return;
      list = data;
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : t('common.somethingWrong'); }
  }
  load();

  async function add(e: SubmitEvent) {
    e.preventDefault();
    if (busy) return;
    busy = true; error = ''; message = '';
    try {
      const p = await addPasskey(password, label);
      message = t('passkeys.added', { label: p.label });
      adding = false; password = '';
      await load();
    } catch (err) { error = passkeyError(err); }
    finally { busy = false; }
  }

  async function remove(p: Passkey) {
    if (!confirm(t('passkeys.confirmRemove', { label: p.label }))) return;
    if (busy) return;
    busy = true; error = '';
    try { await api.del(`/account/passkeys/${p.id}`); await load(); }
    catch (err) { error = err instanceof Error ? err.message : t('passkeys.couldNotRemove'); }
    finally { busy = false; }
  }
</script>

<section class="card section" aria-labelledby="passkeys-h">
  <h2 id="passkeys-h">{t('passkeys.passkeys')}</h2>
  <p class="small">{t('passkeys.signPhonesComputersScreen')}</p>
  {#if list === null}
    {#if !error}<p class="muted small">{t('common.loading')}</p>{/if}
  {:else}
    {#if list.length}
      <ul class="list">
        {#each list as p (p.id)}
          <li>
            <div>
              <strong>{p.label}</strong>
              <div class="small muted">{t('passkeys.addedOn', { date: new Date(p.createdAt).toLocaleDateString(intlLocale()) })}{p.lastUsed ? t('passkeys.lastUsed', { when: relativeTime(p.lastUsed) }) : t('passkeys.notUsed')}</div>
            </div>
            <button type="button" disabled={busy} onclick={() => remove(p)} aria-label={t('passkeys.removeLabel', { label: p.label })}>{t('passkeys.remove')}</button>
          </li>
        {/each}
      </ul>
    {/if}
    {#if !passkeysAvailable()}
      <p class="small muted">{t('passkeys.browserCantMakePasskeys')}</p>
    {:else if adding}
      <form class="stack" onsubmit={add}>
        <label>{t('passkeys.password')} <input use:accountStep aria-describedby={error ? 'passkeys-error' : undefined} type="password" bind:value={password} required autocomplete="current-password" /></label>
        <label>{t('passkeys.name')} <input bind:value={label} maxlength="60" placeholder={t('passkeys.eGMyPhone')} /></label>
        <div class="row">
          <button class="primary" disabled={busy}>{busy ? t('passkeys.waiting') : t('passkeys.add')}</button>
          <button type="button" onclick={() => { adding = false; password = ''; error = ''; }}>{t('common.cancel')}</button>
        </div>
      </form>
    {:else}
      <button type="button" class="primary" onclick={() => { adding = true; message = ''; }}>{t('passkeys.addPasskeyDevice')}</button>
    {/if}
  {/if}
  {#if error}<p class="error small" role="alert" id="passkeys-error">{error} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.reload')}</button></p>{/if}
  <p class="small" role="status" class:sr-only={!message}>{message}</p>
</section>

<style>
  /* Same spacing as the Account page's own cards. */
  .section { margin-top: 16px; }
  .list { list-style: none; padding: 0; margin: 0 0 12px; display: grid; gap: 8px; }
  .list li { display: flex; justify-content: space-between; align-items: center; gap: 12px; border-bottom: 1px solid var(--border); padding-bottom: 8px; }
  .stack { display: grid; gap: 8px; max-width: 360px; }
  .row { display: flex; gap: 8px; flex-wrap: wrap; }
</style>
