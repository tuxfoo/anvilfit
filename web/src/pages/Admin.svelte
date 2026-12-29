<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!--
  Running the portal. Admins and coaches: the portal's look (name, logo, colour, sign-in text).
  Admins only: sign-ups and account roles. The server enforces all of this too.
-->
<script lang="ts">
  import { keepDraft } from '../lib/recovery.svelte';
  import ProfilePicture from '../components/ProfilePicture.svelte';
  import { num } from '../lib/format';
  import Trans from '../components/Trans.svelte';
  import { intlLocale, t } from '../lib/i18n.svelte';
  import CoachAssignments from '../components/CoachAssignments.svelte';
  import AdminReports from '../components/AdminReports.svelte';
  import AdminRules from '../components/AdminRules.svelte';
  import AdminEmail from '../components/AdminEmail.svelte';
  import InviteLinks from '../components/InviteLinks.svelte';
  import { api } from '../lib/api';
  import { applyBranding, branding, contrastOnWhite, setBranding, type Branding } from '../lib/branding.svelte';
  import { session, type Role } from '../lib/session.svelte';
  import BrandMark from '../components/BrandMark.svelte';
  import { resetMapSettings, type MapSettings } from '../lib/map';

  const OSM = { tileUrl: 'https://tile.openstreetmap.org/{z}/{x}/{y}.png', attribution: '© OpenStreetMap contributors', maxZoom: 19 };
  let mapForm = $state<MapSettings | null>(null);

  let mapError = $state('');
  let mapMessage = $state('');

  interface InstanceSettings { registrationOpen: boolean; map: MapSettings; photoQuotaMb: number; coachQuotaMb?: number | null; adminQuotaMb?: number | null; fileLimitMb: number; foodLookup: boolean; bookings: boolean }
  interface UserSummary { picture?: string | null; id: string; email: string; displayName: string; role: Role; createdAt: string; disabled: boolean; twoFactor?: boolean }

  const ROLES: Role[] = ['MEMBER', 'COACH', 'ADMIN'];
  const DEFAULT_ACCENT = '#1f6fc9';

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
    } catch (e) { if (seq === tseq) error = e instanceof Error ? e.message : t('admin.couldNotLoadAccounts'); }
  }
  let tTimer: ReturnType<typeof setTimeout> | undefined;
  $effect(() => {
    void [tq, trole, tstatus, toffset];
    if (!session.me?.isAdmin) return;
    clearTimeout(tTimer);
    tTimer = setTimeout(refreshTable, 250);
    return () => { ++tseq; clearTimeout(tTimer); };
  });
  let storage = $state<Record<string, number>>({});
  let quotaChanged = false;
  let fileLimit = $state(25);
  let quota = $state<number | null>(null);
  let coachQuota = $state<number | null>(null);
  let adminQuota = $state<number | null>(null);
  let quotaError = $state('');
  let quotaMessage = $state('');
  const mb = (b: number | undefined) => (b ? t('admin.megabytes', { value: num(b / 1_048_576, b < 10_485_760 ? 1 : 0) }) : '—');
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
  let adminGroups = $state<{ id: string; name: string; coachIds: string[] }[]>([]);
  if (session.me?.isAdmin) api.get<{ id: string; name: string; coaches: { id: string }[] }[]>('/admin/groups')
    .then((gs) => (adminGroups = gs.map((g) => ({ id: g.id, name: g.name, coachIds: g.coaches.map((c) => c.id) })))).catch((e) => (error = e.message));

  async function load() {
    try {
      [settings, users, assignments] = await Promise.all([
        api.get<InstanceSettings>('/admin/settings'),
        api.get<UserSummary[]>('/admin/users'),
        api.get<Assignment[]>('/admin/assignments'),
      ]);
      mapForm = { ...settings!.map };
      if (!quotaChanged) {
        quota = settings!.photoQuotaMb;
        coachQuota = settings!.coachQuotaMb ?? null;
        adminQuota = settings!.adminQuotaMb ?? null;
        fileLimit = settings!.fileLimitMb ?? 25;
      }
      storage = await api.get<Record<string, number>>('/admin/storage');
    } catch (e) { error = e instanceof Error ? e.message : t('admin.couldNotLoad'); }
  }
  if (session.me?.isAdmin) load();

  async function saveMap(e: SubmitEvent) {
    e.preventDefault();
    if (!settings || !mapForm) return;
    if (busy) return;
    busy = true; mapError = ''; mapMessage = '';
    try {
      settings = await api.put<InstanceSettings>('/admin/settings', { ...settings, map: mapForm });
      mapForm = { ...settings.map };
      resetMapSettings();
      mapMessage = t('admin.mapSaved');
    } catch (err) { mapError = err instanceof Error ? err.message : t('common.couldNotSave'); }
    finally { busy = false; }
  }

  async function saveQuota(e: SubmitEvent) {
    e.preventDefault();
    if (!settings || quota == null) return;
    if (busy) return;
    busy = true; quotaError = ''; quotaMessage = '';
    try {
      // An empty field (null, or undefined from the number input) means "the same as the role below".
      const orNull = (v: number | null | undefined) => (v == null || Number.isNaN(v) ? null : v);
      settings = await api.put<InstanceSettings>('/admin/settings', { ...settings, photoQuotaMb: quota, coachQuotaMb: orNull(coachQuota), adminQuotaMb: orNull(adminQuota), fileLimitMb: fileLimit });
      quotaChanged = false;
      quotaMessage = quota ? t('admin.quotaSaved', { count: quota }) : t('admin.quotaNone');
    } catch (err) { quotaError = err instanceof Error ? err.message : t('common.couldNotSave'); }
    finally { busy = false; }
  }

  async function setRegistration(open: boolean) {
    if (!settings) return;
    if (busy) return;
    busy = true; error = ''; message = '';
    try {
      settings = await api.put<InstanceSettings>('/admin/settings', { ...settings, registrationOpen: open });
      message = open ? t('admin.signupsOpen') : t('admin.signupsClosed');
    } catch (e) { error = e instanceof Error ? e.message : t('common.couldNotSave'); }
    finally { busy = false; }
  }

  async function setBookings(on: boolean) {
    if (!settings) return;
    if (busy) return;
    busy = true; error = ''; message = '';
    try {
      settings = await api.put<InstanceSettings>('/admin/settings', { ...settings, bookings: on });
      if (session.me) session.me.bookings = on;
      message = on ? t('admin.bookingsOn') : t('admin.bookingsOff');
    } catch (e) { error = e instanceof Error ? e.message : t('common.couldNotSave'); }
    finally { busy = false; }
  }

  async function setFoodLookup(on: boolean) {
    if (!settings) return;
    if (busy) return;
    busy = true; error = ''; message = '';
    try {
      settings = await api.put<InstanceSettings>('/admin/settings', { ...settings, foodLookup: on });
      message = on ? t('admin.barcodeOn') : t('admin.barcodeOff');
    } catch (e) { error = e instanceof Error ? e.message : t('common.couldNotSave'); }
    finally { busy = false; }
  }

  async function setRole(u: UserSummary, role: Role) {
    if (busy) return;
    busy = true; error = ''; message = '';
    try {
      users = await api.put<UserSummary[]>(`/admin/users/${u.id}/role`, { role });
      refreshTable();
      if (role === 'MEMBER') assignments = await api.get<Assignment[]>('/admin/assignments');
      message = t(`admin.roleNow.${role}`, { email: u.email });
    } catch (e) {
      error = e instanceof Error ? e.message : t('admin.couldNotChangeRole');
      users = [...users]; // put the select back
      refreshTable();
    } finally { busy = false; }
  }

  async function setDisabled(u: UserSummary, disabled: boolean) {
    if (busy || (disabled && !confirm(t('admin.disableQuestion', { email: u.email })))) return;
    busy = true; error = ''; message = ''; resetFor = null;
    try {
      users = await api.put<UserSummary[]>(`/admin/users/${u.id}/disabled`, { disabled });
      refreshTable();
      message = t(disabled ? 'admin.disabledMsg' : 'admin.enabledMsg', { email: u.email });
    } catch (e) { error = e instanceof Error ? e.message : t('admin.couldNotChange'); }
    finally { busy = false; }
  }
  async function turnOffTwoFactor(u: UserSummary) {
    if (!confirm(t('admin.confirm2StepOff', { email: u.email }))) return;
    if (busy) return;
    busy = true; error = ''; message = '';
    try {
      await api.del(`/admin/users/${u.id}/two-factor`);
      refreshTable();
      message = t('admin.twoStepOff', { email: u.email });
    } catch (e) { error = e instanceof Error ? e.message : t('admin.couldNotTurnOff'); }
    finally { busy = false; }
  }
  // The latest reset link, shown once to pass on (by chat, in person…). Only its hash is stored.
  let resetFor = $state<{ email: string; url: string; expiresAt: string } | null>(null);
  let copied = $state(false);
  async function resetLink(u: UserSummary) {
    if (busy) return;
    busy = true; error = ''; message = ''; copied = false;
    try {
      const r = await api.post<{ token: string; expiresAt: string }>(`/admin/users/${u.id}/reset`);
      resetFor = { email: u.email, url: `${location.origin}${location.pathname}#/reset?token=${r.token}`, expiresAt: r.expiresAt };
    } catch (e) { error = e instanceof Error ? e.message : t('admin.couldNotLink'); }
    finally { busy = false; }
  }
  async function copyLink() {
    if (!resetFor) return;
    try { await navigator.clipboard.writeText(resetFor.url); copied = true; } catch { copied = false; }
  }

  async function removeUser(u: UserSummary) {
    if (!confirm(t('admin.confirmDelete', { email: u.email }))) return;
    if (busy) return;
    busy = true; error = ''; message = '';
    try {
      users = await api.del<UserSummary[]>(`/admin/users/${u.id}`);
      refreshTable();
      assignments = await api.get<Assignment[]>('/admin/assignments');
      message = t('admin.deletedUser', { email: u.email });
    } catch (e) { error = e instanceof Error ? e.message : t('common.couldNotDelete'); }
    finally { busy = false; }
  }

  // Live preview of the colour while choosing; Save keeps it, leaving the page without saving restores it.
  $effect(() => {
    applyBranding({ ...branding, accentColor: useAccent ? bAccent : null });
    return () => applyBranding(branding);
  });
  const lowContrast = $derived(useAccent && contrastOnWhite(bAccent) < 3);

  async function brandingCall(fn: () => Promise<Branding>, done: string) {
    if (bBusy) return;
    bBusy = true; bError = ''; bMessage = '';
    try { setBranding(await fn()); bMessage = done; }
    catch (e) { bError = e instanceof Error ? e.message : t('common.couldNotSave'); }
    finally { bBusy = false; }
  }

  const saveBranding = (e: SubmitEvent) => {
    e.preventDefault();
    return brandingCall(() => api.put<Branding>('/branding', {
      name: bName, welcome: bWelcome, accentColor: useAccent ? bAccent : null,
    }), t('admin.brandingSaved'));
  };

  function uploadLogo(e: Event) {
    const file = (e.currentTarget as HTMLInputElement).files?.[0];
    if (!file) return;
    if (file.size > 15 * 1024 * 1024) { bError = t('admin.imageTooBig'); return; }
    brandingCall(() => api.putFile<Branding>('/branding/logo', file), t('admin.logoUploaded')).finally(() => { if (fileInput) fileInput.value = ''; });
  }
  const removeLogo = () => confirm(t('common.deleteLogo')) && brandingCall(() => api.del<Branding>('/branding/logo'), t('admin.logoRemoved'));

  keepDraft('Admin', () => bName !== (branding.name ?? '') || bWelcome !== (branding.welcome ?? '') || (useAccent ? bAccent : null) !== (branding.accentColor ?? null) ? { bName, bWelcome, bAccent, useAccent } : undefined, (draft) => {
    ({ bName, bWelcome, bAccent, useAccent } = draft);
  });
  keepDraft('adminQuota', () => quotaChanged ? { fileLimit, quota, coachQuota, adminQuota } : undefined, (draft) => {
    ({ fileLimit, quota, coachQuota, adminQuota } = draft);
    quotaChanged = true;
  });
