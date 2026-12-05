<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<script lang="ts">
  import { api, auth } from '../lib/api';
  import { loadSession } from '../lib/session.svelte';
  import { branding } from '../lib/branding.svelte';
  import BrandMark from '../components/BrandMark.svelte';

  let mode = $state<'signin' | 'register'>('signin');
  let email = $state('');
  let password = $state('');
  let displayName = $state('');
  let error = $state('');
  let busy = $state(false);
  // Whether "Create account" is offered. Assume open until the server says otherwise.
  let registration = $state({ open: true, firstUser: false });
  api.get<{ open: boolean; firstUser: boolean }>('/auth/registration')
    .then((r) => { registration = r; if (r.firstUser) mode = 'register'; })
    .catch(() => {});

  async function submit(e: SubmitEvent) {
    e.preventDefault();
    error = '';
    busy = true;
    try {
      if (mode === 'register') await api.post('/auth/register', { email, password, displayName });
      const res = await api.post<{ token: string }>('/auth/login', { email, password, deviceLabel: `Web (${navigator.userAgent.slice(0, 60)})` });
      auth.set(res.token);
      await loadSession();
    } catch (err) {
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
    <p class="muted small">
      {#if mode === 'signin'}Sign in to your account.
      {:else if registration.firstUser}Create the first account. It becomes this server's admin.
      {:else}Create an account.{/if}
    </p>
    {#if mode === 'register'}
      <label>Name <input bind:value={displayName} autocomplete="name" /></label>
    {/if}
    <label>Email <input type="email" bind:value={email} required autocomplete="email" /></label>
    <label>Password
      <input type="password" bind:value={password} required minlength={mode === 'register' ? 10 : undefined}
        autocomplete={mode === 'signin' ? 'current-password' : 'new-password'} />
    </label>
    {#if error}<p class="error small" role="alert">{error}</p>{/if}
    <button class="primary" disabled={busy}>{mode === 'signin' ? 'Sign in' : 'Create account'}</button>
    {#if registration.open && !registration.firstUser}
      <button type="button" onclick={() => { mode = mode === 'signin' ? 'register' : 'signin'; error = ''; }}>
        {mode === 'signin' ? 'Create an account' : 'I already have an account'}
      </button>
    {:else if !registration.open}
      <p class="small muted">New sign-ups are closed on this server. Ask its admin for an account.</p>
    {/if}
  </form>
</div>

<style>
  .wrap { min-height: 100vh; display: grid; place-items: center; padding: 16px; }
  form { width: min(380px, 100%); display: grid; gap: 12px; }
  .welcome { margin: 0; white-space: pre-line; text-align: center; }
</style>
