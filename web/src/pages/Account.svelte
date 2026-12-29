<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<script lang="ts">
  import { keepDraft } from '../lib/recovery.svelte';
  import FileChip from '../components/FileChip.svelte';
  import type { StoredFile } from '../lib/attachments';
  import { accountStep } from '../lib/focus';
  import ProfilePicture from '../components/ProfilePicture.svelte';
  import { latestOnly } from '../lib/latest';
  import Resource from '../components/Resource.svelte';
  import { onceWhileBusy } from '../lib/resilience';
  import RoutePrivacySelect from '../components/RoutePrivacySelect.svelte';
  import EmailNotifications from '../components/EmailNotifications.svelte';
  import Trans from '../components/Trans.svelte';
  import { intlLocale, t, tx } from '../lib/i18n.svelte';
  import { route } from '../lib/router.svelte';
  import { api } from '../lib/api';
  import TwoFactorCard from '../components/TwoFactorCard.svelte';
  import PasskeysCard from '../components/PasskeysCard.svelte';
  import { addDays, num, relativeTime, todayIn } from '../lib/format';
  import { deviceLabel } from '../lib/device';
  import { loadSession, sessionIssue, rulesPrompt, saveSettings, session, type SettingsChange, type WordSetting, SHARE_CATEGORIES, shareLabel, signOut, tz } from '../lib/session.svelte';
  import { renderMarkdown } from '../lib/markdown';
  import { loadRules, type CommunityRules } from '../lib/rules';
  import { disablePush, enablePush, pushState, type PushState } from '../lib/push';
  import type { ImportPreview, ImportResult } from '../lib/types';

  let coaches = $state<{ id: string; email: string; displayName: string }[] | null>(null);
  let sharingBusy = $state(false);
  let settingError = $state('');
  let failedSetting = $state<HTMLInputElement>();
  let settingsSaved = $state(false);
  async function saveCheckbox(input: HTMLInputElement, change: SettingsChange) {
    if (!session.settings || sharingBusy) return;
    const previous = !input.checked;
    sharingBusy = true; failedSetting = undefined; settingsSaved = false;
    try { await saveSettings(change); settingsSaved = true; }
    catch (e) {
      // The browser toggled the checkbox even though the saved settings didn't change.
      input.checked = previous;
      failedSetting = input;
      settingError = e instanceof Error ? e.message : t('common.couldNotSave');
    }
    finally { sharingBusy = false; }
  }
  $effect(() => {
    const field = failedSetting;
    if (!field) return;
    field.setAttribute('aria-describedby', 'setting-error');
    return () => field.removeAttribute('aria-describedby');
  });
  const MEMBER_KINDS = $derived((['exercise_session', 'nutrition', 'body_measurement', 'progress_photo', 'mood'] as const).map((k) => [k, t(`account.memberKind.${k}`)] as const));
  // Which bell items are pushed to devices (staff also get their members' entries).
  const PUSH_KINDS = $derived([
    ...(['messages', 'group_chat', 'comments', 'reactions', 'tasks', 'records', 'bookings'] as const).map((k) => [k, t(`account.pushKind.${k}`)]),
    ...(session.me?.isStaff ? (['member_entries', 'coach_entries'] as const) : (['announcements', 'coach_entries'] as const)).map((k) => [k, t(`account.pushKind.${k}`)]),
  ]);
  // All three lists store opt-outs, so checking a box removes one entry.
  function setOptOut(input: HTMLInputElement, key: WordSetting, word: string) {
    const entry = { [key]: [word] };
    return saveCheckbox(input, input.checked ? { remove: entry } : { add: entry });
  }
  let pushNow = $state<PushState | null>(null);
  let pushBusy = $state(false);
  let pushMsg = $state('');
  let devices = $state<{ endpoint: string; label: string | null; createdAt: string }[]>([]);
  let devicesError = $state('');
  const devicesGate = latestOnly();
  async function loadDevices() {
    const run = devicesGate.start();
    try {
      const list = await api.get<typeof devices>('/push/subscriptions');
      if (!devicesGate.stale(run)) { devices = list; devicesError = ''; }
    } catch (e) { if (!devicesGate.stale(run)) devicesError = e instanceof Error ? e.message : t('common.somethingWrong'); }
  }
  pushState().then((s) => (pushNow = s)).catch(() => (pushNow = 'unsupported'));
  loadDevices();
  async function togglePush(on: boolean) {
    if (pushBusy) return;
    pushBusy = true; pushMsg = '';
    try { pushNow = on ? await enablePush() : await disablePush(); if (pushNow === 'denied') pushMsg = t('account.pushBlocked'); }
    catch (e) { pushMsg = e instanceof Error ? e.message : t('account.pushCouldNotChange'); }
    finally { pushBusy = false; loadDevices(); }
  }
  const testPush = onceWhileBusy(async () => {
    pushMsg = '';
    try { const r = await api.post<{ delivered: number }>('/push/test'); pushMsg = r.delivered ? t('account.pushSent', { count: r.delivered }) : t('account.pushNone'); }
    catch (e) { pushMsg = e instanceof Error ? e.message : t('account.couldNotSend'); }
  });
  const forget = onceWhileBusy(async (endpoint: string) => {
    if (!confirm(t('common.forgetDevice'))) return;
    try { await api.del(`/push/subscriptions?endpoint=${encodeURIComponent(endpoint)}`); }
    catch (e) { pushMsg = e instanceof Error ? e.message : t('account.pushCouldNotChange'); return; }
    pushNow = await pushState().catch(() => pushNow);
    loadDevices();
  });
  let storageUse = $state<{ usedBytes: number; quotaBytes: number | null } | null>(null);
  let exporting = $state(false);
  let file = $state<File | null>(null);
  let preview = $state<ImportPreview | null>(null);
  let chosen = $state<Record<string, boolean>>({});
  let includeFiles = $state(false);
  let restored = $state<StoredFile[] | null>(null);
  async function showFiles() {
    try { restored = await api.get<StoredFile[]>('/account/files'); }
    catch { error = t('common.downloadFailed'); }
  }
  async function removeFile(file: StoredFile) {
    if (!confirm(t('files.confirm', { name: file.name }))) return;
    try { await api.del('/account/files/' + file.id); await showFiles(); }
    catch { error = t('common.somethingWrong'); }
  }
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
  const sessionsGate = latestOnly();
  async function loadSessions() {
    const run = sessionsGate.start();
    try {
      const list = await api.get<typeof sessions>('/account/sessions');
      if (!sessionsGate.stale(run)) { sessions = list; sessError = ''; }
    } catch (e) { if (!sessionsGate.stale(run)) sessError = e instanceof Error ? e.message : t('common.somethingWrong'); }
  }
  loadSessions();
  const signOutDevice = onceWhileBusy(async (s: Session) => {
    if (!confirm(t('account.confirmSignOut', { device: deviceLabel(s.label) }))) return;
    sessMsg = ''; sessError = '';
    try { await api.del(`/account/sessions/${s.id}`); sessMsg = t('account.deviceSignedOut', { device: deviceLabel(s.label) }); await loadSessions(); }
    catch (err) { sessError = err instanceof Error ? err.message : t('account.couldNotSignOut'); }
  });
  const signOutOthers = onceWhileBusy(async () => {
    if (!confirm(t('account.confirmSignOutOthers'))) return;
    sessMsg = ''; sessError = '';
    try {
      const r = await api.post<{ signedOut: number }>('/account/sessions/sign-out-others');
      sessMsg = t('account.othersSignedOut', { count: r.signedOut });
      await loadSessions();
    } catch (err) { sessError = err instanceof Error ? err.message : t('account.couldNotSignOutOthers'); }
  });

  // Password and account deletion.
  let pw = $state({ current: '', next: '', repeat: '' });
  let originalName = session.me?.displayName ?? '';
  let name = $state(originalName);
  let nameMsg = $state(''); let nameError = $state(''); let nameBusy = $state(false);
  async function saveName(e: SubmitEvent) {
    e.preventDefault();
    if (nameBusy) return;
    nameBusy = true; nameMsg = ''; nameError = '';
    try {
      await api.put('/account/name', { displayName: name.trim() });
      if (session.me) originalName = session.me.displayName = name.trim();
      nameMsg = t('account.nameSaved');
    } catch (err) { nameError = err instanceof Error ? err.message : t('common.couldNotSave'); }
    finally { nameBusy = false; }
  }
  let pwMsg = $state(''); let pwError = $state(''); let pwBusy = $state(false);
  async function changePassword(e: SubmitEvent) {
    e.preventDefault();
    pwMsg = ''; pwError = '';
    if (pw.next !== pw.repeat) { pwError = t('account.passwordsDiffer'); return; }
    if (pwBusy) return;
    pwBusy = true;
    try {
      await api.post('/account/password', { current: pw.current, new: pw.next });
      pw = { current: '', next: '', repeat: '' };
      pwMsg = t('account.passwordChanged');
    } catch (err) { pwError = err instanceof Error ? err.message : t('account.couldNotChange'); }
    finally { pwBusy = false; }
  }
  // #/account?delete=1 (linked from the app stores' "delete your account" page) opens this step.
  let deleting = $state(route.params.get('delete') === '1');
  let deleteCard = $state<HTMLElement>();
  $effect(() => { if (route.params.get('delete') === '1') deleteCard?.scrollIntoView({ block: 'center' }); });
  let delPassword = $state(''); let delConfirm = $state(''); let delError = $state(''); let delBusy = $state(false);
  async function deleteAccount(e: SubmitEvent) {
    e.preventDefault();
    if (delBusy) return;
    delError = ''; delBusy = true;
    try {
      await api.post('/account/delete', { password: delPassword });
      await signOut();
    } catch (err) { delError = err instanceof Error ? err.message : t('account.couldNotDeleteIt'); }
    finally { delBusy = false; }
  }

  /** Returns whether the download worked (the delete flow offers it first). */
  async function doExport(): Promise<boolean> {
    exporting = true; error = '';
    try { await api.download('/account/export', 'anvilfit-export.zip'); exported = true; return true; }
    catch (e) { error = e instanceof Error ? e.message : t('account.exportFailed'); return false; }
    finally { exporting = false; }
  }
  let exported = $state(false);

  // People this account has blocked (from a message, comment or announcement).
  let blocked = $state<{ id: string; email: string; displayName: string }[]>([]);
  const unblock = onceWhileBusy(async (id: string) => {
    try { blocked = await api.del<typeof blocked>(`/blocks/${id}`); } catch (e) { error = e instanceof Error ? e.message : t('account.couldNotUnblock'); }
  });

  let fileError = $state('');
  async function pick(e: Event) {
    file = (e.currentTarget as HTMLInputElement).files?.[0] ?? null;
    preview = null; result = null; fileError = error = '';
    if (!file) return;
    if (busy) return;
    busy = true;
    try {
      preview = await api.upload<ImportPreview>('/account/import/preview', file);
      chosen = Object.fromEntries(preview.categories.map((c) => [c.kind, true]));
      includeSettings = false; includeFiles = !!preview.files;
    } catch (err) { fileError = err instanceof Error ? err.message : t('account.couldNotRead'); }
    finally { busy = false; }
  }

  const sinceDate = $derived(
    since === 'all' ? null : since === 'custom' ? customSince : addDays(todayIn(tz()), -Number(since)),
  );
  const kinds = $derived(Object.entries(chosen).filter(([, v]) => v).map(([k]) => k));

  let profileRevision = $state(0);
  async function doImport() {
    if (!file) return;
    if (busy) return;
    busy = true; error = ''; result = null;
    const q = new URLSearchParams({ kinds: kinds.join(','), settings: String(includeSettings), files: String(includeFiles) });
    if (sinceDate) q.set('since', sinceDate);
    try {
      result = await api.upload<ImportResult>(`/account/import?${q}`, file);
      if (result.filesImported) await showFiles();
      if (result.settingsImported) {
        profileRevision++;
        await loadSession();
        if (sessionIssue.error) error = sessionIssue.error;
      }
    } catch (err) { error = err instanceof Error ? err.message : t('account.importFailed'); }
    finally { busy = false; }
  }

  const fmt = (iso: string) => new Date(iso).toLocaleDateString(intlLocale(), { year: 'numeric', month: 'short', day: 'numeric' });
  let rules = $state<CommunityRules | null>(null);

  keepDraft('Account', () => name.trim() !== originalName ? { name } : undefined, (draft) => {
    ({ name } = draft);
  });
