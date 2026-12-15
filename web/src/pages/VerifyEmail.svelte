<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Opened from a confirmation email: #/verify-email?token=… Works signed in or not. -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { route, go } from '../lib/router.svelte';
  import { session } from '../lib/session.svelte';
  import BrandMark from '../components/BrandMark.svelte';

  const token = route.params.get('token') ?? '';
  let phase = $state<'working' | 'done' | 'failed'>(token ? 'working' : 'failed');
  let error = $state(token ? '' : t('verifyEmail.incomplete'));
  function verify() {
    phase = 'working';
    api.post('/auth/verify-email', { token })
      .then(() => { phase = 'done'; })
      .catch((e) => { phase = 'failed'; error = e instanceof Error ? e.message : t('common.somethingWrong'); });
  }
  if (token) verify();
</script>

<div class="wrap">
  <div class="card box">
    <BrandMark size="login" />
    {#if phase === 'working'}
      <p class="muted">{t('verifyEmail.working')}</p>
    {:else if phase === 'done'}
      <p role="status">{t('verifyEmail.done')}</p>
      <button class="primary" onclick={() => go(session.me ? 'account' : 'today')}>{session.me ? t('verifyEmail.toAccount') : t('verifyEmail.signIn')}</button>
    {:else}
      <p class="error" role="alert">{error}{#if token} <button onclick={verify}>{t('common.retry')}</button>{/if}</p>
      <button onclick={() => go(session.me ? 'account' : 'today')}>{session.me ? t('verifyEmail.toAccount') : t('verifyEmail.signIn')}</button>
    {/if}
  </div>
</div>

<style>
  .wrap { min-height: 100vh; display: grid; place-items: center; padding: 16px; }
  .box { width: min(380px, 100%); display: grid; gap: 12px; }
</style>
