<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<script lang="ts">
  import { intlLocale } from '../lib/i18n.svelte';
  import { route } from '../lib/router.svelte';
  import { api } from '../lib/api';
  import TwoFactorCard from '../components/TwoFactorCard.svelte';
  import PasskeysCard from '../components/PasskeysCard.svelte';
  import { addDays, num, relativeTime, todayIn } from '../lib/format';
  import { deviceLabel } from '../lib/device';
  import { loadSession, rulesPrompt, session, SHARE_CATEGORIES, shareLabel, signOut, tz } from '../lib/session.svelte';
  import { renderMarkdown } from '../lib/markdown';
  import { loadRules, type CommunityRules } from '../lib/rules';
  import { disablePush, enablePush, pushState, type PushState } from '../lib/push';
  import type { ImportPreview, ImportResult, UserSettings } from '../lib/types';

  let coaches = $state<{ id: string; email: string; displayName: string }[] | null>(null);
  api.get<typeof coaches>('/me/coaches').then((c) => (coaches = c)).catch(() => {});
  let sharingBusy = $state(false);
  async function setSharing(on: boolean, key: 'shareProgressPhotos' | 'shareRoutes' = 'shareProgressPhotos') {
    if (!session.settings) return;
    sharingBusy = true; error = '';
    try { session.settings = await api.put<UserSettings>('/settings', { ...session.settings, [key]: on }); }
    catch (e) { error = e instanceof Error ? e.message : 'Could not save'; }
    finally { sharingBusy = false; }
  }
  const MEMBER_KINDS = [['exercise_session', 'Workouts'], ['nutrition', 'Food'], ['body_measurement', 'Check-ins'], ['progress_photo', 'Progress photos (when shared)'], ['mood', 'Mood check-ins']] as const;
  async function setMuted(kind: string, notify: boolean) {
    if (!session.settings) return;
    const muted = new Set(session.settings.mutedMemberKinds ?? []);
    if (notify) muted.delete(kind); else muted.add(kind);
    error = '';
    try { session.settings = await api.put<UserSettings>('/settings', { ...session.settings, mutedMemberKinds: [...muted] }); }
    catch (e) { error = e instanceof Error ? e.message : 'Could not save'; }
  }
  // Which bell items are pushed to devices (staff also get their members' entries).
  const PUSH_KINDS = $derived([
    ['messages', 'Messages'], ['group_chat', 'Group chats'], ['comments', 'Comments'], ['reactions', 'Reactions'], ['tasks', 'Tasks'],
    ...(session.me?.isStaff ? [['member_entries', 'What your members log']] : [['announcements', 'Group announcements'], ['coach_entries', 'Check-ins and photos your coach adds']]),
  ]);
  async function setPushed(kind: string, on: boolean) {
    if (!session.settings) return;
    const off = new Set(session.settings.pushOff ?? []);
    if (on) off.delete(kind); else off.add(kind);
    error = '';
    try { session.settings = await api.put<UserSettings>('/settings', { ...session.settings, pushOff: [...off] }); }
    catch (e) { error = e instanceof Error ? e.message : 'Could not save'; }
  }
  async function setShared(category: string, shared: boolean) {
    if (!session.settings) return;
    const hidden = new Set(session.settings.hiddenFromCoaches ?? []);
    if (shared) hidden.delete(category); else hidden.add(category);
    sharingBusy = true; error = '';
    try { session.settings = await api.put<UserSettings>('/settings', { ...session.settings, hiddenFromCoaches: [...hidden] }); }
    catch (e) { error = e instanceof Error ? e.message : 'Could not save'; }
    finally { sharingBusy = false; }
  }
  async function setPrivacy(m: number) {
    if (!session.settings) return;
    sharingBusy = true; error = '';
    try { session.settings = await api.put<UserSettings>('/settings', { ...session.settings, routePrivacyM: m }); }
    catch (e) { error = e instanceof Error ? e.message : 'Could not save'; }
    finally { sharingBusy = false; }
  }
  let pushNow = $state<PushState | null>(null);
  let pushBusy = $state(false);
  let pushMsg = $state('');
  let devices = $state<{ endpoint: string; label: string | null; createdAt: string }[]>([]);
  const loadDevices = () => api.get<typeof devices>('/push/subscriptions').then((d) => (devices = d)).catch(() => {});
  pushState().then((s) => (pushNow = s)).catch(() => (pushNow = 'unsupported'));
  loadDevices();
  async function togglePush(on: boolean) {
    pushBusy = true; pushMsg = '';
    try { pushNow = on ? await enablePush() : await disablePush(); if (pushNow === 'denied') pushMsg = 'Notifications are blocked for this site in your browser settings.'; }
    catch (e) { pushMsg = e instanceof Error ? e.message : 'Could not change notifications'; }
    finally { pushBusy = false; loadDevices(); }
  }
  async function testPush() {
    pushMsg = '';
    try { const r = await api.post<{ delivered: number }>('/push/test'); pushMsg = r.delivered ? `Sent to ${r.delivered} device${r.delivered > 1 ? 's' : ''}.` : 'No device accepted it.'; }
    catch (e) { pushMsg = e instanceof Error ? e.message : 'Could not send'; }
  }
  async function forget(endpoint: string) {
    await api.del(`/push/subscriptions?endpoint=${encodeURIComponent(endpoint)}`).catch(() => {});
    pushNow = await pushState().catch(() => pushNow);
    loadDevices();
  }
  let storageUse = $state<{ usedBytes: number; quotaBytes: number | null } | null>(null);
  api.get<typeof storageUse>('/me/storage').then((s) => (storageUse = s)).catch(() => {});
  let exporting = $state(false);
  let file = $state<File | null>(null);
  let preview = $state<ImportPreview | null>(null);
  let chosen = $state<Record<string, boolean>>({});
  let includeSettings = $state(false);
  let since = $state<'all' | '30' | '90' | '365' | 'custom'>('all');
  let customSince = $state(addDays(todayIn(tz()), -30));
  let result = $state<ImportResult | null>(null);
  let error = $state('');
  let busy = $state(false);

  // Where this account is signed in.
  interface Session { id: string; label: string; createdAt: string; lastUsed: string | null; expiresAt: string; current: boolean }
  let sessions = $state<Session[]>([]);
  let sessMsg = $state(''); let sessError = $state(''); let allSessions = $state(false);
  const loadSessions = () => api.get<Session[]>('/account/sessions').then((s) => (sessions = s)).catch(() => {});
  loadSessions();
  async function signOutDevice(s: Session) {
    if (!confirm(`Sign out ${deviceLabel(s.label)}? It will need the password to sign in again.`)) return;
    sessMsg = ''; sessError = '';
    try { await api.del(`/account/sessions/${s.id}`); sessMsg = `${deviceLabel(s.label)} is signed out.`; await loadSessions(); }
    catch (err) { sessError = err instanceof Error ? err.message : 'Could not sign it out'; }
  }
  async function signOutOthers() {
    if (!confirm('Sign out everywhere except this browser? Your phone app will need the password again.')) return;
    sessMsg = ''; sessError = '';
    try {
      const r = await api.post<{ signedOut: number }>('/account/sessions/sign-out-others');
      sessMsg = r.signedOut === 1 ? '1 other device is signed out.' : `${r.signedOut} other devices are signed out.`;
      await loadSessions();
    } catch (err) { sessError = err instanceof Error ? err.message : 'Could not sign them out'; }
  }

  // Password and account deletion.
  let pw = $state({ current: '', next: '', repeat: '' });
  let pwMsg = $state(''); let pwError = $state(''); let pwBusy = $state(false);
  async function changePassword(e: SubmitEvent) {
    e.preventDefault();
    pwMsg = ''; pwError = '';
    if (pw.next !== pw.repeat) { pwError = "The new passwords don't match."; return; }
    pwBusy = true;
    try {
      await api.post('/account/password', { current: pw.current, new: pw.next });
      pw = { current: '', next: '', repeat: '' };
      pwMsg = 'Password changed. Your other devices are signed out.';
    } catch (err) { pwError = err instanceof Error ? err.message : 'Could not change it'; }
    finally { pwBusy = false; }
  }
  // #/account?delete=1 (linked from the app stores' "delete your account" page) opens this step.
  let deleting = $state(route.params.get('delete') === '1');
  let deleteCard = $state<HTMLElement>();
  $effect(() => { if (route.params.get('delete') === '1') deleteCard?.scrollIntoView({ block: 'center' }); });
  let delPassword = $state(''); let delConfirm = $state(''); let delError = $state(''); let delBusy = $state(false);
  async function deleteAccount(e: SubmitEvent) {
    e.preventDefault();
    delError = ''; delBusy = true;
    try {
      await api.post('/account/delete', { password: delPassword });
      await signOut();
    } catch (err) { delError = err instanceof Error ? err.message : 'Could not delete it'; }
    finally { delBusy = false; }
  }

  /** Returns whether the download worked (the delete flow offers it first). */
  async function doExport(): Promise<boolean> {
    exporting = true; error = '';
    try { await api.download('/account/export', 'anvilfit-export.zip'); exported = true; return true; }
    catch (e) { error = e instanceof Error ? e.message : 'Export failed'; return false; }
    finally { exporting = false; }
  }
  let exported = $state(false);

  // People this account has blocked (from a message, comment or announcement).
  let blocked = $state<{ id: string; email: string; displayName: string }[]>([]);
  api.get<typeof blocked>('/blocks').then((b) => (blocked = b)).catch(() => {});
  async function unblock(id: string) {
    try { blocked = await api.del<typeof blocked>(`/blocks/${id}`); } catch (e) { error = e instanceof Error ? e.message : 'Could not unblock'; }
  }

  async function pick(e: Event) {
    file = (e.currentTarget as HTMLInputElement).files?.[0] ?? null;
    preview = null; result = null; error = '';
    if (!file) return;
    busy = true;
    try {
      preview = await api.upload<ImportPreview>('/account/import/preview', file);
      chosen = Object.fromEntries(preview.categories.map((c) => [c.kind, true]));
      includeSettings = false;
    } catch (err) { error = err instanceof Error ? err.message : 'Could not read that file'; }
    finally { busy = false; }
  }

  const sinceDate = $derived(
    since === 'all' ? null : since === 'custom' ? customSince : addDays(todayIn(tz()), -Number(since)),
  );
  const kinds = $derived(Object.entries(chosen).filter(([, v]) => v).map(([k]) => k));

  async function doImport() {
    if (!file) return;
    busy = true; error = ''; result = null;
    const q = new URLSearchParams({ kinds: kinds.join(','), settings: String(includeSettings) });
    if (sinceDate) q.set('since', sinceDate);
    try {
      result = await api.upload<ImportResult>(`/account/import?${q}`, file);
      if (result.settingsImported) await loadSession();
    } catch (err) { error = err instanceof Error ? err.message : 'Import failed'; }
    finally { busy = false; }
  }

  const fmt = (iso: string) => new Date(iso).toLocaleDateString(intlLocale(), { year: 'numeric', month: 'short', day: 'numeric' });
  let rules = $state<CommunityRules | null>(null);
  loadRules().then((r) => (rules = r)).catch(() => {});
