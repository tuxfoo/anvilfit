<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Invite links: people sign up with them even when sign-ups are closed. Coaches invite members to
     themselves (optionally into a group); admins also pick the coach, or invite coaches. -->
<script lang="ts">
  import { keepDraft } from '../lib/recovery.svelte';
  import { latestOnly } from '../lib/latest';
  import { onDestroy } from 'svelte';
  import { onceWhileBusy } from '../lib/resilience';
  import { showDialog } from '../lib/dialog';
  import { intlLocale, t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { relativeTime } from '../lib/format';
  import { session, type PersonRef } from '../lib/session.svelte';
  import { branding } from '../lib/branding.svelte';
  import QrCode from './QrCode.svelte';

  interface Group { id: string; name: string; coachIds: string[] }
  interface Invite {
    id: string; token: string; role: 'MEMBER' | 'COACH'; coach: PersonRef | null; group: { id: string; name: string } | null;
    email: string | null; note: string | null; maxUses: number; uses: number; expiresAt: string; revoked: boolean;
    createdBy: PersonRef | null; createdAt: string; usable: boolean;
  }
  let { coaches = [], groups = [] }: {
    /** Admins: who new members can be given to. */
    coaches?: PersonRef[];
    groups?: Group[];
  } = $props();

  const isAdmin = $derived(!!session.me?.isAdmin);
  const blank = () => ({ role: 'MEMBER' as 'MEMBER' | 'COACH', coachId: isAdmin ? '' : session.me?.userId ?? '', groupId: '', email: '', note: '', maxUses: 1, days: 14 });
  let form = $state(blank());
  let list = $state<Invite[] | null>(null);
  let error = $state('');
  let busy = $state(false);
  let fresh = $state<Invite | null>(null);
  let copied = $state('');
  let showOld = $state(false);
  let qrFor = $state<Invite | null>(null);
  let qrDialog = $state<HTMLDialogElement>();
  function showQr(i: Invite) { qrFor = i; if (qrDialog) showDialog(qrDialog); }

  const linkOf = (i: Invite) => `${location.origin}/#/join?invite=${encodeURIComponent(i.token)}`;
  // Groups the chosen coach coaches; an admin inviting without a coach can use any group.
  const coachGroups = $derived(isAdmin && !form.coachId ? groups : groups.filter((g) => g.coachIds.includes(form.coachId || session.me?.userId || '')));
  const name = (p: PersonRef | null) => (p ? p.displayName || p.email : '');
  /** " · coach Sam · 12-week program · sam@example.com · note" */
  const details = (i: Invite) => (i.coach ? t('invites.coachPart', { name: name(i.coach) }) : '')
    + [i.group?.name, i.email, i.note].filter(Boolean).map((x) => t('invites.part', { text: x! })).join('');

  const gate = latestOnly();
  async function load() {
    const run = gate.start();
    try {
      const data = await api.get<Invite[]>('/invites');
      if (gate.stale(run)) return;
      list = data;
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : t('common.somethingWrong'); }
  }
  load();

  async function create(e: SubmitEvent) {
    e.preventDefault();
    if (busy) return;
    busy = true; error = ''; fresh = null;
    try {
      const body = { role: form.role, maxUses: form.maxUses, days: form.days, email: form.email.trim() || null, note: form.note.trim() || null,
        ...(form.role === 'MEMBER' ? { coachId: form.coachId || null, groupId: form.groupId || null } : {}) };
      fresh = await api.post<Invite>('/invites', body);
      form = { ...blank(), coachId: form.coachId, role: form.role };
      await load();
    } catch (err) { error = err instanceof Error ? err.message : t('invites.couldNotCreate'); }
    finally { busy = false; }
  }
  let copyTimer: ReturnType<typeof setTimeout> | undefined;
  onDestroy(() => clearTimeout(copyTimer));
  async function copy(i: Invite) {
    try { await navigator.clipboard.writeText(linkOf(i)); copied = i.id; clearTimeout(copyTimer); copyTimer = setTimeout(() => (copied = ''), 2000); }
    catch { prompt(t('invites.copyPrompt'), linkOf(i)); }
  }
  const revoke = onceWhileBusy(async (i: Invite) => {
    if (!confirm(t('invites.confirmRevoke'))) return;
    try { await api.del(`/invites/${i.id}`); if (fresh?.id === i.id) fresh = null; await load(); }
    catch (err) { error = err instanceof Error ? err.message : t('invites.couldNotRevoke'); }
  });
  const status = (i: Invite) => i.revoked ? t('invites.revoked') : i.uses >= i.maxUses ? t('invites.usedUp') : Date.parse(i.expiresAt) <= Date.now() ? t('invites.expired') : t('invites.expires', { date: new Date(i.expiresAt).toLocaleDateString(intlLocale()) });
  const live = $derived((list ?? []).filter((i) => i.usable));
  const old = $derived((list ?? []).filter((i) => !i.usable));

  keepDraft('InviteLinks', () => form.email || form.note || form.groupId || form.maxUses !== 1 || form.days !== 14 ? { form } : undefined, (draft) => {
    ({ form } = draft);
  });
</script>

<section class="card">
  <h2>{t('invites.inviteLinks')}</h2>
  <p class="small muted">{isAdmin ? t('invites.intro') : t('invites.introCoach')}</p>
  <form class="form" aria-describedby={error ? 'invites-error' : undefined} onsubmit={create}>
    <div class="form-grid">
      {#if isAdmin}
        <label>{t('invites.joinsAs')}
          <select bind:value={form.role}><option value="MEMBER">{t('invites.member')}</option><option value="COACH">{t('invites.coach')}</option></select>
        </label>
      {/if}
      {#if form.role === 'MEMBER'}
        {#if isAdmin}
          <label>{t('invites.coach')}
            <select bind:value={form.coachId} onchange={() => (form.groupId = '')}>
              <option value="">{t('invites.noCoachYet')}</option>
              {#each coaches as c (c.id)}<option value={c.id}>{name(c)}</option>{/each}
            </select>
          </label>
        {/if}
        {#if coachGroups.length}
          <label>{t('invites.groupOptional')}
            <select bind:value={form.groupId}><option value="">{t('invites.none')}</option>{#each coachGroups as g (g.id)}<option value={g.id}>{g.name}</option>{/each}</select>
          </label>
        {/if}
      {/if}
      <label>{t('invites.canUsed')}
        <select bind:value={form.maxUses}>
          <option value={1}>{t('invites.onceOnePerson')}</option><option value={10}>{t('invites.n10Times')}</option><option value={50}>{t('invites.n50Times')}</option><option value={200}>{t('invites.n200Times')}</option>
        </select>
      </label>
      <label>{t('invites.works')}
        <select bind:value={form.days}><option value={1}>{t('invites.n1Day')}</option><option value={7}>{t('invites.n7Days')}</option><option value={14}>{t('invites.n14Days')}</option><option value={30}>{t('invites.n30Days')}</option><option value={90}>{t('invites.n90Days')}</option></select>
      </label>
      {#if form.maxUses === 1}
        <label>{t('invites.onlyEmailOptional')} <input type="email" bind:value={form.email} placeholder={t('invites.nameExampleCom')} /></label>
      {/if}
      <label>{t('invites.noteYourselfOptional')} <input bind:value={form.note} maxlength="200" placeholder={t('invites.eGJanuaryIntake')} /></label>
    </div>
    {#if error}<p class="error small" id="invites-error" role="alert">{error} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.reload')}</button></p>{/if}
    <div><button class="primary" disabled={busy}>{t('invites.createInviteLink')}</button></div>
  </form>

  {#if fresh}
    <div class="fresh" role="status">
      <span class="small">{fresh.email ? t('invites.newLinkFor', { email: fresh.email }) : t('invites.newLink')}</span>
      <code>{linkOf(fresh)}</code>
      <button aria-live="polite" class="small-btn" onclick={() => copy(fresh!)}>{copied === fresh.id ? t('invites.copied') : t('invites.copy')}</button>
      <button class="small-btn" onclick={() => showQr(fresh!)}>{t('invites.qrCode')}</button>
    </div>
  {/if}

  {#if live.length}
    <h3>{t('invites.working')}</h3>
    <ul>
      {#each live as i (i.id)}
        <li class="spread">
          <span>
            <strong>{t(i.role === 'COACH' ? 'invites.role.COACH' : 'invites.role.MEMBER')}</strong>{details(i)}
            <span class="small muted">{t('invites.usedOf', { uses: i.uses, max: i.maxUses, status: status(i) })}{isAdmin && i.createdBy ? t('invites.byName', { name: name(i.createdBy) }) : ''}</span>
          </span>
          <span class="row">
            <button aria-live="polite" class="small-btn" onclick={() => copy(i)}>{copied === i.id ? t('invites.copied') : t('invites.copyLink')}</button>
            <button class="small-btn" onclick={() => showQr(i)}>{t('invites.qrCode')}</button>
            <button class="small-btn danger" onclick={() => revoke(i)}>{t('invites.revoke')}</button>
          </span>
        </li>
      {/each}
    </ul>
  {/if}
  {#if old.length}
    <button class="link small" onclick={() => (showOld = !showOld)} aria-expanded={showOld}>{t(showOld ? 'invites.hideOld' : 'invites.showOld', { count: old.length })}</button>
    {#if showOld}
      <ul>
        {#each old as i (i.id)}
          <li class="small muted">{t(i.role === 'COACH' ? 'invites.role.COACH' : 'invites.role.MEMBER')}{details(i)}{t('invites.oldTail', { uses: i.uses, max: i.maxUses, status: status(i), when: relativeTime(i.createdAt) })}</li>
        {/each}
      </ul>
    {/if}
  {/if}
</section>

<dialog bind:this={qrDialog} class="qr-dialog" aria-labelledby="invite-qr-title" onclose={() => (qrFor = null)}>
  {#if qrFor}
    <div class="qr-print">
      <h2 id="invite-qr-title" tabindex="-1"><span class="sr-only">{t('invites.inviteQrCode')} </span>{branding.name || 'AnvilFit'}</h2>
      <p>{qrFor.role === 'COACH' ? t('invites.scanCoach') : t('invites.scan')}{qrFor.coach ? t('invites.coachPart', { name: name(qrFor.coach) }) : ''}{qrFor.group ? t('invites.part', { text: qrFor.group.name }) : ''}</p>
      <QrCode text={linkOf(qrFor)} size={280} label={t('invites.qrLabel')} />
      <p class="small url">{linkOf(qrFor)}</p>
      <p class="small muted">{qrFor.maxUses > 1 ? t('invites.worksUntil', { date: new Date(qrFor.expiresAt).toLocaleDateString(intlLocale()), count: qrFor.maxUses }) : t('invites.worksUntilOne', { date: new Date(qrFor.expiresAt).toLocaleDateString(intlLocale()) })}</p>
    </div>
    <div class="row no-print">
      <button class="primary" onclick={() => window.print()}>{t('invites.print')}</button>
      <button onclick={() => qrDialog?.close()}>{t('common.close')}</button>
    </div>
  {/if}
</dialog>

<style>
  .qr-dialog { border: 1px solid var(--border); border-radius: var(--radius); padding: 20px; background: var(--surface-1); color: var(--text-primary); width: min(420px, calc(100vw - 24px)); }
  .qr-dialog::backdrop { background: rgba(0, 0, 0, 0.45); }
  .qr-print { display: grid; grid-template-columns: minmax(0, 1fr); justify-items: center; gap: 8px; text-align: center; }
  .qr-print h2, .qr-print p { margin: 0; }
  .url { word-break: break-all; }
  .no-print { justify-content: center; margin-top: 14px; }
  @media print {
    :global(body *) { visibility: hidden; }
    .qr-dialog, .qr-dialog :global(*) { visibility: visible; }
    .qr-dialog { position: fixed; inset: 0; width: 100%; border: 0; box-shadow: none; background: #fff; color: #000; }
    .no-print { display: none; }
  }
  .form { display: grid; gap: 10px; margin-top: 8px; }
  .fresh { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; margin-top: 12px; padding: 10px; border-radius: 8px; background: var(--surface-2); }
  .fresh code { word-break: break-all; font-size: 0.85rem; flex: 1; min-width: 200px; }
  h3 { font-size: 0.85rem; margin: 18px 0 6px; color: var(--text-secondary); font-weight: 600; text-transform: uppercase; letter-spacing: 0.04em; }
  ul { list-style: none; padding: 0; margin: 0; }
  li { border-top: 1px solid var(--border); padding: 8px 0; gap: 12px; }
  .row { display: flex; gap: 6px; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; white-space: nowrap; }
  .link { border: 0; background: none; padding: 0; color: var(--accent-text); cursor: pointer; margin-top: 10px; }
</style>
