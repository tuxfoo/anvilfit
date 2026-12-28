<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!--
  Two-step sign-in with an authenticator app (any TOTP app: Aegis, FreeOTP, 2FAS, a password manager).
  Turning it on: password, then scan the QR code (or type the key), then confirm with a code.
  Recovery codes are shown once.
-->
<script lang="ts">
  import { accountStep } from '../lib/focus';
  import { latestOnly } from '../lib/latest';
  import Trans from './Trans.svelte';
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import QrCode from './QrCode.svelte';

  interface Status { enabled: boolean; recoveryCodesLeft: number }
  interface Setup { secret: string; uri: string }

  let status = $state<Status | null>(null);
  let step = $state<'idle' | 'password' | 'scan' | 'codes' | 'manage'>('idle');
  let action = $state<'recovery' | 'disable'>('disable');
  let password = $state('');
  let code = $state('');
  let setup = $state<Setup | null>(null);
  let codes = $state<string[]>([]);
  let busy = $state(false);
  let error = $state('');
  let message = $state('');
  let copied = $state(false);

  const gate = latestOnly();
  async function load() {
    const run = gate.start();
    try {
      const data = await api.get<Status>('/account/two-factor');
      if (gate.stale(run)) return;
      status = data;
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : t('common.somethingWrong'); }
  }
  load();

  function reset() { password = ''; code = ''; error = ''; setup = null; }

  async function run(fn: () => Promise<void>) {
    if (busy) return;
    busy = true; error = ''; message = '';
    try { await fn(); } catch (e) { error = e instanceof Error ? e.message : t('common.somethingWrong'); }
    finally { busy = false; }
  }

  const begin = (e: SubmitEvent) => { e.preventDefault(); run(async () => {
    setup = await api.post<Setup>('/account/two-factor/setup', { password });
    password = ''; step = 'scan';
  }); };

  const confirm = (e: SubmitEvent) => { e.preventDefault(); run(async () => {
    codes = (await api.post<{ codes: string[] }>('/account/two-factor/enable', { code })).codes;
    reset(); step = 'codes'; await load();
  }); };

  const manage = (e: SubmitEvent) => { e.preventDefault(); run(async () => {
    if (action === 'recovery') {
      codes = (await api.post<{ codes: string[] }>('/account/two-factor/recovery-codes', { password, code })).codes;
      reset(); step = 'codes';
    } else {
      await api.post('/account/two-factor/disable', { password, code });
      reset(); step = 'idle'; message = t('twoFactor.off');
    }
    await load();
  }); };

  async function copyCodes() {
    await navigator.clipboard?.writeText(codes.join('\n')).then(() => { copied = true; }).catch(() => {});
  }

  function downloadCodes() {
    const blob = new Blob([`${t('twoFactor.codesFile')}\n\n${codes.join('\n')}\n`], { type: 'text/plain' });
    const a = document.createElement('a');
    a.href = URL.createObjectURL(blob); a.download = 'recovery-codes.txt'; a.click();
    setTimeout(() => URL.revokeObjectURL(a.href), 1000);
  }

  // The key in groups of four, for typing it into an app by hand.
  const grouped = $derived(setup?.secret.match(/.{1,4}/g)?.join(' ') ?? '');
</script>

