<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Plain-language feedback on heart rate (age-aware). Each item has an icon and a label, not colour alone. -->
<script lang="ts">
  import { api } from '../lib/api';
  import { session } from '../lib/session.svelte';

  interface Insight { key: string; level: 'GOOD' | 'INFO' | 'WATCH' | 'SEE_DOCTOR'; title: string; text: string }
  let insights = $state<Insight[] | null>(null);
  api.get<Insight[]>('/hr/insights').then((i) => (insights = i)).catch(() => (insights = []));

  const LEVEL = {
    GOOD: { icon: '✓', label: 'Good', color: 'var(--good-text)', bg: 'var(--good-text)', ink: 'var(--surface-1)' },
    INFO: { icon: 'i', label: 'Info', color: 'var(--text-secondary)', bg: 'var(--text-secondary)', ink: 'var(--surface-1)' },
    WATCH: { icon: '!', label: 'Keep an eye on', color: 'var(--warning-text)', bg: 'var(--status-warning)', ink: '#1a1a1a' },
    SEE_DOCTOR: { icon: '!', label: 'Check with a doctor', color: 'var(--danger)', bg: 'var(--danger)', ink: 'var(--surface-1)' },
  };
  const order = { SEE_DOCTOR: 0, WATCH: 1, GOOD: 2, INFO: 3 };
  const sorted = $derived([...(insights ?? [])].sort((a, b) => order[a.level] - order[b.level]));
</script>

{#if insights?.length}
  <section class="card" aria-labelledby="hri-h">
    <h2 id="hri-h">{session.viewing ? `About ${session.viewing.displayName || session.viewing.email}'s heart rate` : 'About your heart rate'}</h2>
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
    <p class="small muted">General wellness guidance from your recent data, based on common reference ranges. It isn't medical advice and can't diagnose anything.</p>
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