</script>

<h1>Account</h1>
{#if error}<p class="error" role="alert">{error}</p>{/if}

<section class="card section">
  <h2>Community rules</h2>
  {#if session.me?.mustAcceptRules}
    <p class="small">You haven't agreed to this server's community rules{rules?.changedAt ? ' since they changed' : ''}, so you can't write comments, messages or announcements yet.</p>
    <div><button class="primary" onclick={() => (rulesPrompt.open = true)}>Read and agree</button></div>
  {:else}
    <p class="small muted">You've agreed to this server's community rules. If something breaks them, use <strong>Report</strong> on it.</p>
    {#if rules}<details class="small"><summary>Read them</summary><div class="md">{@html renderMarkdown(rules.text)}</div></details>{/if}
  {/if}
</section>

{#if blocked.length}
  <section class="card section">
    <h2>People you've blocked</h2>
    <p class="small muted">You don't see their comments, messages or announcements, and you can't message each other. Blocking doesn't change what a coach can see: your gym's admin assigns coaches, and above you choose what they see.</p>
    <ul class="sessions">
      {#each blocked as b (b.id)}<li><span><strong>{b.displayName || b.email}</strong></span><button class="link-btn" onclick={() => unblock(b.id)}>Unblock</button></li>{/each}
    </ul>
  </section>
{/if}

<section class="card section">
  <h2>Who can see your data</h2>
  {#if coaches == null}<p class="muted small">Loading…</p>
  {:else if !coaches.length}<p class="small">Only you. No coach is assigned to you.</p>
  {:else}
    <p class="small">These coaches can view your data. They can comment and react, give you tasks, and add check-ins and progress photos for you (marked as theirs, and you can delete them). They can't change your own entries. Your gym's admin assigns coaches; ask them to remove one.</p>
    <ul class="coaches">{#each coaches as c (c.id)}<li><strong>{c.displayName || c.email}</strong>{#if c.displayName}<span class="muted small email">{c.email}</span>{/if}</li>{/each}</ul>
    {#if session.settings}
      <fieldset class="share">
        <legend class="small">What my coaches can see</legend>
        {#each SHARE_CATEGORIES as category}
          <label class="check"><input type="checkbox" checked={!(session.settings.hiddenFromCoaches ?? []).includes(category)} disabled={sharingBusy} onchange={(e) => setShared(category, e.currentTarget.checked)} /> {shareLabel(category)}</label>
        {/each}
        <p class="small muted">Unticked: coaches don't see those entries or the charts and totals made from them, and aren't notified about them. Anything a coach entered for you stays visible to that coach.</p>
      </fieldset>
      <label class="check">
        <input type="checkbox" checked={session.settings.shareProgressPhotos} disabled={sharingBusy} onchange={(e) => setSharing(e.currentTarget.checked)} />
        Let my coaches see all my progress photos
      </label>
      <p class="small muted">Off: coaches see only the progress photos they took for you.</p>
      <label class="check">
        <input type="checkbox" checked={!!session.settings.shareRoutes} disabled={sharingBusy} onchange={(e) => setSharing(e.currentTarget.checked, 'shareRoutes')} />
        Let my coaches see my GPS routes
      </label>
      <p class="small muted">Off: coaches see a workout's distance, pace, elevation and heart rate, but not where you went. You can still share one workout's route from the workout itself.</p>
      <label class="privacy small">Hide the start and end of shared routes:
        <select value={String(session.settings.routePrivacyM ?? 200)} disabled={sharingBusy} onchange={(e) => setPrivacy(+e.currentTarget.value)}>
          <option value="0">Don't hide</option><option value="200">200 m</option><option value="500">500 m</option><option value="1000">1 km</option>
        </select>
      </label>
    {/if}
  {/if}
</section>

<section class="card section">
  <h2>Notifications on your devices</h2>
  <p class="small muted">Get the bell's news (comments, reactions, tasks, messages{session.me?.isStaff ? ', what your members log' : ''}) as notifications, even when AnvilFit isn't open. They're encrypted for each device: the browser's push service passes them on but can't read them. Comment and message text isn't sent, only who did what.</p>
  {#if pushNow === 'unsupported'}<p class="small">This browser doesn't support push notifications.</p>
  {:else if pushNow === 'insecure'}<p class="small">Push notifications need a secure (HTTPS) connection to this server.</p>
  {:else if pushNow}
    <div class="row">
      {#if pushNow === 'on'}
        <span class="small"><strong>On</strong> for this device.</span>
        <button disabled={pushBusy} onclick={() => togglePush(false)}>Turn off</button>
        <button disabled={pushBusy} onclick={testPush}>Send a test</button>
      {:else}
        <button class="primary" disabled={pushBusy || pushNow === 'denied'} onclick={() => togglePush(true)}>Turn on for this device</button>
      {/if}
    </div>
  {/if}
  {#if pushMsg}<p class="small" role="status">{pushMsg}</p>{/if}
  {#if devices.length && session.settings}
    <fieldset class="share">
      <legend class="small">Send to my devices</legend>
      {#each PUSH_KINDS as [k, label]}
        <label class="check"><input type="checkbox" checked={!(session.settings.pushOff ?? []).includes(k)} onchange={(e) => setPushed(k, e.currentTarget.checked)} /> {label}</label>
      {/each}
      <span class="small muted">Turned-off kinds still show in the bell.</span>
    </fieldset>
  {/if}
  {#if devices.length}
    <ul class="devices small">
      {#each devices as d (d.endpoint)}
        <li class="spread"><span>{d.label ?? 'Device'} <span class="muted">· since {new Date(d.createdAt).toLocaleDateString(intlLocale())}</span></span>
          <button class="link danger" onclick={() => forget(d.endpoint)}>Remove</button></li>
      {/each}
    </ul>
  {/if}
</section>

{#if session.me?.isStaff && session.settings}
  <section class="card section">
    <h2>Notifications from your members</h2>
    <p class="small muted">The bell tells you when members you coach log something. Comments, reactions and finished tasks always notify you.</p>
    {#each MEMBER_KINDS as [kind, label]}
      <label class="check"><input type="checkbox" checked={!(session.settings.mutedMemberKinds ?? []).includes(kind)} onchange={(e) => setMuted(kind, e.currentTarget.checked)} /> {label}</label>
    {/each}
  </section>
{/if}

<div class="two-col section">
  <section class="card">
    <h2>Export</h2>
    {#if storageUse}
      <p class="small">Photo storage: {(storageUse.usedBytes / 1_048_576).toFixed(1)} MB{storageUse.quotaBytes ? ` of ${Math.round(storageUse.quotaBytes / 1_048_576).toLocaleString(intlLocale())} MB` : ''}</p>
      {#if storageUse.quotaBytes}<div class="usage" aria-hidden="true"><span style:width={`${Math.min(100, (storageUse.usedBytes / storageUse.quotaBytes) * 100)}%`}></span></div>{/if}
    {/if}
    <p class="muted small">Download everything in this account (records, check-ins and settings) as one file. You can import it into any AnvilFit server.</p>
    <button class="primary" onclick={doExport} disabled={exporting}>{exporting ? 'Preparing…' : 'Download export'}</button>
  </section>

  <section class="card">
    <h2>Import</h2>
    <p class="muted small">Import an AnvilFit export. You'll choose what to bring in and how far back before anything is imported. Importing the same file twice won't create duplicates.</p>
    <input type="file" accept=".zip,application/zip" onchange={pick} aria-label="Export file" />

    {#if preview}
      <div class="grid preview">
        <p class="small muted">Exported {fmt(preview.exportedAt)}.</p>
        <fieldset>
          <legend>What to import</legend>
          <div class="row small">
            <button type="button" class="small-btn" onclick={() => (chosen = Object.fromEntries(preview!.categories.map((c) => [c.kind, true])))}>All</button>
            <button type="button" class="small-btn" onclick={() => (chosen = Object.fromEntries(preview!.categories.map((c) => [c.kind, false])))}>None</button>
          </div>
          {#each preview.categories as c}
            <label class="check">
              <input type="checkbox" bind:checked={chosen[c.kind]} />
              <span><strong>{c.label}</strong> <span class="muted">{num(c.count)} records, {fmt(c.from)} – {fmt(c.to)}</span></span>
            </label>
          {/each}
          {#if preview.hasSettings}
            <label class="check"><input type="checkbox" bind:checked={includeSettings} /> <span><strong>Settings</strong> <span class="muted">(replaces this account's profile, goals and preferences)</span></span></label>
          {/if}
        </fieldset>
        <fieldset>
          <legend>How far back</legend>
          <div class="row">
            {#each [['all', 'All history'], ['30', 'Last 30 days'], ['90', 'Last 90 days'], ['365', 'Last year'], ['custom', 'From a date']] as [v, l]}
              <label class="check"><input type="radio" name="since" value={v} bind:group={since} /> {l}</label>
            {/each}
          </div>
          {#if since === 'custom'}<label class="date">From <input type="date" bind:value={customSince} /></label>{/if}
        </fieldset>
        <div><button class="primary" onclick={doImport} disabled={busy || (!kinds.length && !includeSettings)}>{busy ? 'Importing…' : 'Import'}</button></div>
      </div>
    {/if}

    {#if result}
      <p role="status" class="small">
        Imported {num(result.imported)} records{result.unchanged ? `, ${num(result.unchanged)} were already here` : ''}{result.skipped ? `, ${num(result.skipped)} skipped by your choices` : ''}{result.rejected ? `, ${num(result.rejected)} could not be imported` : ''}{result.settingsImported ? '. Settings imported' : ''}.
      </p>
    {/if}
  </section>
</div>

<PasskeysCard />

<TwoFactorCard />

<section class="card section" aria-labelledby="sessions-h">
  <div class="spread">
    <h2 id="sessions-h">Where you're signed in</h2>
    {#if sessions.length > 1}<button onclick={signOutOthers}>Sign out everywhere else</button>{/if}
  </div>
  <p class="muted small">Browsers and phones signed in to this account. If you lose a phone or used a shared computer, sign it out here.</p>
  {#if sessError}<p class="error small" role="alert">{sessError}</p>{/if}
  {#if sessMsg}<p class="small" role="status">{sessMsg}</p>{/if}
  <ul class="sessions">
    {#each allSessions ? sessions : sessions.slice(0, 8) as s (s.id)}
      <li>
        <div>
          <strong>{deviceLabel(s.label)}</strong>{#if s.current} <span class="badge">This browser</span>{/if}
          <div class="small muted">Signed in {new Date(s.createdAt).toLocaleDateString(intlLocale(), { day: 'numeric', month: 'short', year: 'numeric' })} · last used {s.lastUsed ? relativeTime(s.lastUsed) : 'never'}</div>
        </div>
        {#if !s.current}<button onclick={() => signOutDevice(s)}>Sign out</button>{/if}
      </li>
    {/each}
  </ul>
  {#if sessions.length > 8}
    <button class="link-btn small" onclick={() => (allSessions = !allSessions)}>{allSessions ? 'Show fewer' : `Show all ${sessions.length}`}</button>
  {/if}
</section>

<div class="two-col section">
  <section class="card">
    <h2>Password</h2>
    <form class="grid" onsubmit={changePassword}>
      <label>Current password <input type="password" autocomplete="current-password" bind:value={pw.current} required /></label>
      <label>New password <input type="password" autocomplete="new-password" minlength="10" bind:value={pw.next} required /></label>
      <label>New password again <input type="password" autocomplete="new-password" minlength="10" bind:value={pw.repeat} required /></label>
      <p class="muted small">At least 10 characters. Changing it signs out your other devices, including the app.</p>
      {#if pwError}<p class="error small" role="alert">{pwError}</p>{/if}
      {#if pwMsg}<p class="small" role="status">{pwMsg}</p>{/if}
      <div><button class="primary" disabled={pwBusy}>{pwBusy ? 'Changing…' : 'Change password'}</button></div>
    </form>
  </section>

  <section class="card" bind:this={deleteCard}>
    <h2>Delete account</h2>
    <p class="muted small">
      Deletes this account on this server and everything in it: records, check-ins, photos, settings, tasks,
      and the comments and messages you wrote. It can't be undone. Download an export first if you might want your data later.
    </p>
    {#if !deleting}
      <button class="danger" onclick={() => (deleting = true)}>Delete my account…</button>
    {:else}
      <form class="grid" onsubmit={deleteAccount}>
        <div class="backup">
          {#if exported}<p class="small" role="status">Your copy is downloaded. Keep it somewhere safe: it can be imported into any AnvilFit server.</p>
          {:else}
            <p class="small"><strong>Keep a copy first?</strong> Download everything (records, check-ins, settings) as one file you can import into any AnvilFit server later.</p>
            <button type="button" onclick={doExport} disabled={exporting}>{exporting ? 'Preparing…' : 'Download a copy'}</button>
          {/if}
        </div>
        <label>Type DELETE to confirm <input bind:value={delConfirm} autocomplete="off" /></label>
        <label>Password <input type="password" autocomplete="current-password" bind:value={delPassword} required /></label>
        {#if delError}<p class="error small" role="alert">{delError}</p>{/if}
        <div class="row">
          <button class="danger" disabled={delBusy || delConfirm.trim() !== 'DELETE' || !delPassword}>{delBusy ? 'Deleting…' : 'Delete everything'}</button>
          <button type="button" onclick={() => { deleting = false; delPassword = ''; delConfirm = ''; delError = ''; }}>Cancel</button>
        </div>
      </form>
    {/if}
  </section>
</div>

<style>
  .row { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; }
  .backup { background: var(--surface-2); border-radius: 8px; padding: 10px 12px; display: grid; gap: 6px; justify-items: start; }
  .backup p { margin: 0; }
  .devices { list-style: none; padding: 0; margin: 10px 0 0; }
  .link-btn { border: 0; background: none; padding: 4px 0; color: var(--accent-text); cursor: pointer; }
  .sessions { list-style: none; padding: 0; margin: 10px 0 0; }
  .sessions li { border-top: 1px solid var(--border); padding: 8px 0; display: flex; gap: 12px; align-items: center; justify-content: space-between; }
  .devices li { border-top: 1px solid var(--border); padding: 6px 0; display: flex; gap: 8px; }
  .devices .link { border: 0; background: none; padding: 0; cursor: pointer; }
  .email { margin-left: 6px; }
  .share { border: 0; padding: 0; margin: 8px 0; display: grid; gap: 2px; }
  .usage { height: 6px; background: var(--surface-2); border-radius: 3px; overflow: hidden; margin-bottom: 10px; }
  .usage span { display: block; height: 100%; background: var(--accent); }
  .privacy { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; margin-top: 4px; }
  .coaches { margin: 8px 0; padding-left: 18px; }
  .check { display: flex; gap: 8px; align-items: center; color: var(--text-primary); }
  .section { margin-top: 16px; }
  .preview { margin-top: 14px; }
  .check { display: flex; gap: 8px; align-items: center; color: var(--text-primary); font-size: 0.9rem; margin: 6px 0; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
  .date { max-width: 200px; margin-top: 8px; }
</style>
