<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!--
  Running the portal. Admins and coaches: the portal's look (name, logo, colour, sign-in text).
  Admins only: sign-ups and account roles. The server enforces all of this too.
-->
<script lang="ts">
  import { intlLocale } from '../lib/i18n.svelte';
  import CoachAssignments from '../components/CoachAssignments.svelte';
  import AdminReports from '../components/AdminReports.svelte';
  import AdminRules from '../components/AdminRules.svelte';
  import InviteLinks from '../components/InviteLinks.svelte';
  import { api } from '../lib/api';
  import { applyBranding, branding, contrastOnWhite, setBranding, type Branding } from '../lib/branding.svelte';
  import { session, type Role } from '../lib/session.svelte';
  import BrandMark from '../components/BrandMark.svelte';
  import { resetMapSettings, type MapSettings } from '../lib/map';

  const OSM = { tileUrl: 'https://tile.openstreetmap.org/{z}/{x}/{y}.png', attribution: '© OpenStreetMap contributors', maxZoom: 19 };
  let mapForm = $state<MapSettings | null>(null);

  let mapMessage = $state('');

  interface InstanceSettings { registrationOpen: boolean; map: MapSettings; photoQuotaMb: number; foodLookup: boolean }
  interface UserSummary { id: string; email: string; displayName: string; role: Role; createdAt: string; disabled: boolean; twoFactor?: boolean }

  const ROLES: { role: Role; label: string }[] = [
    { role: 'MEMBER', label: 'Member' }, { role: 'COACH', label: 'Coach' }, { role: 'ADMIN', label: 'Admin' },
  ];
  const DEFAULT_ACCENT = '#257de0';

  let settings = $state<InstanceSettings | null>(null);
  let users = $state<UserSummary[]>([]);

  // The accounts table: searched, filtered and paged on the server (a gym can have thousands).
  const PAGE_SIZE = 25;
  let tq = $state('');
  let trole = $state('');
  let tstatus = $state('all');
  let toffset = $state(0);
  let tpage = $state<{ total: number; users: UserSummary[] } | null>(null);
  let tseq = 0;
  async function refreshTable() {
    const seq = ++tseq;
    const p = new URLSearchParams({ q: tq.trim(), role: trole, status: tstatus, limit: String(PAGE_SIZE), offset: String(toffset) });
    try {
      const r = await api.get<{ total: number; users: UserSummary[] }>(`/admin/users/search?${p}`);
      if (seq === tseq) tpage = r;
    } catch (e) { error = e instanceof Error ? e.message : 'Could not load accounts'; }
  }
  let tTimer: ReturnType<typeof setTimeout> | undefined;
  $effect(() => {
    void [tq, trole, tstatus, toffset];
    if (!session.me?.isAdmin) return;
    clearTimeout(tTimer);
    tTimer = setTimeout(refreshTable, 250);
  });
  let storage = $state<Record<string, number>>({});
  let quota = $state<number | null>(null);
  let quotaMessage = $state('');
  const mb = (b: number | undefined) => (b ? `${(b / 1_048_576).toFixed(b < 10_485_760 ? 1 : 0)} MB` : '—');
  let error = $state('');
  let message = $state('');
  let busy = $state(false);

  // Branding form.
  let bName = $state(branding.name ?? '');
  let bWelcome = $state(branding.welcome ?? '');
  let bAccent = $state(branding.accentColor ?? DEFAULT_ACCENT);
  let useAccent = $state(branding.accentColor != null);
  let bMessage = $state('');
  let bError = $state('');
  let bBusy = $state(false);
  let fileInput = $state<HTMLInputElement>();

  interface Assignment { coach: { id: string; email: string; displayName: string }; member: { id: string; email: string; displayName: string }; createdAt: string }
  let assignments = $state<Assignment[]>([]);
  const coaches = $derived(users.filter((u) => u.role !== 'MEMBER'));
  // Groups for invite links (a member invited into a group gets that group's coach).
  let adminGroups = $state<{ id: string; name: string; coachId: string }[]>([]);
  if (session.me?.isAdmin) api.get<{ id: string; name: string; createdBy: { id: string } | null }[]>('/admin/groups')
    .then((gs) => (adminGroups = gs.filter((g) => g.createdBy).map((g) => ({ id: g.id, name: g.name, coachId: g.createdBy!.id })))).catch(() => {});

  async function load() {
    try {
      [settings, users, assignments] = await Promise.all([
        api.get<InstanceSettings>('/admin/settings'),
        api.get<UserSummary[]>('/admin/users'),
        api.get<Assignment[]>('/admin/assignments'),
      ]);
      mapForm = { ...settings!.map };
      quota = settings!.photoQuotaMb;
      storage = await api.get<Record<string, number>>('/admin/storage').catch(() => ({}));
    } catch (e) { error = e instanceof Error ? e.message : 'Could not load'; }
  }
  if (session.me?.isAdmin) load();

  async function saveMap(e: SubmitEvent) {
    e.preventDefault();
    if (!settings || !mapForm) return;
    busy = true; error = ''; mapMessage = '';
    try {
      settings = await api.put<InstanceSettings>('/admin/settings', { ...settings, map: mapForm });
      mapForm = { ...settings.map };
      resetMapSettings();
      mapMessage = 'Saved. Maps opened from now on use it.';
    } catch (err) { error = err instanceof Error ? err.message : 'Could not save'; }
    finally { busy = false; }
  }

  async function saveQuota(e: SubmitEvent) {
    e.preventDefault();
    if (!settings || quota == null) return;
    busy = true; error = ''; quotaMessage = '';
    try {
      settings = await api.put<InstanceSettings>('/admin/settings', { ...settings, photoQuotaMb: quota });
      quotaMessage = quota ? `Saved: ${quota.toLocaleString(intlLocale())} MB per account.` : 'Saved: no limit.';
    } catch (err) { error = err instanceof Error ? err.message : 'Could not save'; }
    finally { busy = false; }
  }

  async function setRegistration(open: boolean) {
    if (!settings) return;
    busy = true; error = ''; message = '';
    try {
      settings = await api.put<InstanceSettings>('/admin/settings', { ...settings, registrationOpen: open });
      message = open ? 'Sign-ups are open.' : 'Sign-ups are closed.';
    } catch (e) { error = e instanceof Error ? e.message : 'Could not save'; }
    finally { busy = false; }
  }

  async function setFoodLookup(on: boolean) {
    if (!settings) return;
    busy = true; error = ''; message = '';
    try {
      settings = await api.put<InstanceSettings>('/admin/settings', { ...settings, foodLookup: on });
      message = on ? 'Barcode lookups are on.' : 'Barcode lookups are off.';
    } catch (e) { error = e instanceof Error ? e.message : 'Could not save'; }
    finally { busy = false; }
  }

  async function setRole(u: UserSummary, role: Role) {
    busy = true; error = ''; message = '';
    try {
      users = await api.put<UserSummary[]>(`/admin/users/${u.id}/role`, { role });
      refreshTable();
      if (role === 'MEMBER') assignments = await api.get<Assignment[]>('/admin/assignments');
      message = `${u.email} is now ${ROLES.find((r) => r.role === role)!.label.toLowerCase()}.`;
    } catch (e) {
      error = e instanceof Error ? e.message : 'Could not change the role';
      users = [...users]; // put the select back
      refreshTable();
    } finally { busy = false; }
  }

  async function setDisabled(u: UserSummary, disabled: boolean) {
    busy = true; error = ''; message = ''; resetFor = null;
    try {
      users = await api.put<UserSummary[]>(`/admin/users/${u.id}/disabled`, { disabled });
      refreshTable();
      message = disabled ? `${u.email} is disabled and signed out everywhere. Their data is kept.` : `${u.email} can sign in again.`;
    } catch (e) { error = e instanceof Error ? e.message : 'Could not change it'; }
    finally { busy = false; }
  }
  async function turnOffTwoFactor(u: UserSummary) {
    if (!confirm(`Turn off two-step sign-in for ${u.email}? Only do this once you're sure it's really them (they lost their phone and recovery codes). They can sign in with just their password until they turn it on again.`)) return;
    busy = true; error = ''; message = '';
    try {
      await api.del(`/admin/users/${u.id}/two-factor`);
      refreshTable();
      message = `Two-step sign-in is off for ${u.email}.`;
    } catch (e) { error = e instanceof Error ? e.message : 'Could not turn it off'; }
    finally { busy = false; }
  }
  // The latest reset link, shown once to pass on (by chat, in person…). Only its hash is stored.
  let resetFor = $state<{ email: string; url: string; expiresAt: string } | null>(null);
  let copied = $state(false);
  async function resetLink(u: UserSummary) {
    busy = true; error = ''; message = ''; copied = false;
    try {
      const r = await api.post<{ token: string; expiresAt: string }>(`/admin/users/${u.id}/reset`);
      resetFor = { email: u.email, url: `${location.origin}${location.pathname}#/reset?token=${r.token}`, expiresAt: r.expiresAt };
    } catch (e) { error = e instanceof Error ? e.message : 'Could not make a link'; }
    finally { busy = false; }
  }
  async function copyLink() {
    if (!resetFor) return;
    try { await navigator.clipboard.writeText(resetFor.url); copied = true; } catch { copied = false; }
  }

  async function removeUser(u: UserSummary) {
    if (!confirm(`Delete ${u.email} and all of their data? This can't be undone.`)) return;
    busy = true; error = ''; message = '';
    try {
      users = await api.del<UserSummary[]>(`/admin/users/${u.id}`);
      refreshTable();
      assignments = await api.get<Assignment[]>('/admin/assignments');
      message = `${u.email} was deleted.`;
    } catch (e) { error = e instanceof Error ? e.message : 'Could not delete'; }
    finally { busy = false; }
  }

  // Live preview of the colour while choosing; Save keeps it, leaving the page without saving restores it.
  $effect(() => {
    applyBranding({ ...branding, accentColor: useAccent ? bAccent : null });
    return () => applyBranding(branding);
  });
  const lowContrast = $derived(useAccent && contrastOnWhite(bAccent) < 3);

  async function brandingCall(fn: () => Promise<Branding>, done: string) {
    bBusy = true; bError = ''; bMessage = '';
    try { setBranding(await fn()); bMessage = done; }
    catch (e) { bError = e instanceof Error ? e.message : 'Could not save'; }
    finally { bBusy = false; }
  }

  const saveBranding = (e: SubmitEvent) => {
    e.preventDefault();
    return brandingCall(() => api.put<Branding>('/branding', {
      name: bName, welcome: bWelcome, accentColor: useAccent ? bAccent : null,
    }), 'Saved. The sign-in page and menu show it now.');
  };

  function uploadLogo(e: Event) {
    const file = (e.currentTarget as HTMLInputElement).files?.[0];
    if (!file) return;
    if (file.size > 15 * 1024 * 1024) { bError = 'That image is over 15 MB.'; return; }
    brandingCall(() => api.putFile<Branding>('/branding/logo', file), 'Logo uploaded.').finally(() => { if (fileInput) fileInput.value = ''; });
  }
  const removeLogo = () => brandingCall(() => api.del<Branding>('/branding/logo'), 'Logo removed.');
