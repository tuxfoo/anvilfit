<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Opened from a reset link an admin passed on: #/reset?token=… (the token never reaches server logs). -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';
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
    if (password !== repeat) { error = t('resetPassword.noMatch'); return; }
    if (busy) return;
    busy = true;
    try {
      await api.post('/auth/reset', { token, password });
      done = true;
      // Whoever was signed in on this browser (maybe someone else) is signed out.
      if (session.me) await signOut();
    } catch (err) { error = err instanceof Error ? err.message : t('common.somethingWrong'); }
    finally { busy = false; }
  }
</script>

<div class="wrap">
  <form class="card" onsubmit={submit}>
    <BrandMark size="login" />
    {#if done}
      <p>{t('resetPassword.passwordChangedYouveBeen')}</p>
      <button type="button" class="primary" onclick={() => go('today')}>{t('resetPassword.sign')}</button>
    {:else if !token}
      <p class="error" role="alert">{t('resetPassword.linkIncompleteAskAdmin')}</p>
    {:else}
      <p class="muted small">{t('resetPassword.chooseNewPasswordLeast')}</p>
      <label>{t('resetPassword.newPassword')} <input type="password" bind:value={password} required minlength="10" autocomplete="new-password" /></label>
      <label>{t('resetPassword.newPasswordAgain')} <input type="password" bind:value={repeat} aria-invalid={error === t('resetPassword.noMatch')} aria-describedby={error ? 'resetpassword-error' : undefined} required minlength="10" autocomplete="new-password" /></label>
      {#if error}<p class="error small" id="resetpassword-error" role="alert">{error}</p>{/if}
      <button class="primary" disabled={busy}>{busy ? t('resetPassword.saving') : t('resetPassword.set')}</button>
    {/if}
  </form>
</div>

<style>
  .wrap { min-height: 100vh; display: grid; place-items: center; padding: 16px; }
  form { width: min(380px, 100%); display: grid; gap: 12px; }
</style>
