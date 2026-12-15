<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Today: what the followed meal plan has for the day, next to what was eaten. Nothing without a plan. -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { num } from '../lib/format';
  import { MEALS } from '../lib/nutrition';
  import { dayName, type PlanDayView } from '../lib/mealplans';

  let { date, eatenKcal }: { date: string; eatenKcal: number } = $props();
  let plan = $state<PlanDayView | null>(null);
  $effect(() => {
    let live = true; // a late answer for another day, or a page already gone, is dropped
    plan = null;
    api.get<PlanDayView | undefined>(`/meal-plans/day?date=${date}`).then((p) => { if (live) plan = p ?? null; }).catch(() => {});
    return () => { live = false; };
  });
  const mealLabel = (m: string) => MEALS.find((x) => x.meal === m)?.label ?? m;
</script>

{#if plan}
  <section class="card plan" aria-labelledby="plan-today">
    <div class="spread">
      <h2 id="plan-today">{t('mealPlans.todayTitle')}</h2>
      <a class="small" href="#/meal-plans">{plan.name}</a>
    </div>
    {#if plan.days > 1}<p class="small muted">{dayName(plan.weekdays, plan.dayIndex)}</p>{/if}
    {#each plan.day.meals as m}
      <p class="meal"><strong>{mealLabel(m.meal)}:</strong> {m.items.map((f) => (f.amount ? `${f.name} (${f.amount})` : f.name)).join(', ')}</p>
    {:else}
      <p class="small muted">{t('mealPlans.noMeals')}</p>
    {/each}
    {#if plan.day.note}<p class="small muted">{plan.day.note}</p>{/if}
    {#if plan.totals.kcal}
      <div class="meter" role="meter" aria-valuemin="0" aria-valuemax={plan.totals.kcal} aria-valuenow={Math.min(eatenKcal, plan.totals.kcal)} aria-label={t('mealPlans.plannedVsEaten', { planned: num(plan.totals.kcal), eaten: num(eatenKcal) })}>
        <div style:width={`${Math.min(100, (eatenKcal / plan.totals.kcal) * 100)}%`}></div>
      </div>
      <p class="small">{t('mealPlans.plannedVsEaten', { planned: num(plan.totals.kcal), eaten: num(eatenKcal) })}</p>
    {/if}
    <a class="small" href={`#/log?date=${date}`}>{t('mealPlans.logFromPlan')}</a>
  </section>
{/if}

<style>
  .plan { display: grid; gap: 6px; }
  .plan h2 { margin: 0; }
  .plan p { margin: 0; }
  .meal { font-size: 0.92rem; }
  .meter { height: 6px; border-radius: 3px; background: var(--surface-2); overflow: hidden; }
  .meter div { height: 100%; background: var(--accent); border-radius: 3px; }
</style>
