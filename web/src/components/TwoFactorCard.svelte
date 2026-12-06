<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!--
  Two-step sign-in with an authenticator app (any TOTP app: Aegis, FreeOTP, 2FAS, a password manager).
  Turning it on: password, then scan the QR code (or type the key), then confirm with a code.
  Recovery codes are shown once.
-->
<script lang="ts">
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

  async function load() { status = await api.get<Status>('/account/two-factor').catch(() => null); }
  load();

  function reset() { password = ''; code = ''; error = ''; setup = null; }

  async function run(fn: () => Promise<void>) {
    busy = true; error = ''; message = '';
    try { await fn(); } catch (e) { error = e instanceof Error ? e.message : 'Something went wrong'; }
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
      reset(); step = 'idle'; message = 'Two-step sign-in is off.';
    }
    await load();
  }); };

  async function copyCodes() {
    await navigator.clipboard?.writeText(codes.join('\n')).then(() => { copied = true; }).catch(() => {});
  }

  function downloadCodes() {
    const blob = new Blob([`Recovery codes (each works once):\n\n${codes.join('\n')}\n`], { type: 'text/plain' });
    const a = document.createElement('a');
    a.href = URL.createObjectURL(blob); a.download = 'recovery-codes.txt'; a.click();
    setTimeout(() => URL.revokeObjectURL(a.href), 1000);
  }

  // The key in groups of four, for typing it into an app by hand.
  const grouped = $derived(setup?.secret.match(/.{1,4}/g)?.join(' ') ?? '');
</script>

<section class="card section" aria-labelledby="twofactor-h">
  <h2 id="twofactor-h">Two-step sign-in</h2>
  {#if !status}
    <p class="muted small">Loading…</p>
  {:else if step === 'codes'}
    <p>Save these recovery codes somewhere safe, away from your phone. Each one signs you in once if you lose your authenticator app. They won't be shown again.</p>
    <ol class="codes">{#each codes as c}<li><code>{c}</code></li>{/each}</ol>
    <div class="row">
      <button type="button" onclick={copyCodes}>{copied ? 'Copied' : 'Copy'}</button>
      <button type="button" onclick={downloadCodes}>Download</button>
      <button type="button" class="primary" onclick={() => { codes = []; copied = false; step = 'idle'; }}>I've saved them</button>
    </div>
  {:else if status.enabled}
    <p><strong>On.</strong> Signing in asks for a code from your authenticator app. Recovery codes left: {status.recoveryCodesLeft}.</p>
    {#if status.recoveryCodesLeft <= 3}<p class="small warn">You're running out of recovery codes: make new ones.</p>{/if}
    {#if step === 'manage'}
      <form class="stack" onsubmit={manage}>
        <p class="small">{action === 'recovery' ? 'New recovery codes replace the old ones.' : 'Turn off two-step sign-in?'} Confirm with your password and a current code.</p>
        <label>Password <input type="password" bind:value={password} required autocomplete="current-password" /></label>
        <label>Code <input bind:value={code} required autocomplete="one-time-code" maxlength="20" spellcheck="false" /></label>
        <div class="row">
          <button class={action === 'disable' ? 'danger' : 'primary'} disabled={busy}>{action === 'recovery' ? 'Make new codes' : 'Turn off'}</button>
          <button type="button" onclick={() => { reset(); step = 'idle'; }}>Cancel</button>
        </div>
      </form>
    {:else}
      <div class="row">
        <button type="button" onclick={() => { action = 'recovery'; step = 'manage'; }}>New recovery codes</button>
        <button type="button" onclick={() => { action = 'disable'; step = 'manage'; }}>Turn off</button>
      </div>
    {/if}
  {:else if step === 'password'}
    <form class="stack" onsubmit={begin}>
      <label>Your password <input type="password" bind:value={password} required autocomplete="current-password" /></label>
      <div class="row">
        <button class="primary" disabled={busy}>Next</button>
        <button type="button" onclick={() => { reset(); step = 'idle'; }}>Cancel</button>
      </div>
    </form>
  {:else if step === 'scan' && setup}
    <p class="small">Scan this with your authenticator app (for example Aegis, FreeOTP, 2FAS or your password manager), then enter the 6-digit code it shows.</p>
    <div class="scan">
      <QrCode text={setup.uri} size={200} label="QR code for your authenticator app" />
      <div class="stack">
        <p class="small muted">Can't scan? Type this key into the app (time-based):</p>
        <code class="key">{grouped}</code>
        <form class="stack" onsubmit={confirm}>
          <label>Code from the app <input bind:value={code} required autocomplete="one-time-code" inputmode="numeric" maxlength="6" pattern="[0-9]{'{'}6{'}'}" /></label>
          <div class="row">
            <button class="primary" disabled={busy}>Turn on</button>
            <button type="button" onclick={() => { reset(); step = 'idle'; }}>Cancel</button>
          </div>
        </form>
      </div>
    </div>
  {:else}
    <p class="small">Off. With it on, signing in also needs a code from an app on your phone, so a stolen password alone isn't enough.</p>
    <button type="button" class="primary" onclick={() => { step = 'password'; }}>Turn on</button>
  {/if}
  {#if error}<p class="error small" role="alert">{error}</p>{/if}
  {#if message}<p class="small" role="status">{message}</p>{/if}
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
  .warn { color: var(--warning, #b45309); }
</style>
