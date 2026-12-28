<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<script lang="ts">
  import { focusOverflow } from '../lib/focus';
  import Resource from '../components/Resource.svelte';
  import { browserName } from '../lib/device';
  import { passkeyError, passkeysAvailable, signInWithPasskey } from '../lib/passkeys';
  import { tick, untrack } from 'svelte';
  import { ApiError, api, auth } from '../lib/api';
  import { loadSession } from '../lib/session.svelte';
  import { branding } from '../lib/branding.svelte';
  import BrandMark from '../components/BrandMark.svelte';
  import { renderMarkdown } from '../lib/markdown';
  import { loadRules, type CommunityRules } from '../lib/rules';
  import { t } from '../lib/i18n.svelte';
  import Trans from '../components/Trans.svelte';
  import LanguagePicker from '../components/LanguagePicker.svelte';

  /** From an invite link (#/join?invite=…): sign up with it even when sign-ups are closed. */
  let { invite: inviteProp = '' }: { invite?: string } = $props();
  const invite = untrack(() => inviteProp);
  interface InvitePreview { role: 'MEMBER' | 'COACH'; coach: string | null; group: string | null; email: string | null }
  let offer = $state<InvitePreview | null>(null);
  let inviteError = $state('');

  let mode = $state<'signin' | 'register'>('signin');
  let email = $state('');
  let password = $state('');
  let displayName = $state('');
  let error = $state('');
  let busy = $state(false);
  // Sign-up: agree to the server's community rules (needed before writing to anyone).
  let agreed = $state(false);
  let rules = $state<CommunityRules | null>(null);
  // Second step for accounts with two-step sign-in: a code from the authenticator app, or a recovery code.
  let needCode = $state(false);
  let code = $state('');
  let codeInput = $state<HTMLInputElement | null>(null);
  // Whether "Create account" is offered. Assume open until the server says otherwise.
  interface DemoInfo { password: string; accounts: { email: string; name: string; role: string; about: string }[] }
  let registration = $state<{ open: boolean; firstUser: boolean; demo?: DemoInfo | null; email?: boolean }>({ open: true, firstUser: false });
  const loadInvite = () => api.get<InvitePreview>(`/auth/invite?token=${encodeURIComponent(invite)}`)
    .then((o) => { offer = o; mode = 'register'; if (o.email) email = o.email; })
    .catch((e) => (inviteError = e instanceof Error ? e.message : t('login.inviteBad')));

  if (invite) loadInvite();

  async function withPasskey() {
    if (busy) return;
    error = ''; busy = true;
    try {
      const res = await signInWithPasskey(browserName(navigator.userAgent));
      auth.set(res.token);
      await loadSession();
    } catch (err) { error = passkeyError(err); }
    finally { busy = false; }
  }

  async function submit(e: SubmitEvent) {
    e.preventDefault();
    error = '';
    if (busy) return;
    busy = true;
    try {
      if (mode === 'register') {
        await api.post('/auth/register', { email, password, displayName, acceptRules: agreed, timeZone: Intl.DateTimeFormat().resolvedOptions().timeZone, ...(offer ? { invite } : {}) });
        // Registration succeeded even if the sign-in request below fails.
        mode = 'signin';
      }
      const res = await api.post<{ token: string }>('/auth/login', {
        email, password, deviceLabel: browserName(navigator.userAgent), ...(needCode ? { code } : {}),
      });
      auth.set(res.token);
      await loadSession();
    } catch (err) {
      if (err instanceof ApiError && err.code === 'two_factor_required') {
        needCode = true; code = '';
        await tick(); codeInput?.focus();
        return;
      }
      if (needCode && err instanceof ApiError && err.status === 401) { error = t('login.badCode'); code = ''; return; }
      error = err instanceof Error ? err.message : t('common.somethingWrong');
    } finally {
      busy = false;
    }
  }
  // "Forgot password": a reset link by email (when the server sends email and the address is confirmed).
  let forgotting = $state(false);
  let forgotSent = $state(false);
  async function sendForgot(e: SubmitEvent) {
    e.preventDefault();
    if (busy) return;
    error = ''; busy = true;
    try { await api.post('/auth/forgot', { email }); forgotSent = true; }
    catch (err) { error = err instanceof Error ? err.message : t('common.somethingWrong'); }
    finally { busy = false; }
  }
</script>

<Resource read={() => api.get<typeof registration>('/auth/registration')} apply={(r) => {
  registration = r;
  if (r.firstUser) mode = 'register';
}} />

