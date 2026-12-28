<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Who an announcement or task is for: any mix of the coach's groups and members, picked from a
     searchable list. Shows how many people that reaches. -->
<script lang="ts">
  import { focusOnOpen } from '../lib/focus';
  import { trapFocus } from '../lib/dialog';
  import { num } from '../lib/format';
  import { t } from '../lib/i18n.svelte';
  import type { PersonRef } from '../lib/session.svelte';
  import type { Group } from '../lib/tasks';

  let { members, groups, memberIds = $bindable([]), groupIds = $bindable([]), label = t('audience.for'), errorId }: {
    members: PersonRef[]; groups: Group[]; memberIds?: string[]; groupIds?: string[]; label?: string; errorId?: string;
  } = $props();

  const labelId = $props.id();
  let open = $state(false);
  let q = $state('');
  let trigger: HTMLButtonElement;
  function close() {
    open = false;
    trigger.focus();
  }
  let root: HTMLDivElement;
  const name = (m: PersonRef) => m.displayName || m.email;
  const match = (s: string) => s.toLowerCase().includes(q.trim().toLowerCase());
  const shownGroups = $derived(groups.filter((g) => match(g.name)));
  const shownMembers = $derived(members.filter((m) => match(`${m.displayName} ${m.email}`)));

  const reach = $derived(new Set([...memberIds, ...groups.filter((g) => groupIds.includes(g.id)).flatMap((g) => g.members.map((m) => m.id))]).size);
  const chips = $derived([
    ...groups.filter((g) => groupIds.includes(g.id)).map((g) => ({ kind: 'g' as const, id: g.id, text: g.name, sub: num(g.members.length) })),
    ...members.filter((m) => memberIds.includes(m.id)).map((m) => ({ kind: 'm' as const, id: m.id, text: name(m), sub: '' })),
  ]);

  const toggle = (list: string[], id: string) => (list.includes(id) ? list.filter((x) => x !== id) : [...list, id]);
  const allMembers = $derived(members.length > 0 && members.every((m) => memberIds.includes(m.id)));
  function everyone(on: boolean) { memberIds = on ? members.map((m) => m.id) : []; }

  function onWindowClick(e: MouseEvent) {
    if (!open || root.contains(e.target as Node)) return;
    if (document.activeElement === document.body) close();
    else open = false;
  }
</script>

<svelte:window onclick={onWindowClick} onkeydown={(e) => open && e.key === 'Escape' && root.contains(document.activeElement) && close()} />

<div class="picker" bind:this={root}>
  <span class="lbl" id={labelId}>{label}</span>
  <div class="field" class:empty={!chips.length}>
    {#each chips as c (c.kind + c.id)}
      <span class="chip" class:group={c.kind === 'g'}>
        {#if c.kind === 'g'}<span aria-hidden="true">👥</span>{/if}
        {c.text}{#if c.sub}<span class="sub">{c.sub}</span>{/if}
        <button type="button" aria-label={t('audience.remove', { name: c.text })} onclick={() => (c.kind === 'g' ? (groupIds = groupIds.filter((x) => x !== c.id)) : (memberIds = memberIds.filter((x) => x !== c.id)))}>×</button>
      </span>
    {/each}
    <button type="button" class="add" bind:this={trigger} id={labelId + '-add'} aria-labelledby={`${labelId} ${labelId}-add`} aria-haspopup="dialog" aria-describedby={errorId} aria-expanded={open} onclick={() => (open = !open)}>{chips.length ? t('audience.add') : t('audience.choose')}</button>
  </div>
  {#if chips.length}<span class="small muted reach">{t('audience.reaches', { count: reach })}</span>{/if}

  {#if open}
    <div class="pop" role="dialog" use:trapFocus aria-label={t('audience.chooseWho')}>
      <input type="search" bind:value={q} placeholder={t('audience.searchGroupsMembers')} aria-label={t('audience.searchGroupsMembers')} use:focusOnOpen
        onkeydown={(e) => { if (e.key === 'Enter' && !e.isComposing) e.preventDefault(); }} />
      <div class="lists">
        {#if shownGroups.length}
          <div class="head small">{t('audience.groups')}</div>
          {#each shownGroups as g (g.id)}
            <label class="opt"><input type="checkbox" checked={groupIds.includes(g.id)} onchange={() => (groupIds = toggle(groupIds, g.id))} />
              <span>{g.name} <span class="small muted">{t('common.members', { count: g.members.length })}</span></span></label>
          {/each}
        {/if}
        <div class="head small spread">
          <span>{t('audience.members')}</span>
          {#if !q.trim() && members.length > 1}<label class="all"><input type="checkbox" checked={allMembers} onchange={(e) => everyone(e.currentTarget.checked)} /> {t('audience.all')}</label>{/if}
        </div>
        {#each shownMembers as m (m.id)}
          <label class="opt"><input type="checkbox" checked={memberIds.includes(m.id)} onchange={() => (memberIds = toggle(memberIds, m.id))} />
            <span>{name(m)}{#if m.displayName && m.displayName !== m.email}<span class="small muted"> · {m.email}</span>{/if}</span></label>
        {:else}<p class="small muted">{t('audience.noMembersMatch')}</p>{/each}
      </div>
      <div class="done"><button type="button" class="small-btn" onclick={close}>{t('audience.done')}</button></div>
    </div>
  {/if}
</div>

<style>
  .picker { position: relative; display: grid; gap: 4px; }
  .lbl { font-size: 0.85rem; color: var(--text-secondary); }
  .field { display: flex; flex-wrap: wrap; gap: 6px; align-items: center; border: 1px solid var(--border); border-radius: 8px; padding: 5px 6px; background: var(--surface-1); min-height: 38px; }
  .chip { display: inline-flex; gap: 4px; align-items: center; background: var(--surface-2); border-radius: 999px; padding: 2px 4px 2px 10px; font-size: 0.85rem; }
  .chip .sub { font-size: 0.7rem; color: var(--text-secondary); margin-left: 2px; }
  .chip button { border: 0; background: none; padding: 0 6px; font-size: 1rem; line-height: 1; color: var(--text-secondary); cursor: pointer; }
  .add { border: 0; background: none; color: var(--accent-text); padding: 2px 6px; cursor: pointer; font-size: 0.9rem; }
  .field.empty .add { color: var(--text-secondary); }
  .reach { justify-self: start; }
  .pop { position: absolute; z-index: 20; top: 100%; left: 0; margin-top: 4px; width: min(420px, 100%); min-width: 0; background: var(--surface-1); border: 1px solid var(--border); border-radius: 8px; box-shadow: 0 8px 24px rgba(0, 0, 0, 0.18); padding: 8px; display: grid; gap: 6px; }
  .lists { max-height: 300px; overflow-y: auto; display: grid; gap: 2px; }
  .head { color: var(--text-secondary); font-weight: 600; text-transform: uppercase; letter-spacing: 0.04em; margin-top: 6px; }
  .opt { display: flex; gap: 8px; align-items: center; font-size: 0.9rem; color: var(--text-primary); padding: 2px 0; }
  .all { display: flex; gap: 4px; align-items: center; text-transform: none; letter-spacing: 0; font-weight: 400; }
  .done { display: flex; justify-content: flex-end; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
</style>
