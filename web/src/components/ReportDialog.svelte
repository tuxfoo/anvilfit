<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Report a comment, message, announcement or person to this server's admins, and (for a person)
     block them. Use: bind:this, then .open({ kind, id, label, person }). -->
<script lang="ts">
  import { api } from '../lib/api';
  import type { PersonRef } from '../lib/session.svelte';

  type Kind = 'comment' | 'announcement' | 'chat' | 'user';
  let { onblocked }: { onblocked?: () => void } = $props();

  let dialog: HTMLDialogElement;
  let target = $state<{ kind: Kind; id: string; label: string; person?: PersonRef | null } | null>(null);
  let reason = $state('harassment');
  let details = $state('');
  let alsoBlock = $state(false);
  let busy = $state(false);
  let error = $state('');
  let done = $state('');

  const REASONS: [string, string][] = [
    ['harassment', 'Harassment or bullying'], ['inappropriate', 'Inappropriate or offensive'], ['spam', 'Spam or advertising'],
    ['self-harm', 'Someone may be at risk of harm'], ['other', 'Something else'],
  ];

  export function open(t: { kind: Kind; id: string; label: string; person?: PersonRef | null }) {
    target = t; reason = 'harassment'; details = ''; alsoBlock = false; error = ''; done = '';
    dialog.showModal();
  }
  const personName = $derived(target?.person ? target.person.displayName || target.person.email : '');

  async function send(e: SubmitEvent) {
    e.preventDefault();
    if (!target) return;
    busy = true; error = '';
    try {
      await api.post('/reports', { kind: target.kind, id: target.id, reason, details: details || null });
      if (alsoBlock && target.person) { await api.post('/blocks', { userId: target.person.id }); onblocked?.(); }
      done = `Thanks. The admins of this server will look at it${alsoBlock ? `, and you've blocked ${personName}` : ''}.`;
    } catch (err) { error = err instanceof Error ? err.message : 'Could not send the report'; }
    finally { busy = false; }
  }
</script>

<dialog bind:this={dialog} aria-labelledby="report-title">
  <div class="spread">
    <h2 id="report-title">Report {target?.label ?? ''}</h2>
    <button type="button" class="icon" aria-label="Close" onclick={() => dialog.close()}>✕</button>
  </div>
  {#if done}
    <p role="status">{done}</p>
    <p class="small muted">If someone is in danger right now, contact your local emergency services.</p>
    <div class="row"><button class="primary" onclick={() => dialog.close()}>Close</button></div>
  {:else}
    <form onsubmit={send}>
      <p class="small muted">Reports go to this server's admins (usually the gym), with a copy of what was written. The person isn't told who reported them.</p>
      <fieldset>
        <legend class="small">What's wrong?</legend>
        {#each REASONS as [v, l] (v)}<label class="opt"><input type="radio" name="reason" value={v} bind:group={reason} /> {l}</label>{/each}
      </fieldset>
      <label>Anything the admins should know (optional) <textarea bind:value={details} rows="3" maxlength="2000"></textarea></label>
      {#if target?.person}
        <label class="opt"><input type="checkbox" bind:checked={alsoBlock} /> Also block {personName}: you won't see their comments, messages or announcements, and you can't message each other</label>
      {/if}
      {#if error}<p class="error small" role="alert">{error}</p>{/if}
      <div class="row">
        <button type="button" onclick={() => dialog.close()}>Cancel</button>
        <button class="primary" disabled={busy}>Send report</button>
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