<div class="wrap">
  {#if forgotting}
  <form class="card" onsubmit={sendForgot}>
    <BrandMark size="login" />
    <p role="status" class:sr-only={!forgotSent}>{forgotSent ? t('login.forgotSent', { email }) : ''}</p>
    {#if !forgotSent}
      <p class="muted small">{t('login.forgotExplain')}</p>
      <label>{t('login.email')} <input type="email" aria-describedby={error ? 'login-error' : undefined} bind:value={email} required autocomplete="email" /></label>
      {#if error}<p class="error small" id="login-error" role="alert">{error}</p>{/if}
      <button class="primary" disabled={busy}>{t('login.forgotSend')}</button>
    {/if}
    <button type="button" onclick={() => { forgotting = false; forgotSent = false; error = ''; }}>{t('login.backToSignIn')}</button>
  </form>
  {:else}
  <form class="card" onsubmit={submit}>
    <BrandMark size="login" />
    {#if branding.welcome}<p class="welcome">{branding.welcome}</p>{/if}
    {#if registration.demo && mode === 'signin' && !needCode}
      <div class="demo small">
        <strong>{t('login.demoTitle')}</strong>
        <Trans key="login.demoAbout" values={{ password: registration.demo.password }}>{#snippet code(text: string)}<code>{text}</code>{/snippet}</Trans>
        <ul>
          {#each registration.demo.accounts as d (d.email)}
            <li><button type="button" class="link-btn" onclick={() => { email = d.email; password = registration.demo!.password; }}>{d.name}</button> <span class="muted">· {d.about}</span></li>
          {/each}
        </ul>
      </div>
    {/if}
    {#if offer && mode === 'register'}
      <p class="invite small" role="status">
        {offer.role === 'COACH' ? t('login.invitedCoach')
          : offer.coach && offer.group ? t('login.invitedByGroup', { coach: offer.coach, group: offer.group })
          : offer.coach ? t('login.invitedBy', { coach: offer.coach })
          : offer.group ? t('login.invitedToGroup', { group: offer.group }) : t('login.invitedMember')}
      </p>
    {:else if inviteError}<p class="error small" role="alert">{inviteError} <button type="button" onclick={() => { inviteError = ''; loadInvite(); }}>{t('common.retry')}</button></p>{/if}
    <p class="muted small">
      {#if mode === 'signin'}{t('login.signInHere')}
      {:else if registration.firstUser}{t('login.firstUser')}
      {:else}{t('login.createHere')}{/if}
    </p>
    {#if mode === 'register'}
      <label>{t('login.name')} <input bind:value={displayName} autocomplete="name" /></label>
    {/if}
    {#if needCode}
      <p class="small">{t('login.twoStepOn', { email })}</p>
      <label>{t('login.code')}
        <input bind:this={codeInput} bind:value={code} aria-invalid={error === t('login.badCode')} aria-describedby={error ? 'login-error' : undefined} required autocomplete="one-time-code" maxlength="20" spellcheck="false" placeholder="123456" />
      </label>
      <p class="muted small">{t('login.lostPhone')}</p>
    {:else}
      <label>{t('login.email')} <input type="email" aria-describedby={error ? 'login-error' : undefined} bind:value={email} required autocomplete="email" readonly={!!(offer?.email && mode === 'register')} /></label>
      <label>{t('login.password')}
        <input type="password" aria-describedby={error ? 'login-error' : undefined} bind:value={password} required minlength={mode === 'register' ? 10 : undefined}
          autocomplete={mode === 'signin' ? 'current-password' : 'new-password'} />
      </label>
    {/if}
    {#if mode === 'register' && !needCode}
      <label class="agree"><input type="checkbox" bind:checked={agreed} required /> {t('login.agree')}</label>
      {#if !rules}<Resource read={loadRules} apply={(r) => { rules = r; }} />{/if}
      {#if rules}
        <details class="rules small"><summary>{t('login.readRules')}</summary><div class="md" role="region" aria-label={t('login.readRules')} use:focusOverflow>{@html renderMarkdown(rules.text)}</div></details>
      {/if}
    {/if}
    {#if error}<p class="error small" id="login-error" role="alert">{error}</p>{/if}
    <button class="primary" disabled={busy}>{needCode ? t('common.continue') : mode === 'signin' ? t('login.signIn') : t('login.createAccount')}</button>
    {#if mode === 'signin' && !needCode && passkeysAvailable()}
      <button type="button" disabled={busy} onclick={withPasskey}>{t('login.passkey')}</button>
    {/if}
    {#if needCode}
      <button type="button" onclick={() => { needCode = false; code = ''; password = ''; error = ''; }}>{t('common.back')}</button>
    {:else if offer}
      <button type="button" onclick={() => { mode = mode === 'signin' ? 'register' : 'signin'; error = ''; }}>
        {mode === 'signin' ? t('login.useInvite') : t('login.haveAccount')}
      </button>
    {:else if registration.open && !registration.firstUser}
      <button type="button" onclick={() => { mode = mode === 'signin' ? 'register' : 'signin'; error = ''; }}>
        {mode === 'signin' ? t('login.offerCreate') : t('login.haveAccount')}
      </button>
    {:else if !registration.open}
      <p class="small muted">{t('login.closed')}</p>
    {/if}
    {#if mode === 'signin' && !needCode && registration.email}
      <button type="button" class="link-btn forgot" onclick={() => { forgotting = true; error = ''; }}>{t('login.forgot')}</button>
    {/if}
    <LanguagePicker compact />
  </form>
  {/if}
</div>

<style>
  .demo { border: 1px dashed var(--border); border-radius: 8px; padding: 10px 12px; }
  .demo ul { margin: 6px 0 0; padding-left: 18px; display: grid; gap: 4px; }
  .link-btn { border: 0; background: none; padding: 0; color: var(--accent-text); cursor: pointer; font: inherit; text-decoration: underline; }
  .forgot { justify-self: center; font-size: 0.9rem; }
  .agree { display: flex; gap: 8px; align-items: center; font-size: 0.9rem; }
  .rules summary { cursor: pointer; color: var(--text-secondary); }
  .rules .md { max-height: 240px; overflow: auto; padding-right: 4px; }
  .wrap { min-height: 100vh; display: grid; place-items: center; padding: 16px; }
  form { width: min(380px, 100%); display: grid; gap: 12px; }
  .welcome { margin: 0; white-space: pre-line; text-align: center; }
  .invite { margin: 0; background: var(--surface-2); border-radius: 8px; padding: 8px 10px; }
</style>
