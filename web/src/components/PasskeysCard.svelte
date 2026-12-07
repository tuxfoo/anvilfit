<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Passkeys: sign in with the phone's or computer's lock (fingerprint, face, PIN) instead of a password. -->
<script lang="ts">
  import { intlLocale } from '../lib/i18n.svelte';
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

  async function load() { list = await api.get<Passkey[]>('/account/passkeys').catch(() => []); }
  load();

  async function add(e: SubmitEvent) {
    e.preventDefault();
    busy = true; error = ''; message = '';
    try {
      const p = await addPasskey(password, label);
      message = `Added "${p.label}". Next time, choose "Sign in with a passkey".`;
      adding = false; password = '';
      await load();
    } catch (err) { error = passkeyError(err); }
    finally { busy = false; }
  }

  async function remove(p: Passkey) {
    if (!confirm(`Remove the passkey "${p.label}"? It won't sign in here any more (also delete it from the device if you like).`)) return;
    busy = true; error = '';
    try { await api.del(`/account/passkeys/${p.id}`); await load(); }
    catch (err) { error = err instanceof Error ? err.message : 'Could not remove it'; }
    finally { busy = false; }
  }
</script>

<section class="card section" aria-labelledby="passkeys-h">
  <h2 id="passkeys-h">Passkeys</h2>
  <p class="small">Sign in with your phone's or computer's screen lock (fingerprint, face or PIN) instead of typing your password. A passkey only works on this site, so it can't be phished.</p>
  {#if list === null}
    <p class="muted small">Loading…</p>
  {:else}
    {#if list.length}
      <ul class="list">
        {#each list as p (p.id)}
          <li>
            <div>
              <strong>{p.label}</strong>
              <div class="small muted">Added {new Date(p.createdAt).toLocaleDateString(intlLocale())}{p.lastUsed ? ` · last used ${relativeTime(p.lastUsed)}` : ' · not used yet'}</div>
            </div>
            <button type="button" disabled={busy} onclick={() => remove(p)} aria-label={`Remove passkey ${p.label}`}>Remove</button>
          </li>
        {/each}
      </ul>
    {/if}
    {#if !passkeysAvailable()}
      <p class="small muted">This browser can't make passkeys here. They need the site on HTTPS (or localhost) and a recent browser.</p>
    {:else if adding}
      <form class="stack" onsubmit={add}>
        <label>Your password <input type="password" bind:value={password} required autocomplete="current-password" /></label>
        <label>Name for it <input bind:value={label} maxlength="60" placeholder="e.g. My phone" /></label>
        <div class="row">
          <button class="primary" disabled={busy}>{busy ? 'Waiting for the device…' : 'Add passkey'}</button>
          <button type="button" onclick={() => { adding = false; password = ''; error = ''; }}>Cancel</button>
        </div>
      </form>
    {:else}
      <button type="button" class="primary" onclick={() => { adding = true; message = ''; }}>Add a passkey on this device</button>
    {/if}
  {/if}
  {#if error}<p class="error small" role="alert">{error}</p>{/if}
  {#if message}<p class="small" role="status">{message}</p>{/if}
</section>

<style>
  /* Same spacing as the Account page's own cards. */
  .section { margin-top: 16px; }
  .list { list-style: none; padding: 0; margin: 0 0 12px; display: grid; gap: 8px; }
  .list li { display: flex; justify-content: space-between; align-items: center; gap: 12px; border-bottom: 1px solid var(--border); padding-bottom: 8px; }
  .stack { display: grid; gap: 8px; max-width: 360px; }
  .row { display: flex; gap: 8px; flex-wrap: wrap; }
</style>