</script>

<h1>{session.me?.isAdmin ? 'Server admin' : 'Portal'}</h1>
{#if !session.me?.isStaff}
  <p class="muted">Only this server's admins and coaches can see this page.</p>
{:else}
  {#if error}<p class="error" role="alert">{error}</p>{/if}
  {#if session.me.isAdmin}<AdminReports />{/if}
  <div class="two-col">
    <section class="card">
      <h2>Look of the portal</h2>
      <p class="small muted">Your gym's name, logo and colour on the sign-in page and in the menu. "Powered by AnvilFit" is shown under it.</p>
      <form onsubmit={saveBranding}>
        <fieldset disabled={bBusy}>
          <div class="logo-row">
            <div class="preview" aria-label="Preview">
              <BrandMark size="login" preview={{ name: bName.trim() || null, logoUrl: branding.logoUrl }} />
            </div>
            <div class="logo-actions">
              <label class="filebtn">
                {branding.logoUrl ? 'Replace logo' : 'Upload logo'}
                <input bind:this={fileInput} type="file" accept="image/png,image/jpeg,image/gif" onchange={uploadLogo} />
              </label>
              {#if branding.logoUrl}<button type="button" onclick={removeLogo}>Remove logo</button>{/if}
              <p class="small muted">PNG, JPEG or GIF. A transparent PNG looks best. Scaled to at most 512 px.</p>
            </div>
          </div>
          <label>Name <input bind:value={bName} maxlength="60" placeholder="AnvilFit" /></label>
          <label>Sign-in page text
            <textarea bind:value={bWelcome} maxlength="500" rows="3" placeholder="e.g. Members: sign in with the email you gave at the front desk."></textarea>
          </label>
          <div class="accent">
            <label class="check"><input type="checkbox" bind:checked={useAccent} /> Own colour</label>
            <input type="color" bind:value={bAccent} disabled={!useAccent} aria-label="Colour" />
            <code class="small">{useAccent ? bAccent : 'AnvilFit blue'}</code>
            <button type="button" class="primary sample" tabindex="-1">Sample button</button>
          </div>
          {#if lowContrast}<p class="small warn">This colour is light: links in it may be hard to read on a white background.</p>{/if}
          <div class="row"><button class="primary">Save</button></div>
        </fieldset>
      </form>
      {#if bError}<p class="error small" role="alert">{bError}</p>{/if}
      {#if bMessage}<p class="small" role="status">{bMessage}</p>{/if}
    </section>

    {#if session.me.isAdmin}
      <div class="stack">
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
          {:else}<p class="muted small">Loading…</p>{/if}
        </section>

        <section class="card">
          <h2>Barcode lookups</h2>
          {#if settings}
            <label class="check">
              <input type="checkbox" checked={settings.foodLookup} disabled={busy}
                onchange={(e) => setFoodLookup(e.currentTarget.checked)} />
              Look up scanned barcodes in Open Food Facts
            </label>
            <p class="small muted">
              This server asks Open Food Facts for the product's name and nutrition (only the barcode is sent;
              members' devices never contact it) and keeps the answers for everyone here. When this is off,
              scanning still fills in a member's own earlier entries for the same barcode.
            </p>
          {:else}<p class="muted small">Loading…</p>{/if}
        </section>

        <section class="card">
          <h2>Photo storage</h2>
          {#if settings}
            <form class="row quota" onsubmit={saveQuota}>
              <label>Per account (MB, 0 = no limit) <input type="number" min="0" max="10000000" bind:value={quota} required /></label>
              <button class="primary" disabled={busy}>Save</button>
            </form>
            <p class="small muted">Food, comment and progress photos count. When an account is full, new photos are refused until some are deleted. Total stored: {mb(Object.values(storage).reduce((a, b) => a + b, 0)) }.</p>
            {#if quotaMessage}<p class="small" role="status">{quotaMessage}</p>{/if}
          {/if}
        </section>

        <section class="card">
          <h2>Maps</h2>
          {#if mapForm}
            <form class="mapform" onsubmit={saveMap}>
              <label class="check"><input type="checkbox" bind:checked={mapForm.enabled} /> Show map tiles under routes</label>
              <label>Tile URL <input bind:value={mapForm.tileUrl} required disabled={!mapForm.enabled} /></label>
              <label>Attribution <input bind:value={mapForm.attribution} required maxlength="200" disabled={!mapForm.enabled} /></label>
              <label>Max zoom <input type="number" min="1" max="22" bind:value={mapForm.maxZoom} disabled={!mapForm.enabled} /></label>
              <p class="small muted">
                Members' browsers load tiles from this address, so its operator sees which areas they look at.
                OpenStreetMap's own server is fine for light use under its tile usage policy; for a busy or private server,
                use your own tile server or a provider's URL with <code>{'{z}'}</code>, <code>{'{x}'}</code> and <code>{'{y}'}</code>.
                With tiles off, routes are drawn without a map.
              </p>
              <div class="row">
                <button class="primary" disabled={busy}>Save</button>
                <button type="button" disabled={busy} onclick={() => (mapForm = { ...mapForm!, ...OSM })}>Use OpenStreetMap</button>
              </div>
              {#if mapMessage}<p class="small" role="status">{mapMessage}</p>{/if}
            </form>
          {/if}
        </section>

      </div>
    {/if}
  </div>
  {#if session.me.isAdmin}
    <div class="full">
    <AdminRules />
    <section class="card">
      <h2>Accounts <span class="muted small">({tpage?.total ?? users.length})</span></h2>
      <div class="filters">
        <label class="grow">Search <input type="search" placeholder="Name or email" bind:value={tq} oninput={() => (toffset = 0)} /></label>
        <label>Role
          <select bind:value={trole} onchange={() => (toffset = 0)}>
            <option value="">All</option><option value="member">Members</option><option value="coach">Coaches</option><option value="admin">Admins</option>
          </select>
        </label>
        <label>Status
          <select bind:value={tstatus} onchange={() => (toffset = 0)}>
            <option value="all">All</option><option value="active">Active</option><option value="disabled">Disabled</option>
          </select>
        </label>
      </div>
      <div class="scroll">
        <table>
          <thead><tr><th>Email</th><th>Name</th><th>Role</th><th class="num">Photos</th><th>Created</th><th><span class="sr-only">Actions</span></th></tr></thead>
          <tbody>
            {#each tpage?.users ?? [] as u (u.id + u.role + u.disabled)}
              <tr>
                <td>{u.email}{#if u.disabled} <span class="badge">Disabled</span>{/if}</td><td>{u.displayName}</td>
                <td>
                  <select value={u.role} disabled={busy} aria-label={`Role of ${u.email}`}
                    onchange={(e) => setRole(u, e.currentTarget.value as Role)}>
                    {#each ROLES as r}<option value={r.role}>{r.label}</option>{/each}
                  </select>
                </td>
                <td class="small num">{mb(storage[u.id])}</td>
                <td class="small">{new Date(u.createdAt).toLocaleDateString(intlLocale())}</td>
                <td>{#if u.id !== session.me?.userId}<div class="actions">
                  {#if u.twoFactor}<button class="small-btn" disabled={busy} onclick={() => turnOffTwoFactor(u)} aria-label={`Turn off two-step sign-in for ${u.email}`}>Turn off 2-step</button>{/if}
                  {#if !u.disabled}<button class="small-btn" disabled={busy} onclick={() => resetLink(u)} aria-label={`Password reset link for ${u.email}`}>Reset password</button>{/if}
                  <button class="small-btn" disabled={busy} onclick={() => setDisabled(u, !u.disabled)} aria-label={`${u.disabled ? 'Enable' : 'Disable'} ${u.email}`}>{u.disabled ? 'Enable' : 'Disable'}</button>
                  <button class="small-btn danger" disabled={busy} onclick={() => removeUser(u)} aria-label={`Delete ${u.email}`}>Delete</button>
                </div>{/if}</td>
              </tr>
            {/each}
          </tbody>
        </table>
      </div>
      {#if tpage}
        {#if !tpage.users.length}<p class="small muted">No accounts match.</p>
        {:else}
          <div class="pager small">
            <span>{toffset + 1}–{toffset + tpage.users.length} of {tpage.total.toLocaleString(intlLocale())}</span>
            <button class="small-btn" disabled={toffset === 0} onclick={() => (toffset = Math.max(0, toffset - PAGE_SIZE))}>Previous</button>
            <button class="small-btn" disabled={toffset + PAGE_SIZE >= tpage.total} onclick={() => (toffset += PAGE_SIZE)}>Next</button>
          </div>
        {/if}
      {/if}
      <p class="small muted">
        Admins run the server. Coaches change the portal's look and work with the members assigned to them (below).
        There is always at least one admin. Disabling an account signs it out and stops sign-ins, but keeps its data.
      </p>
      {#if resetFor}
        <div class="reset" role="status">
          <p class="small"><strong>Password reset link for {resetFor.email}</strong>. Pass it on privately; it works once, until {new Date(resetFor.expiresAt).toLocaleString(intlLocale())}. Making a new link cancels this one.</p>
          <div class="row"><input readonly value={resetFor.url} aria-label="Reset link" onfocus={(e) => e.currentTarget.select()} /><button class="small-btn" onclick={copyLink}>{copied ? 'Copied' : 'Copy'}</button><button class="small-btn" onclick={() => (resetFor = null)}>Done</button></div>
        </div>
      {/if}
    </section>
      {#if message}<p class="small" role="status">{message}</p>{/if}
      <CoachAssignments {coaches} bind:assignments />
      <InviteLinks {coaches} groups={adminGroups} />
    </div>
  {/if}
{/if}

<style>
  .quota { align-items: flex-end; gap: 8px; flex-wrap: wrap; }
  form fieldset { border: 0; padding: 0; margin: 0; display: grid; gap: 12px; min-width: 0; }
  .mapform { display: grid; gap: 10px; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
  .actions { display: flex; flex-wrap: wrap; gap: 4px; }
  .filters { display: flex; flex-wrap: wrap; gap: 8px; align-items: end; margin-bottom: 8px; }
  .filters .grow { flex: 1; min-width: 160px; }
  .pager { display: flex; gap: 6px; align-items: center; justify-content: flex-end; margin-top: 6px; }
  .badge { font-size: 0.7rem; padding: 1px 6px; border-radius: 8px; background: var(--surface-2); color: var(--text-secondary); margin-left: 4px; }
  .reset { border: 1px solid var(--border); border-radius: 8px; padding: 10px; margin-top: 10px; }
  .reset input { flex: 1; min-width: 0; font-family: monospace; font-size: 0.8rem; }
  .mapform p { margin: 0; }
  .full { display: grid; gap: 16px; margin-top: 16px; }
  .stack { display: grid; gap: 16px; align-content: start; min-width: 0; }
  .check { display: flex; gap: 8px; align-items: center; color: var(--text-primary); }
  .logo-row { display: flex; gap: 16px; align-items: center; flex-wrap: wrap; }
  .preview { border: 1px dashed var(--border); border-radius: var(--radius); padding: 16px; min-width: 180px; display: grid; place-items: center; }
  .logo-actions { display: grid; gap: 8px; flex: 1; min-width: 180px; }
  .logo-actions p { margin: 0; }
  .logo-actions button { justify-self: start; }
  .filebtn { display: inline-block; justify-self: start; padding: 8px 14px; border: 1px solid var(--border); border-radius: 8px; cursor: pointer; color: var(--text-primary); background: var(--surface-1); }
  .filebtn:focus-within { outline: 2px solid var(--accent); outline-offset: 2px; }
  .filebtn input { position: absolute; width: 1px; height: 1px; opacity: 0; }
  .accent { display: flex; gap: 12px; align-items: center; flex-wrap: wrap; }
  .accent input[type='color'] { width: 48px; height: 32px; padding: 0; border: 1px solid var(--border); border-radius: 6px; }
  .sample { pointer-events: none; }
  .warn { color: var(--text-primary); margin: 0; }
  textarea { font: inherit; resize: vertical; }
  .scroll { overflow-x: auto; }
  table { width: 100%; border-collapse: collapse; font-size: 0.9rem; }
  th, td { text-align: left; padding: 6px 4px; border-top: 1px solid var(--border); }
  thead th { border-top: 0; font-size: 0.8rem; font-weight: 500; color: var(--text-secondary); }
  td select { width: auto; }
</style>