</script>

<h1>{session.me?.isAdmin ? t('admin.titleAdmin') : t('admin.titlePortal')}</h1>
{#if !session.me?.isStaff}
  <p class="muted">{t('admin.onlyServersAdminsCoaches')}</p>
{:else}
  {#if error}<p class="error" role="alert">{error} <button type="button" onclick={() => { error = ''; if (!settings) load(); refreshTable(); }}>{t('common.reload')}</button></p>{/if}
  {#if session.me.isAdmin}<AdminReports />{/if}
  <div class="two-col">
    <section class="card">
      <h2>{t('admin.lookPortal')}</h2>
      <p class="small muted">{t('admin.gymsNameLogoColour')}</p>
      <form onsubmit={saveBranding}>
        <fieldset disabled={bBusy}>
          <div class="logo-row">
            <div class="preview" role="group" aria-label={t('admin.preview')}>
              <BrandMark size="login" preview={{ name: bName.trim() || null, logoUrl: branding.logoUrl }} />
            </div>
            <div class="logo-actions">
              <label class="filebtn">
                {branding.logoUrl ? t('admin.replaceLogo') : t('admin.uploadLogo')}
                <input bind:this={fileInput} aria-invalid={bError === t('admin.imageTooBig')} aria-describedby={bError ? 'admin-error' : undefined} type="file" accept="image/png,image/jpeg,image/gif" onchange={uploadLogo} />
              </label>
              {#if branding.logoUrl}<button type="button" onclick={removeLogo}>{t('admin.removeLogo')}</button>{/if}
              <p class="small muted">{t('admin.pngJpegGifTransparent')}</p>
            </div>
          </div>
          <label>{t('admin.name')} <input bind:value={bName} maxlength="60" placeholder={t('admin.anvilfit')} /></label>
          <label>{t('admin.signPageText')}
            <textarea bind:value={bWelcome} maxlength="500" rows="3" placeholder={t('admin.eGMembersSign')}></textarea>
          </label>
          <div class="accent">
            <label class="check"><input type="checkbox" bind:checked={useAccent} /> {t('admin.ownColour')}</label>
            <input type="color" bind:value={bAccent} disabled={!useAccent} aria-label={t('admin.colour')} />
            <code class="small">{useAccent ? bAccent : t('admin.defaultAccent')}</code>
            <button type="button" class="primary sample" inert>{t('admin.sampleButton')}</button>
          </div>
          {#if lowContrast}<p class="small warn">{t('admin.colourLightLinksMay')}</p>{/if}
          <div class="row"><button class="primary">{t('common.save')}</button></div>
        </fieldset>
      </form>
      {#if bError}<p class="error small" id="admin-error" role="alert">{bError}</p>{/if}
      <p class="small" role="status" class:sr-only={!bMessage}>{bMessage}</p>
    </section>

    {#if session.me.isAdmin}
      <div class="stack">
        <section class="card">
          <h2>{t('admin.signUps')}</h2>
          {#if settings}
            <label class="check">
              <input type="checkbox" checked={settings.registrationOpen} disabled={busy}
                onchange={(e) => setRegistration(e.currentTarget.checked)} />
              {t('admin.allowAnyoneCreateAccount')}
            </label>
            <p class="small muted">
              {t('admin.whenOffSignPage')}
            </p>
          {:else}{#if !error}<p class="muted small">{t('common.loading')}</p>{/if}{/if}
        </section>

        <section class="card">
          <h2>{t('admin.bookingsTitle')}</h2>
          {#if settings}
            <label class="check">
              <input type="checkbox" checked={settings.bookings} disabled={busy}
                onchange={(e) => setBookings(e.currentTarget.checked)} />
              {t('admin.bookingsLabel')}
            </label>
            <p class="small muted">{t('admin.bookingsHint')}</p>
          {:else}{#if !error}<p class="muted small">{t('common.loading')}</p>{/if}{/if}
        </section>

        <section class="card">
          <h2>{t('admin.barcodeLookups')}</h2>
          {#if settings}
            <label class="check">
              <input type="checkbox" checked={settings.foodLookup} disabled={busy}
                onchange={(e) => setFoodLookup(e.currentTarget.checked)} />
              {t('admin.lookUpScannedBarcodes')}
            </label>
            <p class="small muted">
              {t('admin.serverAsksOpenFood')}
            </p>
          {:else}{#if !error}<p class="muted small">{t('common.loading')}</p>{/if}{/if}
        </section>

        <section class="card">
          <h2>{t('admin.photoStorage')}</h2>
          {#if settings}
            <form class="row quota" oninput={() => quotaChanged = true} onsubmit={saveQuota}>
              <label>{t('files.limit')} <input type="number" min="1" max="25" required bind:value={fileLimit} aria-describedby={quotaError ? 'quota-error' : undefined} /></label>
              <label>{t('admin.perAccountMb0')} <input type="number" min="0" max="10000000" bind:value={quota} aria-describedby={quotaError ? 'quota-error' : undefined} required /></label>
              <label>{t('admin.perCoachMb')} <input type="number" min="0" max="10000000" bind:value={coachQuota} placeholder={t('admin.sameAsMembers')} aria-describedby={quotaError ? 'quota-error' : undefined} /></label>
              <label>{t('admin.perAdminMb')} <input type="number" min="0" max="10000000" bind:value={adminQuota} placeholder={t('admin.sameAsCoaches')} aria-describedby={quotaError ? 'quota-error' : undefined} /></label>
              <button class="primary" disabled={busy}>{t('common.save')}</button>
            </form>
            <p class="small muted">{t('admin.storageHelp', { total: mb(Object.values(storage).reduce((a, b) => a + b, 0)) })}</p>
            {#if quotaError}<p class="error small" id="quota-error" role="alert">{quotaError}</p>{/if}
            <p class="small" role="status" class:sr-only={!quotaMessage}>{quotaMessage}</p>
          {/if}
        </section>

        <section class="card">
          <h2>{t('admin.maps')}</h2>
          {#if mapForm}
            <form class="mapform" aria-describedby={mapError ? 'map-error' : undefined} onsubmit={saveMap}>
              <label class="check"><input type="checkbox" bind:checked={mapForm.enabled} /> {t('admin.showMapTilesUnder')}</label>
              <label>{t('admin.tileUrl')} <input bind:value={mapForm.tileUrl} required disabled={!mapForm.enabled} /></label>
              <label>{t('admin.attribution')} <input bind:value={mapForm.attribution} required maxlength="200" disabled={!mapForm.enabled} /></label>
              <label>{t('admin.maxZoom')} <input type="number" min="1" max="22" bind:value={mapForm.maxZoom} disabled={!mapForm.enabled} /></label>
              <p class="small muted">
                <Trans key="admin.tileHint">{#snippet code(s: string)}<code>{s}</code>{/snippet}</Trans>
              </p>
              <div class="row">
                <button class="primary" disabled={busy}>{t('common.save')}</button>
                <button type="button" disabled={busy} onclick={() => (mapForm = { ...mapForm!, ...OSM })}>{t('admin.useOpenstreetmap')}</button>
              </div>
              {#if mapError}<p class="error small" id="map-error" role="alert">{mapError}</p>{/if}
              <p class="small" role="status" class:sr-only={!mapMessage}>{mapMessage}</p>
            </form>
          {/if}
        </section>

      </div>
    {/if}
  </div>
  {#if session.me.isAdmin}
    <div class="full">
    <AdminRules />
    <AdminEmail />
    <section class="card">
      <h2>{t('admin.accounts')} <span class="muted small">({num(tpage?.total ?? users.length)})</span></h2>
      <div class="filters">
        <label class="grow">{t('admin.search')} <input type="search" placeholder={t('admin.nameEmail')} bind:value={tq} oninput={() => (toffset = 0)} /></label>
        <label>{t('admin.role')}
          <select bind:value={trole} onchange={() => (toffset = 0)}>
            <option value="">{t('admin.all')}</option><option value="member">{t('admin.members')}</option><option value="coach">{t('admin.coaches')}</option><option value="admin">{t('admin.admins')}</option>
          </select>
        </label>
        <label>{t('admin.status')}
          <select bind:value={tstatus} onchange={() => (toffset = 0)}>
            <option value="all">{t('admin.all')}</option><option value="active">{t('admin.active')}</option><option value="disabled">{t('admin.disabled')}</option>
          </select>
        </label>
      </div>
      <div class="scroll">
        <table>
          <thead><tr><th>{t('admin.email')}</th><th>{t('admin.name')}</th><th>{t('admin.role')}</th><th class="num">{t('admin.photos')}</th><th>{t('admin.created')}</th><th><span class="sr-only">{t('admin.actions')}</span></th></tr></thead>
          <tbody>
            {#each tpage?.users ?? [] as u (u.id + u.role + u.disabled)}
              <tr>
                <td>{u.email}{#if u.disabled}{' '}<span class="badge">{t('admin.disabled')}</span>{/if}</td><td><ProfilePicture bind:picture={u.picture} admin id={u.id} name={u.displayName || u.email} />{u.displayName}</td>
                <td>
                  <select value={u.role} disabled={busy} aria-label={t('admin.roleOf', { email: u.email })}
                    onchange={(e) => setRole(u, e.currentTarget.value as Role)}>
                    {#each ROLES as r}<option value={r}>{t(`admin.roleName.${r}`)}</option>{/each}
                  </select>
                </td>
                <td class="small num">{mb(storage[u.id])}</td>
                <td class="small">{new Date(u.createdAt).toLocaleDateString(intlLocale())}</td>
                <td>{#if u.id !== session.me?.userId}<div class="actions">
                  {#if u.twoFactor}<button class="small-btn" disabled={busy} onclick={() => turnOffTwoFactor(u)} aria-label={t('admin.turnOff2StepFor', { email: u.email })}>{t('admin.turnOff2Step')}</button>{/if}
                  {#if !u.disabled}<button class="small-btn" disabled={busy} onclick={() => resetLink(u)} aria-label={t('admin.resetFor', { email: u.email })}>{t('admin.resetPassword')}</button>{/if}
                  <button class="small-btn" disabled={busy} onclick={() => setDisabled(u, !u.disabled)} aria-label={t(u.disabled ? 'admin.enableUser' : 'admin.disableUser', { email: u.email })}>{u.disabled ? t('admin.enable') : t('admin.disable')}</button>
                  <button class="small-btn danger" disabled={busy} onclick={() => removeUser(u)} aria-label={t('admin.deleteUser', { email: u.email })}>{t('common.delete')}</button>
                </div>{/if}</td>
              </tr>
            {/each}
          </tbody>
        </table>
      </div>
      {#if tpage}
        {#if !tpage.users.length}<p class="small muted">{t('admin.noAccountsMatch')}</p>
        {:else}
          <div class="pager small">
            <span>{t('common.rangeOf', { first: toffset + 1, last: toffset + tpage.users.length, total: tpage.total })}</span>
            <button class="small-btn" disabled={toffset === 0} onclick={() => (toffset = Math.max(0, toffset - PAGE_SIZE))}>{t('admin.previous')}</button>
            <button class="small-btn" disabled={toffset + PAGE_SIZE >= tpage.total} onclick={() => (toffset += PAGE_SIZE)}>{t('admin.next')}</button>
          </div>
        {/if}
      {/if}
      <p class="small muted">
        {t('admin.adminsRunServerCoaches')}
      </p>
      {#if resetFor}
        <div class="reset" role="status">
          <p class="small"><Trans key="admin.resetFor2" values={{ email: resetFor.email, until: new Date(resetFor.expiresAt).toLocaleString(intlLocale()) }}>{#snippet strong(s: string)}<strong>{s}</strong>{/snippet}</Trans></p>
          <div class="row"><input readonly value={resetFor.url} aria-label={t('admin.resetLink')} onfocus={(e) => e.currentTarget.select()} /><button aria-live="polite" class="small-btn" onclick={copyLink}>{copied ? t('admin.copied') : t('admin.copy')}</button><button class="small-btn" onclick={() => (resetFor = null)}>{t('admin.done')}</button></div>
        </div>
      {/if}
    </section>
      <p class="small" role="status" class:sr-only={!message}>{message}</p>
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
  .full { display: grid; gap: 16px; margin-top: 16px; grid-template-columns: minmax(0, 1fr); }
  .stack { display: grid; gap: 16px; align-content: start; min-width: 0; }
  .check { display: flex; gap: 8px; align-items: center; color: var(--text-primary); }
  .logo-row { display: flex; gap: 16px; align-items: center; flex-wrap: wrap; }
  .preview { border: 1px dashed var(--border); border-radius: var(--radius); padding: 16px; min-width: 180px; display: grid; place-items: center; }
  .logo-actions { display: grid; gap: 8px; flex: 1; min-width: 180px; }
  .logo-actions p { margin: 0; }
  .logo-actions button { justify-self: start; }
  .filebtn { display: inline-block; justify-self: start; padding: 8px 14px; border: 1px solid var(--border); border-radius: 8px; cursor: pointer; color: var(--text-primary); background: var(--surface-1); }
  .filebtn:focus-within { outline: 2px solid var(--focus); outline-offset: 2px; }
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
