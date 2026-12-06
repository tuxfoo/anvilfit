<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Opened from a reset link an admin passed on: #/reset?token=… (the token never reaches server logs). -->
<script lang="ts">
  import { api } from '../lib/api';
  import { route, go } from '../lib/router.svelte';
  import { session, signOut } from '../lib/session.svelte';
  import BrandMark from '../components/BrandMark.svelte';

  const token = route.params.get('token') ?? '';
  let password = $state('');
  let repeat = $state('');
  let error = $state('');
  let done = $state(false);
  let busy = $state(false);

  async function submit(e: SubmitEvent) {
    e.preventDefault();
    error = '';
    if (password !== repeat) { error = "The passwords don't match."; return; }
    busy = true;
    try {
      await api.post('/auth/reset', { token, password });
      done = true;
      // Whoever was signed in on this browser (maybe someone else) is signed out.
      if (session.me) await signOut();
    } catch (err) { error = err instanceof Error ? err.message : 'Something went wrong'; }
    finally { busy = false; }
  }
</script>

<div class="wrap">
  <form class="card" onsubmit={submit}>
    <BrandMark size="login" />
    {#if done}
      <p>Your password is changed. You've been signed out everywhere; sign in with the new one.</p>
      <button type="button" class="primary" onclick={() => go('today')}>Sign in</button>
    {:else if !token}
      <p class="error">This link is incomplete. Ask your admin for a new one.</p>
    {:else}
      <p class="muted small">Choose a new password (at least 10 characters).</p>
      <label>New password <input type="password" bind:value={password} required minlength="10" autocomplete="new-password" /></label>
      <label>New password again <input type="password" bind:value={repeat} required minlength="10" autocomplete="new-password" /></label>
      {#if error}<p class="error small" role="alert">{error}</p>{/if}
      <button class="primary" disabled={busy}>{busy ? 'Saving…' : 'Set password'}</button>
    {/if}
  </form>
</div>

<style>
  .wrap { min-height: 100vh; display: grid; place-items: center; padding: 16px; }
  form { width: min(380px, 100%); display: grid; gap: 12px; }
</style>
