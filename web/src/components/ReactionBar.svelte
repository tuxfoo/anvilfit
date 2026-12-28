<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Quick reactions on an entry or comment: existing ones as toggles, plus a picker. -->
<script lang="ts">
  import { reactionPicker } from '../lib/focus';
  import { num } from '../lib/format';
  import { t } from '../lib/i18n.svelte';
  import { api, forMember } from '../lib/api';
  import type { PersonRef } from '../lib/session.svelte';

  export interface ReactionCount { emoji: string; count: number; mine: boolean; who: PersonRef[] }
  const ALLOWED = ['👍', '💪', '🔥', '👏', '❤️'];

  let { targetId, reactions = [], small = false, memberId }: { targetId: string; reactions?: ReactionCount[]; small?: boolean; memberId?: string } = $props();
  let current = $state<ReactionCount[]>([]);
  $effect(() => { current = reactions; });
  let trigger: HTMLButtonElement;
  let picking = $state(false);
  let error = $state('');
  let busy = $state(false);

  async function toggle(emoji: string) {
    if (picking) trigger.focus();
    picking = false;
    if (busy) return;
    busy = true; error = '';
    const on = !current.find((r) => r.emoji === emoji)?.mine;
    try { current = await api.put<ReactionCount[]>(memberId ? `/reactions?member=${encodeURIComponent(memberId)}` : forMember('/reactions'), { targetId, emoji, on }); }
    catch (e) { error = e instanceof Error ? e.message : t('common.couldNotSave'); }
    finally { busy = false; }
  }
  const names = (r: ReactionCount) => r.who.map((p) => p.displayName || p.email).join(', ');
</script>

{#if error}<span class="error" role="alert">{error}</span>{/if}

<div class="bar" class:small>
  {#each current as r (r.emoji)}
    <button type="button" class="chip" class:mine={r.mine} aria-pressed={r.mine} title={names(r)} onclick={() => toggle(r.emoji)}
      aria-label={t(r.mine ? 'reactions.whoMine' : 'reactions.who', { emoji: r.emoji, count: r.count, names: names(r) })}>{r.emoji} {num(r.count)}</button>
  {/each}
  <span class="pick" use:reactionPicker>
    <button type="button" class="chip add" bind:this={trigger} aria-label={t('reactions.add')} aria-expanded={picking} onclick={() => (picking = !picking)}>+ 🙂</button>
    {#if picking}
      <span class="menu" role="group" aria-label={t('reactions.group')}>
        {#each ALLOWED as e}<button type="button" onclick={() => toggle(e)} aria-label={t('reactions.react', { emoji: e })}>{e}</button>{/each}
      </span>
    {/if}
  </span>
</div>

<style>
  .bar { display: flex; flex-wrap: wrap; gap: 4px; align-items: center; }
  .chip { border: 1px solid var(--border); background: var(--surface-1); border-radius: 999px; padding: 1px 8px; font-size: 0.85rem; cursor: pointer; color: var(--text-primary); line-height: 1.5; }
  .chip.mine { font-weight: 700; border-color: var(--accent-text); background: color-mix(in srgb, var(--accent) 12%, var(--surface-1)); }
  .small .chip { font-size: 0.75rem; padding: 0 6px; }
  .add { color: var(--text-secondary); }
  .pick { position: relative; }
  .menu { position: absolute; z-index: 5; bottom: calc(100% + 4px); left: 0; display: flex; gap: 2px; padding: 4px; background: var(--surface-1); border: 1px solid var(--border); border-radius: 999px; box-shadow: 0 4px 14px rgba(0,0,0,0.15); }
  .menu button { border: 0; background: none; font-size: 1.15rem; cursor: pointer; padding: 2px 4px; border-radius: 6px; }
  .menu button:hover, .menu button:focus-visible { background: var(--surface-2); }
</style>
