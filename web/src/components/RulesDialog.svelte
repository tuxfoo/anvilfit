<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Asks a signed-in person to agree to the community rules (new to them, or changed since). It opens
     when the session says so, and again when the server refuses a comment for want of it. -->
<script lang="ts">
  import { focusOverflow } from '../lib/focus';
  import { showDialog } from '../lib/dialog';
  import { t } from '../lib/i18n.svelte';
  import { renderMarkdown } from '../lib/markdown';
  import { acceptRules, loadRules, type CommunityRules } from '../lib/rules';
  import { rulesPrompt, session } from '../lib/session.svelte';

  let dialog: HTMLDialogElement;
  let rules = $state<CommunityRules | null>(null);
  let busy = $state(false);
  let error = $state('');

  let attempt = $state(0);
  $effect(() => {
    void attempt;
    if (rulesPrompt.open && session.me && !session.viewing) {
      let live = true;
      error = '';
      queueMicrotask(() => { if (live && !dialog.open) showDialog(dialog); });
      loadRules().then((r) => { if (live) rules = r; }).catch((e) => { if (live) error = e.message; });
      return () => { live = false; };
    } else if (dialog?.open) dialog.close();
  });

  async function agree() {
    if (busy) return;
    busy = true; error = '';
    try {
      await acceptRules();
      if (session.me) session.me.mustAcceptRules = false;
      dialog.close();
      rulesPrompt.open = false;
    } catch (e) { error = e instanceof Error ? e.message : t('rules.couldNotSave'); }
    finally { busy = false; }
  }
  const later = () => (rulesPrompt.open = false);
</script>

<dialog bind:this={dialog} aria-labelledby="rules-title" onclose={later}>
  <h2 tabindex="-1" id="rules-title">{rules?.changedAt && !rules.isDefault ? t('rules.changed') : t('rules.title')}</h2>
  <p class="small muted">{t('rules.before')}</p>
  {#if rules}<div class="md rules" role="region" aria-labelledby="rules-title" use:focusOverflow>{@html renderMarkdown(rules.text)}</div>{/if}
  {#if error}<p class="error small" role="alert">{error}{#if !rules} <button type="button" onclick={() => attempt++}>{t('common.retry')}</button>{/if}</p>{/if}
  <div class="row">
    <button type="button" onclick={() => dialog.close()}>{t('rules.notNow')}</button>
    <button type="button" class="primary" disabled={busy || !rules} onclick={agree}>{t('rules.agree')}</button>
  </div>
  <p class="small muted">{t('rules.notNowHelp')}</p>
</dialog>

<style>
  dialog { border: 1px solid var(--border); border-radius: var(--radius); padding: 20px; width: min(560px, calc(100vw - 24px)); background: var(--surface-1); color: var(--text-primary); }
  dialog::backdrop { background: rgba(0, 0, 0, 0.45); }
  h2 { margin: 0 0 6px; font-size: 1.1rem; }
  .rules { max-height: 50vh; overflow: auto; border: 1px solid var(--border); border-radius: 8px; padding: 4px 14px; margin: 10px 0; }
  .rules :global(li) { margin: 4px 0; }
  .row { display: flex; gap: 8px; justify-content: flex-end; }
</style>
