<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Server-wide settings and the account list. Admins only (the server enforces this too). -->
<script lang="ts">
  import { api } from '../lib/api';
  import { session } from '../lib/session.svelte';

  interface InstanceSettings { registrationOpen: boolean }
  interface UserSummary { id: string; email: string; displayName: string; isAdmin: boolean; createdAt: string }

  let settings = $state<InstanceSettings | null>(null);
  let users = $state<UserSummary[]>([]);
  let error = $state('');
  let message = $state('');
  let busy = $state(false);

  async function load() {
    try {
      [settings, users] = await Promise.all([
        api.get<InstanceSettings>('/admin/settings'),
        api.get<UserSummary[]>('/admin/users'),
      ]);
    } catch (e) { error = e instanceof Error ? e.message : 'Could not load'; }
  }
  if (session.me?.isAdmin) load();

  async function setRegistration(open: boolean) {
    if (!settings) return;
    busy = true; error = ''; message = '';
    try {
      settings = await api.put<InstanceSettings>('/admin/settings', { ...settings, registrationOpen: open });
      message = open ? 'Sign-ups are open.' : 'Sign-ups are closed.';
    } catch (e) { error = e instanceof Error ? e.message : 'Could not save'; }
    finally { busy = false; }
  }
</script>

<h1>Server admin</h1>
{#if !session.me?.isAdmin}
  <p class="muted">Only this server's admins can see this page.</p>
{:else}
  {#if error}<p class="error" role="alert">{error}</p>{/if}
  <div class="two-col">
    <section class="card">
      <h2>Sign-ups</h2>
      {#if settings}
        <label class="check">
          <input type="checkbox" checked={settings.registrationOpen} disabled={busy}
            onchange={(e) => setRegistration(e.currentTarget.checked)} />
          Allow anyone to create an account
        </label>
        <p class="small muted">
          When this is off, the sign-in page hides "Create an account" and the server refuses new sign-ups.
          Existing accounts are not affected. Takes effect immediately.
        </p>
        {#if message}<p class="small" role="status">{message}</p>{/if}
      {:else}<p class="muted small">Loading…</p>{/if}
    </section>

    <section class="card">
      <h2>Accounts <span class="muted small">({users.length})</span></h2>
      <table>
        <thead><tr><th>Email</th><th>Name</th><th>Role</th><th>Created</th></tr></thead>
        <tbody>
          {#each users as u}
            <tr>
              <td>{u.email}</td><td>{u.displayName}</td><td>{u.isAdmin ? 'Admin' : 'Member'}</td>
              <td class="small">{new Date(u.createdAt).toLocaleDateString()}</td>
            </tr>
          {/each}
        </tbody>
      </table>
      <p class="small muted">Invites, coach roles and gym portals come with the gym features (plan, Phase 3).</p>
    </section>
  </div>
{/if}

<style>
  .check { display: flex; gap: 8px; align-items: center; color: var(--text-primary); }
  table { width: 100%; border-collapse: collapse; font-size: 0.9rem; }
  th, td { text-align: left; padding: 6px 4px; border-top: 1px solid var(--border); }
  thead th { border-top: 0; font-size: 0.8rem; font-weight: 500; color: var(--text-secondary); }
</style>
