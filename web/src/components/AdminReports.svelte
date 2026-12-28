<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Reports from members and coaches about comments, messages, announcements or people: what was
     written (as it was when reported), by whom, and what to do about it. Admins only. -->
<script lang="ts">
  import { latestOnly } from '../lib/latest';
  import Trans from './Trans.svelte';
  import { t, tx } from '../lib/i18n.svelte';
  import { onMount } from 'svelte';
  import { api } from '../lib/api';
  import { num, dateTime } from '../lib/format';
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

  const gate = latestOnly();
  const closedGate = latestOnly();
  async function load() {
    const run = gate.start();
    try {
      const data = await api.get<Report[]>('/admin/reports');
      if (!gate.stale(run)) open = data;
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : t('common.somethingWrong'); }
  }
  onMount(async () => {
    await load();
    if (route.params.get('tab') === 'reports') el?.scrollIntoView({ block: 'start' });
  });

  const reasonOf = (r: string) => tx(`report.reason.${r}`, r);
  const kindOf = (k: string) => tx(`reports.kind.${k}`, k);
  const statusOf = (s: string) => tx(`reports.status.${s}`, s);
  const who = (p: PersonRef | null | undefined) => (p ? p.displayName || p.email : t('reports.deletedAccount'));

  async function act(r: Report, action: 'dismiss' | 'remove' | 'disable') {
    if (busy || (action === 'remove' && !confirm(t('common.confirmDelete')))) return;
    if (action === 'disable' && !confirm(t('reports.confirmDisable', { name: who(r.author) }))) return;
    busy = r.id; error = '';
    gate.start();
    try { open = await api.post<Report[]>(`/admin/reports/${r.id}`, { action }); if (closed) showClosed(); }
    catch (e) { error = e instanceof Error ? e.message : t('common.couldNotSave'); }
    finally { busy = ''; }
  }
  async function showClosed() {
    const run = closedGate.start();
    try {
      const data = await api.get<Report[]>('/admin/reports?status=closed');
      if (!closedGate.stale(run)) closed = data;
    } catch (e) { if (!closedGate.stale(run)) error = e instanceof Error ? e.message : t('common.somethingWrong'); }
  }
</script>

<section class="card reports" bind:this={el} aria-labelledby="reports-h">
  <div class="spread">
    <h2 id="reports-h">{t('reports.title')} {#if open.length}<span class="badge">{num(open.length)}</span>{/if}</h2>
    <button class="link small" onclick={() => (closed ? (closed = null) : showClosed())}>{closed ? t('reports.hideHandled') : t('reports.showHandled')}</button>
  </div>
  <p class="small muted">{t('reports.membersCoachesCanReport')}</p>
  {#if error}<p class="error small" role="alert">{error} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.reload')}</button></p>{/if}
  {#if !open.length}<p class="small">{t('reports.nothingLook')}</p>{/if}
  <ul>
    {#each open as r (r.id)}
      <li>
        <div class="small muted"><Trans key="reports.openLine" values={{ kind: kindOf(r.kind), author: who(r.author), reporter: who(r.reporter), when: dateTime(r.createdAt, tz()) }}>{#snippet strong(s: string)}<strong>{s}</strong>{/snippet}</Trans></div>
        <div><strong>{reasonOf(r.reason)}</strong>{#if r.reason === 'self-harm'}{' '}<span class="small warn">{t('reports.reachOutThemDirectly')}</span>{/if}</div>
        {#if r.details}<p class="small">"{r.details}"</p>{/if}
        {#if r.snapshot}<blockquote class="small">{r.snapshot}</blockquote>{/if}
        <div class="row">
          <button class="small-btn" disabled={busy === r.id} onclick={() => act(r, 'dismiss')}>{t('reports.dismiss')}</button>
          {#if r.kind !== 'user'}<button class="small-btn" disabled={busy === r.id} onclick={() => act(r, 'remove')}>{t('reports.remove')}</button>{/if}
          {#if r.author}<button class="small-btn danger" disabled={busy === r.id} onclick={() => act(r, 'disable')}>{r.kind === 'user' ? t('reports.disableAccount') : t('reports.removeDisable')}</button>{/if}
        </div>
      </li>
    {/each}
  </ul>
  {#if closed}
    <h3>{t('reports.handled')}</h3>
    {#if !closed.length}<p class="small muted">{t('reports.noneYet')}</p>{/if}
    <ul>
      {#each closed as r (r.id)}
        <li class="small"><Trans key="reports.closedLine" values={{ kind: kindOf(r.kind), author: who(r.author), reason: reasonOf(r.reason), status: statusOf(r.status), handler: who(r.handledBy) }}>{#snippet strong(s: string)}<strong>{s}</strong>{/snippet}</Trans>{r.handledAt ? t('reports.handledAt', { when: dateTime(r.handledAt, tz()) }) : ''}</li>
      {/each}
    </ul>
  {/if}
</section>

<style>
  .reports { margin-bottom: 16px; }
  ul { list-style: none; padding: 0; margin: 8px 0 0; }
  li { border-top: 1px solid var(--border); padding: 10px 0; display: grid; gap: 4px; }
  blockquote { margin: 0; padding: 6px 10px; border-left: 3px solid var(--border); background: var(--surface-2); white-space: pre-wrap; overflow-wrap: anywhere; }
  .badge { background: var(--accent); color: var(--accent-ink); border-radius: 10px; padding: 0 8px; font-size: 0.8rem; vertical-align: middle; }
  .warn { color: var(--accent-text); }
  .row { display: flex; gap: 8px; flex-wrap: wrap; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
  .link { border: 0; background: none; padding: 0; color: var(--accent-text); cursor: pointer; }
  h3 { font-size: 0.85rem; margin: 14px 0 0; color: var(--text-secondary); }
  p { margin: 0; }
</style>
