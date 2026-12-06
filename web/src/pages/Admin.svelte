<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!--
  Running the portal. Admins and coaches: the portal's look (name, logo, colour, sign-in text).
  Admins only: sign-ups and account roles. The server enforces all of this too.
-->
<script lang="ts">
  import { api } from '../lib/api';
  import { applyBranding, branding, contrastOnWhite, setBranding, type Branding } from '../lib/branding.svelte';
  import { session, type Role } from '../lib/session.svelte';
  import BrandMark from '../components/BrandMark.svelte';
  import { resetMapSettings, type MapSettings } from '../lib/map';

  const OSM = { tileUrl: 'https://tile.openstreetmap.org/{z}/{x}/{y}.png', attribution: '© OpenStreetMap contributors', maxZoom: 19 };
  let mapForm = $state<MapSettings | null>(null);

  let mapMessage = $state('');

  interface InstanceSettings { registrationOpen: boolean; map: MapSettings; photoQuotaMb: number }
  interface UserSummary { id: string; email: string; displayName: string; role: Role; createdAt: string }

  const ROLES: { role: Role; label: string }[] = [
    { role: 'MEMBER', label: 'Member' }, { role: 'COACH', label: 'Coach' }, { role: 'ADMIN', label: 'Admin' },
  ];
  const DEFAULT_ACCENT = '#257de0';

  let settings = $state<InstanceSettings | null>(null);
  let users = $state<UserSummary[]>([]);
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

  interface Assignment { coach: { id: string; email: string }; member: { id: string; email: string }; createdAt: string }
  let assignments = $state<Assignment[]>([]);
  let aCoach = $state('');
  let aMember = $state('');
  const coaches = $derived(users.filter((u) => u.role !== 'MEMBER'));
  const byCoach = $derived(coaches.map((c) => ({ coach: c, members: assignments.filter((a) => a.coach.id === c.id) })));

  async function assign(e: SubmitEvent) {
    e.preventDefault();
    if (!aCoach || !aMember) return;
    busy = true; error = ''; message = '';
    try { assignments = await api.put<Assignment[]>('/admin/assignments', { coachId: aCoach, memberId: aMember }); aMember = ''; }
    catch (err) { error = err instanceof Error ? err.message : 'Could not assign'; }
    finally { busy = false; }
  }
  async function unassign(a: Assignment) {
    busy = true; error = ''; message = '';
    try { assignments = await api.del<Assignment[]>(`/admin/assignments?coachId=${a.coach.id}&memberId=${a.member.id}`); }
    catch (err) { error = err instanceof Error ? err.message : 'Could not remove'; }
    finally { busy = false; }
  }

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
      quotaMessage = quota ? `Saved: ${quota.toLocaleString()} MB per account.` : 'Saved: no limit.';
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

  async function setRole(u: UserSummary, role: Role) {
    busy = true; error = ''; message = '';
    try {
      users = await api.put<UserSummary[]>(`/admin/users/${u.id}/role`, { role });
      if (role === 'MEMBER') assignments = await api.get<Assignment[]>('/admin/assignments');
      message = `${u.email} is now ${ROLES.find((r) => r.role === role)!.label.toLowerCase()}.`;
    } catch (e) {
      error = e instanceof Error ? e.message : 'Could not change the role';
      users = [...users]; // put the select back
    } finally { busy = false; }
  }

  async function removeUser(u: UserSummary) {
    if (!confirm(`Delete ${u.email} and all of their data? This can't be undone.`)) return;
    busy = true; error = ''; message = '';
    try {
      users = await api.del<UserSummary[]>(`/admin/users/${u.id}`);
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

        <section class="card">
          <h2>Accounts <span class="muted small">({users.length})</span></h2>
          <div class="scroll">
            <table>
              <thead><tr><th>Email</th><th>Name</th><th>Role</th><th class="num">Photos</th><th>Created</th><th><span class="sr-only">Actions</span></th></tr></thead>
              <tbody>
                {#each users as u (u.id + u.role)}
                  <tr>
                    <td>{u.email}</td><td>{u.displayName}</td>
                    <td>
                      <select value={u.role} disabled={busy} aria-label={`Role of ${u.email}`}
                        onchange={(e) => setRole(u, e.currentTarget.value as Role)}>
                        {#each ROLES as r}<option value={r.role}>{r.label}</option>{/each}
                      </select>
                    </td>
                    <td class="small num">{mb(storage[u.id])}</td>
                    <td class="small">{new Date(u.createdAt).toLocaleDateString()}</td>
                    <td>{#if u.id !== session.me?.userId}<button class="small-btn danger" disabled={busy} onclick={() => removeUser(u)} aria-label={`Delete ${u.email}`}>Delete</button>{/if}</td>
                  </tr>
                {/each}
              </tbody>
            </table>
          </div>
          <p class="small muted">
            Admins run the server. Coaches change the portal's look and work with the members assigned to them (below).
            There is always at least one admin.
          </p>
        </section>
        <section class="card">
          <h2>Coach assignments</h2>
          <p class="small muted">A coach works only with the members assigned here: they see their data, comment, set tasks, and add check-ins and progress photos for them. Admins need an assignment too. Members see their coaches on their Account page.</p>
          {#if coaches.length}
            <form class="assign" onsubmit={assign}>
              <label>Coach <select bind:value={aCoach} required>
                <option value="" disabled>Choose…</option>
                {#each coaches as c (c.id)}<option value={c.id}>{c.email}</option>{/each}
              </select></label>
              <label>Member <select bind:value={aMember} required>
                <option value="" disabled>Choose…</option>
                {#each users.filter((u) => u.id !== aCoach && !assignments.some((a) => a.coach.id === aCoach && a.member.id === u.id)) as u (u.id)}<option value={u.id}>{u.email}</option>{/each}
              </select></label>
              <button class="primary" disabled={busy || !aCoach || !aMember}>Assign</button>
            </form>
            {#each byCoach as g (g.coach.id)}
              <div class="group">
                <strong>{g.coach.email}</strong> <span class="small muted">{g.coach.role === 'ADMIN' ? 'admin' : 'coach'} · {g.members.length} member{g.members.length === 1 ? '' : 's'}</span>
                {#if g.members.length}
                  <ul>{#each g.members as a (a.member.id)}<li class="spread"><span>{a.member.email}</span>
                    <button class="small-btn" disabled={busy} onclick={() => unassign(a)} aria-label={`Remove ${a.member.email} from ${g.coach.email}`}>Remove</button></li>{/each}</ul>
                {/if}
              </div>
            {/each}
          {:else}
            <p class="small">No coaches yet: set an account's role to Coach in the table above.</p>
          {/if}
        </section>
        {#if message}<p class="small" role="status">{message}</p>{/if}
      </div>
    {/if}
  </div>
{/if}

<style>
  .quota { align-items: flex-end; gap: 8px; flex-wrap: wrap; }
  form fieldset { border: 0; padding: 0; margin: 0; display: grid; gap: 12px; min-width: 0; }
  .mapform { display: grid; gap: 10px; }
  .assign { display: flex; gap: 10px; align-items: end; flex-wrap: wrap; margin-bottom: 12px; }
  .assign label { flex: 1; min-width: 160px; }
  .group { border-top: 1px solid var(--border); padding: 8px 0; }
  .group ul { list-style: none; padding: 0; margin: 6px 0 0; display: grid; gap: 4px; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
  .mapform p { margin: 0; }
  .stack { display: grid; gap: 16px; align-content: start; }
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