<section class="card section" aria-labelledby="twofactor-h">
  <h2 id="twofactor-h">{t('twoFactor.twoStepSign')}</h2>
  {#if !status}
    {#if !error}<p class="muted small">{t('common.loading')}</p>{/if}
  {:else if step === 'codes'}
    <p tabindex="-1" use:accountStep>{t('twoFactor.saveTheseRecoveryCodes')}</p>
    <ol class="codes">{#each codes as c}<li><code>{c}</code></li>{/each}</ol>
    <div class="row">
      <button aria-live="polite" type="button" onclick={copyCodes}>{copied ? t('twoFactor.copied') : t('twoFactor.copy')}</button>
      <button type="button" onclick={downloadCodes}>{t('twoFactor.download')}</button>
      <button type="button" class="primary" onclick={() => { codes = []; copied = false; step = 'idle'; }}>{t('twoFactor.iveSavedThem')}</button>
    </div>
  {:else if status.enabled}
    <p><Trans key="twoFactor.onStatus" values={{ count: status.recoveryCodesLeft }}>{#snippet strong(s: string)}<strong>{s}</strong>{/snippet}</Trans></p>
    {#if status.recoveryCodesLeft <= 3}<p class="small warn">{t('twoFactor.youreRunningOutRecovery')}</p>{/if}
    {#if step === 'manage'}
      <form class="stack" onsubmit={manage}>
        <p class="small">{action === 'recovery' ? t('twoFactor.confirmRecovery') : t('twoFactor.confirmDisable')}</p>
        <label>{t('twoFactor.password')} <input use:accountStep aria-describedby={error ? 'twofactor-error' : undefined} type="password" bind:value={password} required autocomplete="current-password" /></label>
        <label>{t('twoFactor.code')} <input aria-describedby={error ? 'twofactor-error' : undefined} bind:value={code} required autocomplete="one-time-code" maxlength="20" spellcheck="false" /></label>
        <div class="row">
          <button class={action === 'disable' ? 'danger' : 'primary'} disabled={busy}>{action === 'recovery' ? t('twoFactor.makeCodes') : t('twoFactor.turnOff')}</button>
          <button type="button" onclick={() => { reset(); step = 'idle'; }}>{t('common.cancel')}</button>
        </div>
      </form>
    {:else}
      <div class="row">
        <button type="button" onclick={() => { action = 'recovery'; step = 'manage'; }}>{t('twoFactor.newRecoveryCodes')}</button>
        <button type="button" onclick={() => { action = 'disable'; step = 'manage'; }}>{t('twoFactor.turnOff')}</button>
      </div>
    {/if}
  {:else if step === 'password'}
    <form class="stack" onsubmit={begin}>
      <label>{t('twoFactor.password2')} <input use:accountStep aria-describedby={error ? 'twofactor-error' : undefined} type="password" bind:value={password} required autocomplete="current-password" /></label>
      <div class="row">
        <button class="primary" disabled={busy}>{t('twoFactor.next')}</button>
        <button type="button" onclick={() => { reset(); step = 'idle'; }}>{t('common.cancel')}</button>
      </div>
    </form>
  {:else if step === 'scan' && setup}
    <p class="small" tabindex="-1" use:accountStep>{t('twoFactor.scanAuthenticatorAppExample')}</p>
    <div class="scan">
      <QrCode text={setup.uri} size={200} label={t('twoFactor.qrLabel')} />
      <div class="stack">
        <p class="small muted">{t('twoFactor.cantScanTypeKey')}</p>
        <code class="key">{grouped}</code>
        <form class="stack" onsubmit={confirm}>
          <label>{t('twoFactor.codeFromApp')} <input aria-describedby={error ? 'twofactor-error' : undefined} bind:value={code} required autocomplete="one-time-code" inputmode="numeric" maxlength="6" pattern="[0-9]{'{'}6{'}'}" /></label>
          <div class="row">
            <button class="primary" disabled={busy}>{t('twoFactor.turn')}</button>
            <button type="button" onclick={() => { reset(); step = 'idle'; }}>{t('common.cancel')}</button>
          </div>
        </form>
      </div>
    </div>
  {:else}
    <p class="small">{t('twoFactor.offSigningAlsoNeeds')}</p>
    <button type="button" class="primary" onclick={() => { step = 'password'; }}>{t('twoFactor.turn')}</button>
  {/if}
  {#if error}<p class="error small" role="alert" id="twofactor-error">{error} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.reload')}</button></p>{/if}
  <p class="small" role="status" class:sr-only={!message}>{message}</p>
</section>

<style>
  /* Same spacing as the Account page's own cards. */
  .section { margin-top: 16px; }
  .row { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
  .stack { display: grid; gap: 8px; max-width: 360px; }
  .scan { display: flex; gap: 16px; flex-wrap: wrap; align-items: flex-start; }
  .key { font-size: 1rem; letter-spacing: 0.05em; user-select: all; max-width: 22ch; }
  .codes { columns: 2; padding-left: 1.5em; font-size: 1rem; }
  .codes li { margin: 2px 0; }
  .warn { color: var(--warning-text); }
</style>
