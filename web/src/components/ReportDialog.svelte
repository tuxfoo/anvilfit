<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Report a comment, message, announcement or person to this server's admins, and (for a person)
     block them. Use: bind:this, then .open({ kind, id, label, person }). -->
<script lang="ts">
  import { showDialog } from '../lib/dialog';
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import type { PersonRef } from '../lib/session.svelte';

  type Kind = 'comment' | 'announcement' | 'chat' | 'user';
  let { onblocked }: { onblocked?: () => void } = $props();

  const headingId = $props.id();
  let dialog: HTMLDialogElement;
  let target = $state<{ kind: Kind; id: string; label: string; person?: PersonRef | null } | null>(null);
  let reason = $state('harassment');
  let details = $state('');
  let alsoBlock = $state(false);
  let busy = $state(false);
  let error = $state('');
  let reported = $state(false);
  let done = $state('');

  const REASONS = $derived((['harassment', 'inappropriate', 'spam', 'self-harm', 'other'] as const).map((r) => [r, t(`report.reason.${r}`)] as const));

  function discard() {
    return reported || !details.trim() || confirm(t('common.discardDraft'));
  }

  export function open(t: { kind: Kind; id: string; label: string; person?: PersonRef | null }) {
    reported = false; target = t; reason = 'harassment'; details = ''; alsoBlock = false; error = ''; done = '';
    showDialog(dialog);
  }
  const personName = $derived(target?.person ? target.person.displayName || target.person.email : '');

  async function send(e: SubmitEvent) {
    e.preventDefault();
    if (!target) return;
    if (busy) return;
    busy = true; error = '';
    try {
      if (!reported) await api.post('/reports', { kind: target.kind, id: target.id, reason, details: details || null });
      reported = true;
      if (alsoBlock && target.person) { await api.post('/blocks', { userId: target.person.id }); onblocked?.(); }
      done = alsoBlock ? t('report.thanksBlocked', { name: personName }) : t('report.thanks');
    } catch (err) {
      const reason = err instanceof Error ? err.message : t('report.couldNotSend');
      error = reported ? t('report.blockFailed', { reason }) : reason;
    }
    finally { busy = false; }
  }
</script>

<dialog oncancel={(e) => { if (!discard()) e.preventDefault(); }} bind:this={dialog} aria-labelledby={headingId}>
  <div class="spread">
    <h2 tabindex="-1" id={headingId}>{t('report.title', { what: target?.label ?? '' })}</h2>
    <button type="button" class="icon" aria-label={t('common.close')} onclick={() => { if (discard()) dialog.close(); }}>✕</button>
  </div>
  {#if done}
    <p role="status">{done}</p>
    <p class="small muted">{t('report.ifSomeoneDangerRight')}</p>
    <div class="row"><button class="primary" onclick={() => { if (discard()) dialog.close(); }}>{t('common.close')}</button></div>
  {:else}
    <form onsubmit={send}>
      <p class="small muted">{t('report.reportsGoServersAdmins')}</p>
      <fieldset disabled={busy || reported}>
        <legend class="small">{t('report.whatsWrong')}</legend>
        {#each REASONS as [v, l] (v)}<label class="opt"><input type="radio" name="reason" value={v} bind:group={reason} /> {l}</label>{/each}
      </fieldset>
      <label>{t('report.anythingAdminsShouldKnow')} <textarea disabled={busy || reported} bind:value={details} rows="3" maxlength="2000"></textarea></label>
      {#if target?.person}
        <label class="opt"><input disabled={busy || reported} type="checkbox" bind:checked={alsoBlock} /> {t('report.alsoBlock', { name: personName })}</label>
      {/if}
      {#if error}<p class="error small" role="alert">{error}</p>{/if}
      <div class="row">
        <button type="button" onclick={() => { if (discard()) dialog.close(); }}>{t('common.cancel')}</button>
        <button class="primary" disabled={busy}>{reported ? t('common.retry') : t('report.sendReport')}</button>
      </div>
    </form>
  {/if}
</dialog>

<style>
  dialog { border: 1px solid var(--border); border-radius: var(--radius); padding: 20px; width: min(520px, calc(100vw - 24px)); background: var(--surface-1); color: var(--text-primary); }
  dialog::backdrop { background: rgba(0, 0, 0, 0.45); }
  h2 { margin: 0; font-size: 1.1rem; }
  form { display: grid; gap: 12px; margin-top: 8px; }
  fieldset { border: 0; padding: 0; margin: 0; display: grid; gap: 6px; }
  legend { margin-bottom: 4px; }
  .opt { display: flex; gap: 8px; align-items: flex-start; font-size: 0.9rem; color: var(--text-primary); }
  .opt input { margin-top: 3px; }
  .row { display: flex; gap: 8px; justify-content: flex-end; }
  .icon { border: 0; background: none; font-size: 1.1rem; cursor: pointer; color: var(--text-secondary); }
</style>
