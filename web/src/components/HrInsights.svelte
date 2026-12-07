<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Plain-language feedback on heart rate (age-aware). Each item has an icon and a label, not colour alone. -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { session } from '../lib/session.svelte';

  interface Insight { key: string; level: 'GOOD' | 'INFO' | 'WATCH' | 'SEE_DOCTOR'; title: string; text: string }
  let insights = $state<Insight[] | null>(null);
  api.get<Insight[]>('/hr/insights').then((i) => (insights = i)).catch(() => (insights = []));

  const LEVEL = {
    GOOD: { icon: '✓', get label() { return t('heart.insights.GOOD'); }, color: 'var(--good-text)', bg: 'var(--good-text)', ink: 'var(--surface-1)' },
    INFO: { icon: 'i', get label() { return t('heart.insights.INFO'); }, color: 'var(--text-secondary)', bg: 'var(--text-secondary)', ink: 'var(--surface-1)' },
    WATCH: { icon: '!', get label() { return t('heart.insights.WATCH'); }, color: 'var(--warning-text)', bg: 'var(--status-warning)', ink: '#1a1a1a' },
    SEE_DOCTOR: { icon: '!', get label() { return t('heart.insights.SEE_DOCTOR'); }, color: 'var(--danger)', bg: 'var(--danger)', ink: 'var(--surface-1)' },
  };
  const order = { SEE_DOCTOR: 0, WATCH: 1, GOOD: 2, INFO: 3 };
  const sorted = $derived([...(insights ?? [])].sort((a, b) => order[a.level] - order[b.level]));
</script>

{#if insights?.length}
  <section class="card" aria-labelledby="hri-h">
    <h2 id="hri-h">{session.viewing ? t('heart.insights.titleOf', { name: session.viewing.displayName || session.viewing.email }) : t('heart.insights.title')}</h2>
    <ul>
      {#each sorted as i (i.key)}
        <li>
          <span class="icon" style:background={LEVEL[i.level].bg} style:color={LEVEL[i.level].ink} aria-hidden="true">{LEVEL[i.level].icon}</span>
          <div>
            <strong>{i.title}</strong> <span class="lvl small" style:color={LEVEL[i.level].color}>{LEVEL[i.level].label}</span>
            <p class="small">{i.text}</p>
          </div>
        </li>
      {/each}
    </ul>
    <p class="small muted">{t('heart.generalWellnessGuidanceFrom')}</p>
  </section>
{/if}

<style>
  section { margin: 16px 0; }
  ul { list-style: none; padding: 0; margin: 0 0 8px; display: grid; gap: 12px; }
  li { display: grid; grid-template-columns: 24px 1fr; gap: 10px; align-items: start; }
  .icon { width: 22px; height: 22px; border-radius: 50%; font-weight: 700; font-size: 0.8rem; display: grid; place-items: center; margin-top: 1px; }
  .lvl { font-weight: 600; margin-left: 4px; }
  p { margin: 2px 0 0; color: var(--text-secondary); }
</style>
