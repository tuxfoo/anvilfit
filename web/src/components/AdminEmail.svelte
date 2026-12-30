<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- The server's email (SMTP): for confirming addresses, "forgot password" links and notification
     emails members choose. The password is never shown again once saved. -->
<script lang="ts">
  import { keepDraft } from '../lib/recovery.svelte';
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { session } from '../lib/session.svelte';

  interface EmailSettings { enabled: boolean; host: string; port: number; security: 'starttls' | 'tls' | 'none'; username: string | null; from: string; fromName: string | null; siteUrl: string }
  interface View { settings: EmailSettings; passwordSet: boolean; passwordEncrypted: boolean }
  let view = $state<View | null>(null);
  let s = $state<EmailSettings | null>(null);
  let password = $state('');
  let clearPassword = $state(false);
  let busy = $state(false);
  let message = $state('');
  let error = $state('');

  let changed = false;
  const load = () => api.get<View>('/admin/email').then((v) => {
    view = v;
    if (!changed) s = { ...v.settings, siteUrl: v.settings.siteUrl || location.origin };
  }).catch((e) => (error = e.message));
  load();

  // The usual port for each kind of connection, unless one was typed.
  function setSecurity(sec: EmailSettings['security']) {
    if (!s) return;
    if ([587, 465, 25].includes(s.port)) s.port = sec === 'tls' ? 465 : sec === 'starttls' ? 587 : 25;
    s.security = sec;
  }

  async function save(e: SubmitEvent) {
    e.preventDefault();
    if (!s) return;
    if (busy) return;
    busy = true; error = message = '';
    try {
      view = await api.put<View>('/admin/email', { settings: s, password: clearPassword ? '' : password || null });
      password = ''; clearPassword = changed = false;
      message = t('adminEmail.saved');
    } catch (err) { error = err instanceof Error ? err.message : t('common.couldNotSave'); }
    finally { busy = false; }
  }
  async function test() {
    if (busy) return;
    busy = true; error = message = '';
    try { await api.post('/admin/email/test'); message = t('adminEmail.testSent', { address: session.me?.email ?? '' }); }
    catch (err) { error = err instanceof Error ? err.message : t('common.somethingWrong'); }
    finally { busy = false; }
  }

  keepDraft('AdminEmail', () => changed && s ? { s } : undefined, (draft) => {
    ({ s } = draft);
    changed = true;
  });
</script>

<section class="card">
  <h2>{t('adminEmail.title')}</h2>
  <p class="small muted">{t('adminEmail.intro')}</p>
  {#if s && view}
    <form oninput={() => changed = true} onsubmit={save} aria-describedby={error ? 'email-settings-error' : undefined}>
      <label class="check"><input type="checkbox" bind:checked={s.enabled} /> {t('adminEmail.enabled')}</label>
      {#if s.enabled}
        <div class="form-grid">
          <label>{t('adminEmail.host')} <input bind:value={s.host} required placeholder="smtp.example.org" autocomplete="off" spellcheck="false" /></label>
          <label>{t('adminEmail.security')}
            <select value={s.security} onchange={(e) => setSecurity(e.currentTarget.value as EmailSettings['security'])}>
              <option value="starttls">{t('adminEmail.starttls')}</option>
              <option value="tls">{t('adminEmail.tls')}</option>
              <option value="none">{t('adminEmail.none')}</option>
            </select>
          </label>
          <label>{t('adminEmail.port')} <input type="number" min="1" max="65535" bind:value={s.port} required /></label>
          <label>{t('adminEmail.username')} <input bind:value={s.username} autocomplete="off" spellcheck="false" /></label>
          <label>{t('adminEmail.password')}
            <input type="password" bind:value={password} autocomplete="new-password" disabled={clearPassword}
              placeholder={view.passwordSet ? t('adminEmail.passwordKept') : ''} />
          </label>
          <label>{t('adminEmail.from')} <input type="email" bind:value={s.from} required placeholder="no-reply@example.org" /></label>
          <label>{t('adminEmail.fromName')} <input bind:value={s.fromName} placeholder={t('adminEmail.fromNameHint')} /></label>
          <label>{t('adminEmail.siteUrl')} <input type="url" bind:value={s.siteUrl} required /></label>
        </div>
        {#if view.passwordSet}<label class="check small"><input type="checkbox" bind:checked={clearPassword} /> {t('adminEmail.removePassword')}</label>{/if}
        {#if s.security === 'none'}<p class="small warn">{t('adminEmail.noneWarn')}</p>{/if}
        {#if view.passwordSet && !view.passwordEncrypted}<p class="small muted">{t('adminEmail.notEncrypted')}</p>{/if}
      {/if}
      <div class="row">
        <button class="primary" disabled={busy}>{t('common.save')}</button>
        {#if view.settings.enabled}<button type="button" disabled={busy} onclick={test}>{t('adminEmail.test')}</button>{/if}
      </div>
    </form>
  {/if}
  <p class="small" role="status" class:sr-only={!message}>{message}</p>
  {#if error}<p class="small error" id="email-settings-error" role="alert">{error}{#if !view} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.retry')}</button>{/if}</p>{/if}
</section>

<style>
  form { display: grid; gap: 10px; }
  .check { display: flex; gap: 8px; align-items: center; color: var(--text-primary); }
  .row { display: flex; gap: 8px; flex-wrap: wrap; }
  .warn { color: var(--warning-text); }
</style>
