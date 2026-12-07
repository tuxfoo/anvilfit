<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- The community rules people agree to before writing to each other. Admins replace the default text,
     and choose whether a change is big enough to ask everyone to agree again. -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { dateTime } from '../lib/format';
  import { renderMarkdown } from '../lib/markdown';
  import { loadRules, type CommunityRules } from '../lib/rules';
  import { tz } from '../lib/session.svelte';

  let rules = $state<CommunityRules | null>(null);
  let text = $state('');
  let askAgain = $state(false);
  let preview = $state(false);
  let busy = $state(false);
  let message = $state('');
  let error = $state('');

  loadRules().then((r) => { rules = r; text = r.text; }).catch((e) => (error = e.message));

  async function save(body: { text: string | null; askAgain: boolean }) {
    busy = true; error = ''; message = '';
    try {
      rules = await api.put<CommunityRules>('/admin/rules', body);
      text = rules.text; askAgain = false;
      message = body.askAgain ? 'Saved. Everyone will be asked to agree again before they next write.' : 'Saved.';
    } catch (e) { error = e instanceof Error ? e.message : 'Could not save'; }
    finally { busy = false; }
  }
  const submit = (e: SubmitEvent) => { e.preventDefault(); save({ text, askAgain }); };
</script>

<section class="card">
  <h2>{t('rules.title')}</h2>
  <p class="small muted">
    People agree to these when they sign up, and before they write comments, messages or announcements. App stores require
    them for apps where people write to each other. {rules?.isDefault ? 'This is the default text: change it to suit your gym.' : ''}
  </p>
  <form onsubmit={submit}>
    {#if preview}<div class="md box">{@html renderMarkdown(text)}</div>
    {:else}<textarea bind:value={text} rows="12" maxlength="10000" aria-label={t('rules.communityRulesMarkdown')}></textarea>{/if}
    <label class="opt"><input type="checkbox" bind:checked={askAgain} /> {t('rules.askEveryoneAgreeAgain')}</label>
    {#if rules?.changedAt}<p class="small muted">Last time everyone was asked: {dateTime(rules.changedAt, tz())}</p>{/if}
    {#if error}<p class="error small" role="alert">{error}</p>{/if}
    {#if message}<p class="small" role="status">{message}</p>{/if}
    <div class="row">
      <button class="primary" disabled={busy || !text.trim()}>{t('common.save')}</button>
      <button type="button" onclick={() => (preview = !preview)}>{preview ? 'Edit' : 'Preview'}</button>
      {#if rules && !rules.isDefault}<button type="button" disabled={busy} onclick={() => save({ text: null, askAgain })}>{t('rules.useDefaultText')}</button>{/if}
    </div>
  </form>
</section>

<style>
  form { display: grid; gap: 10px; }
  textarea { font-family: var(--mono, monospace); font-size: 0.85rem; }
  .box { border: 1px solid var(--border); border-radius: 8px; padding: 4px 14px; }
  .opt { display: flex; gap: 8px; align-items: center; font-size: 0.9rem; }
  .row { display: flex; gap: 8px; flex-wrap: wrap; }
</style>