</script>

<Resource read={() => api.get<typeof coaches>('/me/coaches')} apply={(c) => { coaches = c; }} />
<Resource read={() => api.get<typeof storageUse>('/me/storage')} apply={(s) => { storageUse = s; }} />
<Resource read={() => api.get<typeof blocked>('/blocks')} apply={(b) => { blocked = b; }} />
<Resource read={() => loadRules()} apply={(r) => { rules = r; }} />

<h1>{t('account.account')}</h1>
{#if failedSetting}<p class="error" id="setting-error" role="alert">{settingError}</p>{/if}
<span class="sr-only" role="status">{settingsSaved ? t('settings.saved') : ''}</span>
{#if devicesError}<p class="error" role="alert">{devicesError} <button onclick={() => { devicesError = ''; loadDevices(); }}>{t('common.retry')}</button></p>{/if}
{#if error}<p class="error" role="alert">{error}</p>{/if}

<section class="card section">
  {#if session.me}
    <h2>{t('picture.title')}</h2>
    {#key profileRevision}
      <ProfilePicture bind:picture={session.me.picture} id={session.me.userId} name={session.me.displayName || session.me.email} />
    {/key}
    <p class="small muted">{t('picture.hint')}</p>
  {/if}
  <h2>{t('account.yourName')}</h2>
  <form class="name-row" onsubmit={saveName}>
    <label>{t('account.name')} <input bind:value={name} aria-describedby={nameError ? 'name-error' : undefined} maxlength="60" autocomplete="name" placeholder={t('account.namePlaceholder')} /></label>
    <button class="primary" disabled={nameBusy || name.trim() === (session.me?.displayName ?? '')}>{t('common.save')}</button>
  </form>
  <p class="small muted">{t('account.nameHint')}</p>
  {#if nameError}<p class="error small" id="name-error" role="alert">{nameError}</p>{/if}
  <p class="small" role="status" class:sr-only={!nameMsg}>{nameMsg}</p>
</section>

<section class="card section">
  <h2>{t('account.communityRules')}</h2>
  {#if session.me?.mustAcceptRules}
    <p class="small">{rules?.changedAt ? t('account.notAgreedChanged') : t('account.notAgreed')}</p>
    <div><button class="primary" onclick={() => (rulesPrompt.open = true)}>{t('account.readAgree')}</button></div>
  {:else}
    <p class="small muted"><Trans key="account.rulesAgreed">{#snippet strong(s: string)}<strong>{s}</strong>{/snippet}</Trans></p>
    {#if rules}<details class="small"><summary>{t('account.readThem')}</summary><div class="md">{@html renderMarkdown(rules.text)}</div></details>{/if}
  {/if}
</section>

{#if blocked.length}
  <section class="card section">
    <h2>{t('account.peopleYouveBlocked')}</h2>
    <p class="small muted">{t('account.dontSeeTheirComments')}</p>
    <ul class="sessions">
      {#each blocked as b (b.id)}<li><span><strong>{b.displayName || b.email}</strong></span><button class="link-btn" onclick={() => unblock(b.id)}>{t('account.unblock')}</button></li>{/each}
    </ul>
  </section>
{/if}

<section class="card section">
  <h2>{t('account.whoCanSeeData')}</h2>
  {#if coaches == null}<p class="muted small">{t('common.loading')}</p>
  {:else if !coaches.length}<p class="small">{t('account.onlyNoCoachAssigned')}</p>
  {:else}
    <p class="small">{t('account.theseCoachesCanView')}</p>
    <ul class="coaches">{#each coaches as c (c.id)}<li><strong>{c.displayName || c.email}</strong>{#if c.displayName && c.displayName !== c.email}<span class="muted small email">{c.email}</span>{/if}</li>{/each}</ul>
  {/if}
  {#if session.settings}
    <fieldset class="share">
      <legend class="small">{t('account.whatMyCoachesCan')}</legend>
      {#each SHARE_CATEGORIES as category}
        <label class="check"><input type="checkbox" value={category} checked={!(session.settings.hiddenFromCoaches ?? []).includes(category)} disabled={sharingBusy} onchange={(e) => setOptOut(e.currentTarget, 'hiddenFromCoaches', category)} /> {shareLabel(category)}</label>
      {/each}
      <p class="small muted">{t('account.untickedCoachesDontSee')}</p>
    </fieldset>
    <label class="check">
      <input type="checkbox" checked={session.settings.shareProgressPhotos} disabled={sharingBusy} onchange={(e) => saveCheckbox(e.currentTarget, { set: { shareProgressPhotos: e.currentTarget.checked } })} />
      {t('account.letMyCoachesSee')}
    </label>
    <p class="small muted">{t('account.offCoachesSeeOnly')}</p>
    <label class="check">
      <input type="checkbox" checked={!!session.settings.shareRoutes} disabled={sharingBusy} onchange={(e) => saveCheckbox(e.currentTarget, { set: { shareRoutes: e.currentTarget.checked } })} />
      {t('account.letMyCoachesSee2')}
    </label>
    <p class="small muted">{t('account.offCoachesSeeWorkouts')}</p>
    <RoutePrivacySelect bind:busy={sharingBusy} hint />
  {/if}
</section>

<section class="card section">
  <h2>{t('account.notificationsDevices')}</h2>
  <p class="small muted">{session.me?.isStaff ? t('account.pushIntroStaff') : t('account.pushIntro')}</p>
  {#if pushNow === 'unsupported'}<p class="small">{t('account.browserDoesntSupportPush')}</p>
  {:else if pushNow === 'homeScreen'}<p class="small">{t('account.pushNeedsHomeScreen')}</p>
  {:else if pushNow === 'insecure'}<p class="small">{t('account.pushNotificationsNeedSecure')}</p>
  {:else if pushNow}
    <div class="row">
      {#if pushNow === 'on'}
        <span class="small"><Trans key="account.pushOn">{#snippet strong(s: string)}<strong>{s}</strong>{/snippet}</Trans></span>
        <button disabled={pushBusy} onclick={() => togglePush(false)}>{t('account.turnOff')}</button>
        <button disabled={pushBusy} onclick={testPush}>{t('account.sendTest')}</button>
      {:else}
        <button class="primary" disabled={pushBusy || pushNow === 'denied'} onclick={() => togglePush(true)}>{t('account.turnDevice')}</button>
      {/if}
    </div>
  {/if}
  <p class="small" role="status" class:sr-only={!pushMsg}>{pushMsg}</p>
  {#if devices.length && session.settings}
    <fieldset class="share">
      <legend class="small">{t('account.sendMyDevices')}</legend>
      {#each PUSH_KINDS as [k, label]}
        <label class="check"><input type="checkbox" checked={!(session.settings.pushOff ?? []).includes(k)} disabled={sharingBusy} onchange={(e) => setOptOut(e.currentTarget, 'pushOff', k)} /> {label}</label>
      {/each}
      <span class="small muted">{t('account.turnedOffKindsStill')}</span>
    </fieldset>
  {/if}
  {#if devices.length}
    <ul class="devices small">
      {#each devices as d (d.endpoint)}
        <li class="spread"><span>{d.label ?? t('account.device')} <span class="muted">{t('account.since', { date: new Date(d.createdAt).toLocaleDateString(intlLocale()) })}</span></span>
          <button class="link danger" onclick={() => forget(d.endpoint)}>{t('account.remove')}</button></li>
      {/each}
    </ul>
  {/if}
</section>

<EmailNotifications kinds={PUSH_KINDS} />

{#if session.me?.isStaff && session.settings}
  <section class="card section">
    <h2>{t('account.notificationsFromMembers')}</h2>
    <p class="small muted">{t('account.bellTellsWhenMembers')}</p>
    {#each MEMBER_KINDS as [kind, label]}
      <label class="check"><input type="checkbox" checked={!(session.settings.mutedMemberKinds ?? []).includes(kind)} disabled={sharingBusy} onchange={(e) => setOptOut(e.currentTarget, 'mutedMemberKinds', kind)} /> {label}</label>
    {/each}
  </section>
{/if}

<div class="two-col section">
  <section class="card">
    <h2>{t('account.export')}</h2>
    {#if storageUse}
      <p class="small">{storageUse.quotaBytes ? t('account.storageOf', { used: num(storageUse.usedBytes / 1_048_576, 1), quota: Math.round(storageUse.quotaBytes / 1_048_576) }) : t('account.storage', { used: num(storageUse.usedBytes / 1_048_576, 1) })}</p>
      {#if storageUse.quotaBytes}<div class="usage" aria-hidden="true"><span style:width={`${Math.min(100, (storageUse.usedBytes / storageUse.quotaBytes) * 100)}%`}></span></div>{/if}
    {/if}
    <p class="muted small">{t('account.downloadEverythingAccountRecords')}</p>
    <button class="primary" onclick={doExport} disabled={exporting}>{exporting ? t('account.preparing') : t('account.downloadExport')}</button>
  </section>

  <section class="card">
    <h2>{t('account.import')}</h2>
    <button type="button" onclick={showFiles}>{t('files.restored')}</button>
    {#if restored}
      {#each restored as file (file.id)}
        <div class="row"><FileChip {file} /><button type="button" class="danger" onclick={() => removeFile(file)} aria-label={t('files.remove', { name: file.name })}>{t('common.delete')}</button></div>
      {:else}<p role="status">{t('files.none')}</p>{/each}
    {/if}
    <p class="muted small">{t('account.importAnvilfitExportYoull')}</p>
    <input type="file" accept=".zip,application/zip" disabled={busy} onchange={pick} aria-label={t('account.exportFile')} aria-describedby={fileError ? 'file-error' : undefined} />
    {#if fileError}<p id="file-error" role="alert" class="error small">{fileError}</p>{/if}

    {#if preview}
      <div class="grid preview">
        <p class="small muted">{t('account.exportedOn', { date: fmt(preview.exportedAt) })}</p>
        <fieldset>
          <legend>{t('account.whatImport')}</legend>
          <div class="row small">
            <button type="button" class="small-btn" onclick={() => (chosen = Object.fromEntries(preview!.categories.map((c) => [c.kind, true])))}>{t('account.all')}</button>
            <button type="button" class="small-btn" onclick={() => (chosen = Object.fromEntries(preview!.categories.map((c) => [c.kind, false])))}>{t('account.none')}</button>
          </div>
          {#each preview.categories as c}
            <label class="check">
              <input type="checkbox" bind:checked={chosen[c.kind]} />
              <span><strong>{tx(`kind.${c.kind}`, c.label)}</strong> <span class="muted">{t('account.importCategory', { count: c.count, from: fmt(c.from), to: fmt(c.to) })}</span></span>
            </label>
          {/each}
          {#if preview.files}
            <label class="check"><input type="checkbox" bind:checked={includeFiles} /> {t('files.import', { count: preview.files })}</label>
          {/if}
          {#if preview.hasSettings}
            <label class="check"><input type="checkbox" bind:checked={includeSettings} /> <span><strong>{t('account.settings')}</strong> <span class="muted">{t('account.replacesAccountsProfileGoals')}</span></span></label>
          {/if}
        </fieldset>
        <fieldset>
          <legend>{t('account.howFarBack')}</legend>
          <div class="row">
            {#each (['all', '30', '90', '365', 'custom'] as const).map((v) => [v, t(`account.range.${v}`)]) as [v, l]}
              <label class="check"><input type="radio" name="since" value={v} bind:group={since} /> {l}</label>
            {/each}
          </div>
          {#if since === 'custom'}<label class="date">{t('account.from')} <input type="date" bind:value={customSince} /></label>{/if}
        </fieldset>
        <div><button class="primary" onclick={doImport} disabled={busy || (!kinds.length && !includeSettings && !includeFiles)}>{busy ? t('account.importing') : t('account.import')}</button></div>
      </div>
    {/if}

    <p role="status" class="small" class:sr-only={!result}>
      {#if result}
        {t('account.imported', { count: result.imported })}{result.unchanged ? t('account.alreadyHere', { count: result.unchanged }) : ''}{result.skipped ? t('account.skippedByChoice', { count: result.skipped }) : ''}{result.rejected ? t('account.rejected', { count: result.rejected }) : ''}{result.settingsImported ? t('account.settingsImported') : ''}{t('account.end')}
      {/if}
    </p>
  </section>
</div>

<PasskeysCard />

<TwoFactorCard />

<section class="card section" aria-labelledby="sessions-h">
  <div class="spread">
    <h2 id="sessions-h">{t('account.whereYoureSigned')}</h2>
    {#if sessions.length > 1}<button onclick={signOutOthers}>{t('account.signOutEverywhereElse')}</button>{/if}
  </div>
  <p class="muted small">{t('account.browsersPhonesSignedAccount')}</p>
  {#if sessError}<p class="error small" role="alert">{sessError} <button onclick={() => { sessError = ''; loadSessions(); }}>{t('common.reload')}</button></p>{/if}
  <p class="small" role="status" class:sr-only={!sessMsg}>{sessMsg}</p>
  <ul class="sessions">
    {#each allSessions ? sessions : sessions.slice(0, 8) as s (s.id)}
      <li>
        <div>
          <strong>{deviceLabel(s.label)}</strong>{#if s.current}{' '}<span class="badge">{t('account.browser')}</span>{/if}
          <div class="small muted">{t('account.signedIn', { date: new Date(s.createdAt).toLocaleDateString(intlLocale(), { day: 'numeric', month: 'short', year: 'numeric' }), when: s.lastUsed ? relativeTime(s.lastUsed) : t('account.never') })}</div>
        </div>
        {#if !s.current}<button onclick={() => signOutDevice(s)}>{t('common.signOut')}</button>{/if}
      </li>
    {/each}
  </ul>
  {#if sessions.length > 8}
    <button class="link-btn small" onclick={() => (allSessions = !allSessions)}>{allSessions ? t('account.showFewer') : t('account.showAll', { count: sessions.length })}</button>
  {/if}
</section>

<div class="two-col section">
  <section class="card">
    <h2>{t('account.password')}</h2>
    <form class="grid" onsubmit={changePassword}>
      <label>{t('account.currentPassword')} <input type="password" autocomplete="current-password" bind:value={pw.current} required /></label>
      <label>{t('account.newPassword')} <input type="password" autocomplete="new-password" minlength="10" bind:value={pw.next} required /></label>
      <label>{t('account.newPasswordAgain')} <input type="password" autocomplete="new-password" minlength="10" bind:value={pw.repeat} aria-invalid={pwError === t('account.passwordsDiffer')} aria-describedby={pwError ? 'account-error' : undefined} required /></label>
      <p class="muted small">{t('account.least10CharactersChanging')}</p>
      {#if pwError}<p class="error small" id="account-error" role="alert">{pwError}</p>{/if}
      <p class="small" role="status" class:sr-only={!pwMsg}>{pwMsg}</p>
      <div><button class="primary" disabled={pwBusy}>{pwBusy ? t('account.changing') : t('account.changePassword')}</button></div>
    </form>
  </section>

  <section class="card" bind:this={deleteCard}>
    <h2>{t('account.deleteAccount')}</h2>
    <p class="muted small">
      {t('account.deletesAccountServerEverything')}
    </p>
    {#if !deleting}
      <button class="danger" onclick={() => (deleting = true)}>{t('account.deleteMyAccount')}</button>
    {:else}
      <form class="grid" onsubmit={deleteAccount}>
        <div class="backup" tabindex="-1" use:accountStep>
          <p class="small" role="status" class:sr-only={!exported}>{exported ? t('account.copyDownloadedKeepSomewhere') : ''}</p>
          {#if !exported}
            <p class="small"><Trans key="account.keepCopy">{#snippet strong(s: string)}<strong>{s}</strong>{/snippet}</Trans></p>
            <button type="button" onclick={doExport} disabled={exporting}>{exporting ? t('account.preparing') : t('account.downloadCopy')}</button>
          {/if}
        </div>
        <label>{t('account.typeDeleteConfirm')} <input bind:value={delConfirm} required autocomplete="off" /></label>
        <label>{t('account.password')} <input type="password" autocomplete="current-password" bind:value={delPassword} aria-describedby={delError ? 'delete-error' : undefined} required /></label>
        {#if delError}<p class="error small" id="delete-error" role="alert">{delError}</p>{/if}
        <div class="row">
          <button class="danger" disabled={delBusy || delConfirm.trim() !== 'DELETE' || !delPassword}>{delBusy ? t('account.deleting') : t('account.deleteEverything')}</button>
          <button type="button" onclick={() => { deleting = false; delPassword = ''; delConfirm = ''; delError = ''; }}>{t('common.cancel')}</button>
        </div>
      </form>
    {/if}
  </section>
</div>

<style>
  .name-row { display: flex; gap: 0.5rem; align-items: flex-end; flex-wrap: wrap; }
  .name-row label { flex: 1; min-width: 14rem; max-width: 24rem; }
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
  .coaches { margin: 8px 0; padding-left: 18px; }
  .check { display: flex; gap: 8px; align-items: center; color: var(--text-primary); }
  .section { margin-top: 16px; }
  .preview { margin-top: 14px; }
  .check { display: flex; gap: 8px; align-items: center; color: var(--text-primary); font-size: 0.9rem; margin: 6px 0; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
  .date { max-width: 200px; margin-top: 8px; }
</style>
