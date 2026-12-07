<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Reports from members and coaches about comments, messages, announcements or people: what was
     written (as it was when reported), by whom, and what to do about it. Admins only. -->
<script lang="ts">
  import { onMount } from 'svelte';
  import { api } from '../lib/api';
  import { dateTime } from '../lib/format';
  import { route } from '../lib/router.svelte';
  import { tz, type PersonRef } from '../lib/session.svelte';

  interface Report {
    id: string; kind: 'comment' | 'announcement' | 'user'; targetId: string; reporter: PersonRef | null; author: PersonRef | null;
    reason: string; details: string | null; snapshot: string | null; status: string; createdAt: string;
    handledBy?: PersonRef | null; handledAt?: string | null;
  }
  let open = $state<Report[]>([]);
  let closed = $state<Report[] | null>(null);
  let error = $state('');
  let busy = $state('');
  let el = $state<HTMLElement>();

  async function load() { open = await api.get<Report[]>('/admin/reports').catch((e) => { error = e.message; return []; }); }
  onMount(async () => {
    await load();
    if (route.params.get('tab') === 'reports') el?.scrollIntoView({ block: 'start' });
  });

  const REASON: Record<string, string> = {
    harassment: 'Harassment or bullying', inappropriate: 'Inappropriate or offensive', spam: 'Spam or advertising',
    'self-harm': 'Someone may be at risk of harm', other: 'Something else',
  };
  const KIND: Record<string, string> = { comment: 'A comment or message', announcement: 'An announcement', chat: 'A group chat post or comment', user: 'A person' };
  const STATUS: Record<string, string> = { dismissed: 'Dismissed', removed: 'Removed', disabled: 'Removed and account disabled' };
  const who = (p: PersonRef | null | undefined) => (p ? p.displayName || p.email : 'a deleted account');

  async function act(r: Report, action: 'dismiss' | 'remove' | 'disable') {
    if (action === 'disable' && !confirm(`Remove this and disable ${who(r.author)}'s account? They're signed out everywhere; you can re-enable them under Accounts.`)) return;
    busy = r.id; error = '';
    try { open = await api.post<Report[]>(`/admin/reports/${r.id}`, { action }); if (closed) showClosed(); }
    catch (e) { error = e instanceof Error ? e.message : 'Could not save'; }
    finally { busy = ''; }
  }
  async function showClosed() { closed = await api.get<Report[]>('/admin/reports?status=closed').catch(() => []); }
</script>

<section class="card reports" bind:this={el} aria-labelledby="reports-h">
  <div class="spread">
    <h2 id="reports-h">Reports {#if open.length}<span class="badge">{open.length}</span>{/if}</h2>
    <button class="link small" onclick={() => (closed ? (closed = null) : showClosed())}>{closed ? 'Hide handled' : 'Show handled'}</button>
  </div>
  <p class="small muted">Members and coaches can report comments, messages, announcements and people. Look at what was written, then dismiss the report, remove it, or remove it and disable the author's account.</p>
  {#if error}<p class="error small" role="alert">{error}</p>{/if}
  {#if !open.length}<p class="small">Nothing to look at.</p>{/if}
  <ul>
    {#each open as r (r.id)}
      <li>
        <div class="small muted">{KIND[r.kind]} by <strong>{who(r.author)}</strong>, reported by {who(r.reporter)} · {dateTime(r.createdAt, tz())}</div>
        <div><strong>{REASON[r.reason] ?? r.reason}</strong>{#if r.reason === 'self-harm'} <span class="small warn">Reach out to them directly if you can.</span>{/if}</div>
        {#if r.details}<p class="small">"{r.details}"</p>{/if}
        {#if r.snapshot}<blockquote class="small">{r.snapshot}</blockquote>{/if}
        <div class="row">
          <button class="small-btn" disabled={busy === r.id} onclick={() => act(r, 'dismiss')}>Dismiss</button>
          {#if r.kind !== 'user'}<button class="small-btn" disabled={busy === r.id} onclick={() => act(r, 'remove')}>Remove it</button>{/if}
          {#if r.author}<button class="small-btn danger" disabled={busy === r.id} onclick={() => act(r, 'disable')}>{r.kind === 'user' ? 'Disable account' : 'Remove and disable account'}</button>{/if}
        </div>
      </li>
    {/each}
  </ul>
  {#if closed}
    <h3>Handled</h3>
    {#if !closed.length}<p class="small muted">None yet.</p>{/if}
    <ul>
      {#each closed as r (r.id)}
        <li class="small">{KIND[r.kind]} by {who(r.author)} · {REASON[r.reason] ?? r.reason} · <strong>{STATUS[r.status] ?? r.status}</strong> by {who(r.handledBy)}{r.handledAt ? ` · ${dateTime(r.handledAt, tz())}` : ''}</li>
      {/each}
    </ul>
  {/if}
</section>

<style>
  .reports { margin-bottom: 16px; }
  ul { list-style: none; padding: 0; margin: 8px 0 0; }
  li { border-top: 1px solid var(--border); padding: 10px 0; display: grid; gap: 4px; }
  blockquote { margin: 0; padding: 6px 10px; border-left: 3px solid var(--border); background: var(--surface-2); white-space: pre-wrap; overflow-wrap: anywhere; }
  .badge { background: var(--accent); color: #fff; border-radius: 10px; padding: 0 8px; font-size: 0.8rem; vertical-align: middle; }
  .warn { color: var(--accent-text); }
  .row { display: flex; gap: 8px; flex-wrap: wrap; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
  .link { border: 0; background: none; padding: 0; color: var(--accent-text); cursor: pointer; }
  h3 { font-size: 0.85rem; margin: 14px 0 0; color: var(--text-secondary); }
  p { margin: 0; }
</style>
