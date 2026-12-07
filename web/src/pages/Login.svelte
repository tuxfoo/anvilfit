<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<script lang="ts">
  import { browserName } from '../lib/device';
  import { passkeyError, passkeysAvailable, signInWithPasskey } from '../lib/passkeys';
  import { tick, untrack } from 'svelte';
  import { ApiError, api, auth } from '../lib/api';
  import { loadSession } from '../lib/session.svelte';
  import { branding } from '../lib/branding.svelte';
  import BrandMark from '../components/BrandMark.svelte';
  import { renderMarkdown } from '../lib/markdown';
  import { loadRules, type CommunityRules } from '../lib/rules';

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
  $effect(() => { if (mode === 'register' && !rules) loadRules().then((r) => (rules = r)).catch(() => {}); });
  // Second step for accounts with two-step sign-in: a code from the authenticator app, or a recovery code.
  let needCode = $state(false);
  let code = $state('');
  let codeInput = $state<HTMLInputElement | null>(null);
  // Whether "Create account" is offered. Assume open until the server says otherwise.
  interface DemoInfo { password: string; accounts: { email: string; name: string; role: string; about: string }[] }
  let registration = $state<{ open: boolean; firstUser: boolean; demo?: DemoInfo | null }>({ open: true, firstUser: false });
  api.get<{ open: boolean; firstUser: boolean; demo?: DemoInfo | null }>('/auth/registration')
    .then((r) => { registration = r; if (r.firstUser) mode = 'register'; })
    .catch(() => {});
  if (invite) api.get<InvitePreview>(`/auth/invite?token=${encodeURIComponent(invite)}`)
    .then((o) => { offer = o; mode = 'register'; if (o.email) email = o.email; })
    .catch((e) => (inviteError = e instanceof Error ? e.message : 'This invite can’t be used.'));

  async function withPasskey() {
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
    busy = true;
    try {
      if (mode === 'register') await api.post('/auth/register', { email, password, displayName, acceptRules: agreed, ...(offer ? { invite } : {}) });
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
      if (needCode && err instanceof ApiError && err.status === 401) { error = "That code isn't right, or it was already used. Wait for the next one."; code = ''; return; }
      error = err instanceof Error ? err.message : 'Something went wrong';
    } finally {
      busy = false;
    }
  }
</script>

<div class="wrap">
  <form class="card" onsubmit={submit}>
    <BrandMark size="login" />
    {#if branding.welcome}<p class="welcome">{branding.welcome}</p>{/if}
    {#if registration.demo && mode === 'signin' && !needCode}
      <div class="demo small">
        <strong>This is a demo server.</strong> Everyone here is made up, and it all resets every night. Try one of these
        (password <code>{registration.demo.password}</code>), or create your own account:
        <ul>
          {#each registration.demo.accounts as d (d.email)}
            <li><button type="button" class="link-btn" onclick={() => { email = d.email; password = registration.demo!.password; }}>{d.name}</button> <span class="muted">· {d.about}</span></li>
          {/each}
        </ul>
      </div>
    {/if}
    {#if offer && mode === 'register'}
      <p class="invite small" role="status">
        You're invited to join {offer.role === 'COACH' ? 'as a coach' : 'as a member'}{offer.coach ? `, coached by ${offer.coach}` : ''}{offer.group ? ` (${offer.group})` : ''}.
      </p>
    {:else if inviteError}<p class="error small" role="alert">{inviteError}</p>{/if}
    <p class="muted small">
      {#if mode === 'signin'}Sign in to your account.
      {:else if registration.firstUser}Create the first account. It becomes this server's admin.
      {:else}Create an account.{/if}
    </p>
    {#if mode === 'register'}
      <label>Name <input bind:value={displayName} autocomplete="name" /></label>
    {/if}
    {#if needCode}
      <p class="small">Two-step sign-in is on for {email}.</p>
      <label>Code from your authenticator app
        <input bind:this={codeInput} bind:value={code} required autocomplete="one-time-code" maxlength="20" spellcheck="false" placeholder="123456" />
      </label>
      <p class="muted small">Lost your phone? Enter one of your recovery codes instead.</p>
    {:else}
      <label>Email <input type="email" bind:value={email} required autocomplete="email" readonly={!!(offer?.email && mode === 'register')} /></label>
      <label>Password
        <input type="password" bind:value={password} required minlength={mode === 'register' ? 10 : undefined}
          autocomplete={mode === 'signin' ? 'current-password' : 'new-password'} />
      </label>
    {/if}
    {#if mode === 'register' && !needCode}
      <label class="agree"><input type="checkbox" bind:checked={agreed} required /> I agree to the community rules</label>
      {#if rules}
        <details class="rules small"><summary>Read the community rules</summary><div class="md">{@html renderMarkdown(rules.text)}</div></details>
      {/if}
    {/if}
    {#if error}<p class="error small" role="alert">{error}</p>{/if}
    <button class="primary" disabled={busy}>{needCode ? 'Continue' : mode === 'signin' ? 'Sign in' : 'Create account'}</button>
    {#if mode === 'signin' && !needCode && passkeysAvailable()}
      <button type="button" disabled={busy} onclick={withPasskey}>Sign in with a passkey</button>
    {/if}
    {#if needCode}
      <button type="button" onclick={() => { needCode = false; code = ''; password = ''; error = ''; }}>Back</button>
    {:else if offer}
      <button type="button" onclick={() => { mode = mode === 'signin' ? 'register' : 'signin'; error = ''; }}>
        {mode === 'signin' ? 'Use the invite: create an account' : 'I already have an account'}
      </button>
    {:else if registration.open && !registration.firstUser}
      <button type="button" onclick={() => { mode = mode === 'signin' ? 'register' : 'signin'; error = ''; }}>
        {mode === 'signin' ? 'Create an account' : 'I already have an account'}
      </button>
    {:else if !registration.open}
      <p class="small muted">New sign-ups are closed on this server. Ask its admin for an account.</p>
    {/if}
  </form>
</div>

<style>
  .demo { border: 1px dashed var(--border); border-radius: 8px; padding: 10px 12px; }
  .demo ul { margin: 6px 0 0; padding-left: 18px; display: grid; gap: 4px; }
  .link-btn { border: 0; background: none; padding: 0; color: var(--accent-text); cursor: pointer; font: inherit; text-decoration: underline; }
  .agree { display: flex; gap: 8px; align-items: center; font-size: 0.9rem; }
  .rules summary { cursor: pointer; color: var(--text-secondary); }
  .rules .md { max-height: 240px; overflow: auto; padding-right: 4px; }
  .wrap { min-height: 100vh; display: grid; place-items: center; padding: 16px; }
  form { width: min(380px, 100%); display: grid; gap: 12px; }
  .welcome { margin: 0; white-space: pre-line; text-align: center; }
  .invite { margin: 0; background: var(--surface-2); border-radius: 8px; padding: 8px 10px; }
</style>
