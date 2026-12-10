<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Opened from an invite link: #/join?invite=… Signed out: sign up with it. Signed in: say so. -->
<script lang="ts">
  import Trans from '../components/Trans.svelte';
  import { t } from '../lib/i18n.svelte';
  import { go, route } from '../lib/router.svelte';
  import { session, signOut } from '../lib/session.svelte';
  import BrandMark from '../components/BrandMark.svelte';
  import Login from './Login.svelte';

  const invite = route.params.get('invite') ?? '';
  // Signed in on arrival: ask what they meant. Signed in here (just used the invite, or chose
  // "I already have an account"): carry on into the app rather than offer the invite again.
  const arrivedSignedIn = !!session.me;
  $effect(() => { if (session.me && !arrivedSignedIn) go('today'); });
</script>

{#if session.me && arrivedSignedIn}
  <div class="wrap">
    <div class="card box">
      <BrandMark size="login" />
      <p><Trans key="join.signedInAs" values={{ email: session.me.email }}>{#snippet strong(s: string)}<strong>{s}</strong>{/snippet}</Trans></p>
      <p class="small muted">{t('join.useSignOutFirst')}</p>
      <button class="primary" onclick={async () => { await signOut(); location.hash = `#/join?invite=${encodeURIComponent(invite)}`; }}>{t('join.signOutUseInvite')}</button>
      <button onclick={() => go('today')}>{t('join.keepUsing', { email: session.me.email })}</button>
    </div>
  </div>
{:else}
  <Login {invite} />
{/if}

<style>
  .wrap { min-height: 100vh; display: grid; place-items: center; padding: 16px; }
  .box { width: min(420px, 100%); display: grid; gap: 12px; }
  p { margin: 0; }
</style>
