<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Finds a library exercise by name and hands it to `onpick`. Optionally only what the reader's
     equipment allows. -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { session } from '../lib/session.svelte';
  import { equipmentLabel, muscleLabel, type ExercisePage, type ExerciseSummary } from '../lib/exercises';

  let { onpick }: { onpick: (e: ExerciseSummary) => void } = $props();

  let q = $state('');
  let doable = $state(false);
  let results = $state<ExerciseSummary[]>([]);
  let searched = $state(false);
  const errorId = $props.id();
  let error = $state('');
  let seq = 0;
  let attempt = $state(0);
  const hasEquipment = $derived(!!session.settings?.equipment?.length);

  let timer: ReturnType<typeof setTimeout> | undefined;
  $effect(() => {
    void attempt;
    const text = q.trim();
    const only = doable;
    error = ''; results = []; searched = false;
    clearTimeout(timer);
    if (!text) { results = []; searched = false; return; }
    timer = setTimeout(async () => {
      const mine = ++seq;
      const p = new URLSearchParams({ q: text, limit: '8' });
      if (only) p.set('doable', 'true');
      try {
        const page = await api.get<ExercisePage>(`/exercises?${p}`);
        if (mine === seq) { results = page.items; searched = true; }
      } catch (e) { if (mine === seq) error = e instanceof Error ? e.message : t('exercises.couldNotLoad'); }
    }, 200);
    return () => { ++seq; clearTimeout(timer); };
  });

  let search: HTMLInputElement;
  function pick(e: ExerciseSummary) { search.focus(); onpick(e); q = ''; results = []; searched = false; }
  const line = (e: ExerciseSummary) =>
    [e.primaryMuscles.map(muscleLabel).join(', '), e.equipment.length ? e.equipment.map(equipmentLabel).join(', ') : t('exercises.bodyweight')].filter(Boolean).join(' · ');
</script>

{#if error}<p class="error" id={errorId} role="alert">{error} <button type="button" onclick={() => attempt++}>{t('common.retry')}</button></p>{/if}

<div class="picker">
  <div class="row">
    <input aria-describedby={error ? errorId : undefined} type="search" bind:this={search} bind:value={q} maxlength="100" placeholder={t('workouts.findExercise')} aria-label={t('workouts.findExercise')} />
    {#if hasEquipment}<label class="small"><input type="checkbox" bind:checked={doable} />{t('exercises.doable')}</label>{/if}
  </div>
  {#if results.length}
    <ul class="results" aria-label={t('workouts.findExercise')}>
      {#each results as e (e.id)}
        <li><button type="button" onclick={() => pick(e)}><strong>{e.name}</strong> <span class="small muted">{line(e)}</span></button></li>
      {/each}
    </ul>
  {:else if searched}
    <p class="small muted">{t('exercises.none')}</p>
  {/if}
</div>

<style>
  .picker { display: grid; gap: 6px; }
  .picker input[type='search'] { flex: 1 1 220px; min-width: 0; }
  .picker label { display: inline-flex; gap: 4px; align-items: center; }
  .results { list-style: none; margin: 0; padding: 0; border: 1px solid var(--border); border-radius: 8px; overflow: hidden; }
  .results li + li { border-top: 1px solid var(--border); }
  .results button { all: unset; min-height: var(--target); box-sizing: border-box; display: block; width: 100%; padding: 7px 10px; cursor: pointer; }
  .results button:focus-visible { outline: 2px solid var(--focus); outline-offset: -3px; }
  .results button:hover, .results button:focus-visible { background: var(--surface-2); }
</style>
