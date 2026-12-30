<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- The community rules people agree to before writing to each other. Admins replace the default text,
     and choose whether a change is big enough to ask everyone to agree again. -->
<script lang="ts">
  import { keepDraft } from '../lib/recovery.svelte';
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

  let restored = false;
  const load = () => loadRules().then((r) => { rules = r; if (!restored) text = r.text; }).catch((e) => (error = e.message));
  load();

  async function save(body: { text: string | null; askAgain: boolean }) {
    if (busy) return;
    busy = true; error = ''; message = '';
    try {
      rules = await api.put<CommunityRules>('/admin/rules', body);
      text = rules.text; askAgain = restored = false;
      message = body.askAgain ? t('rules.admin.savedAsk') : t('rules.admin.saved');
    } catch (e) { error = e instanceof Error ? e.message : t('common.couldNotSave'); }
    finally { busy = false; }
  }
  const submit = (e: SubmitEvent) => { e.preventDefault(); save({ text, askAgain }); };

  keepDraft('AdminRules', () => restored || (rules && (text !== rules.text || askAgain)) ? { text, askAgain } : undefined, (draft) => {
    ({ text, askAgain } = draft);
    restored = true;
  });
</script>

<section class="card">
  <h2>{t('rules.title')}</h2>
  <p class="small muted">
    {t('rules.admin.intro')} {rules?.isDefault ? t('rules.admin.isDefault') : ''}
  </p>
  <form onsubmit={submit}>
    {#if preview}<div class="md box">{@html renderMarkdown(text)}</div>
    {:else}<textarea aria-describedby={error ? 'rules-error' : undefined} disabled={!rules} required bind:value={text} rows="12" maxlength="10000" aria-label={t('rules.communityRulesMarkdown')}></textarea>{/if}
    <label class="opt"><input type="checkbox" bind:checked={askAgain} /> {t('rules.askEveryoneAgreeAgain')}</label>
    {#if rules?.changedAt}<p class="small muted">{t('rules.admin.lastAsked', { when: dateTime(rules.changedAt, tz()) })}</p>{/if}
    {#if error}<p class="error small" id="rules-error" role="alert">{error}{#if !rules} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.retry')}</button>{/if}</p>{/if}
    <p class="small" role="status" class:sr-only={!message}>{message}</p>
    <div class="row">
      <button class="primary" disabled={busy || !text.trim()}>{t('common.save')}</button>
      <button type="button" onclick={() => (preview = !preview)}>{preview ? t('common.edit') : t('rules.admin.preview')}</button>
      {#if rules && !rules.isDefault}<button type="button" disabled={busy} onclick={() => confirm(t('common.resetRules')) && save({ text: null, askAgain })}>{t('rules.useDefaultText')}</button>{/if}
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
