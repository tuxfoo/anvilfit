<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- One day's food, grouped by meal, with macros per entry, per meal and for the day. -->
<script lang="ts">
  import { focusOverflow } from '../lib/focus';
  import { intlLocale, t } from '../lib/i18n.svelte';
  import { num, originLabel } from '../lib/format';
  import { renderMarkdown } from '../lib/markdown';
  import Photo from './Photo.svelte';
  import CommentBadge from './CommentBadge.svelte';
  import type { ThreadCount } from '../lib/comments';
  import { nutrientUnit, amount, energySplit, goalsFrom, mainNutrients, moreByGroup, nutrientName, payloadOf, shortLabel, totals, type Meal } from '../lib/nutrition';
  import { ORIGIN_ANVILFIT, type MacroTargets, type SyncRecord } from '../lib/types';
  import { diaryMeals, loggedFoodSearch } from '../lib/diary';
  import { totalsOf, type PlanDayView, type PlannedFood } from '../lib/mealplans';

  let { entries, tz, targetKcal, macroTargets = null, onopen, onadd, counts = {}, plan = null, onlog }: {
    entries: SyncRecord[]; tz: string; targetKcal: number | null; macroTargets?: MacroTargets | null; counts?: Record<string, ThreadCount>;
    onopen: (r: SyncRecord) => void; onadd: (meal: Meal) => void;
    /** What the followed meal plan has for the day: shown in each meal, with a button to log each food. */
    plan?: PlanDayView | null; onlog?: (food: PlannedFood, meal: Meal) => void;
  } = $props();
  const plannedFor = (meal: Meal) => plan?.day.meals.filter((m) => m.meal === meal) ?? [];
  /** "(60 g) · 225 kcal" */
  const plannedDetail = (f: PlannedFood) => [f.amount ? `(${f.amount})` : '', f.kcal != null ? t('food.kcalValue', { value: num(f.kcal) }) : ''].filter(Boolean).join(' · ');
  const groups = $derived(diaryMeals(entries, tz));
  const columns = $derived(mainNutrients());
  // Match the card's content width, including when the sidebar changes size.
  let sizes = $state<Partial<Record<Meal, DOMRectReadOnly>>>({});
  const day = $derived(totals(entries));
  const split = $derived(energySplit(day));
  const remaining = $derived(targetKcal != null ? targetKcal - day.kcal : null);
  const g = (v: unknown) => (v == null ? '—' : num(v as number, 1));

  const goals = $derived(goalsFrom(macroTargets));
  const goalFor = (key: string) => goals[key] ?? null;
  const groupsMore = $derived(moreByGroup());
  /** Beyond the main five: every nutrient with a goal or limit gets its own tile. */
  const extraTiles = $derived(groupsMore.flatMap((gr) => gr.items).filter((n) => goals[n.key]));
  const otherKeys = $derived(Object.keys(day).filter((k) => k.startsWith('other.')));
  let showAll = $state(false);
  const pctOf = (key: string) =>
    split ? { proteinG: split.protein, carbsG: split.carbs, fatG: split.fat }[key] ?? null : null;
  const clock = $derived(new Intl.DateTimeFormat(intlLocale(), { hour: 'numeric', minute: '2-digit', timeZone: tz }));
  const when = (r: SyncRecord) => (payloadOf(r).timeUnknown ? t('food.noTime') : clock.format(new Date(r.startTime)));
</script>

<section class="card summary" aria-label={t('food.dayTotals')}>
  <div class="kcal">
    <div class="small muted">{t('food.eaten')}</div>
    <div class="big">{num(day.kcal)} <span class="unit">{t('food.kcal')}</span></div>
    {#if plan?.totals.kcal}<div class="small muted">{t('food.diary.planned', { kcal: num(plan.totals.kcal) })}</div>{/if}
    {#if targetKcal != null && remaining != null}
      <div class="small" class:over={remaining < 0}>
        {remaining >= 0 ? t('food.diary.leftOf', { left: num(remaining), target: num(targetKcal) }) : t('food.diary.overOf', { over: num(-remaining), target: num(targetKcal) })}
      </div>
    {/if}
  </div>
  {#each [...columns, ...extraTiles] as n}
    {@const goal = goalFor(n.key)}
    {@const pct = pctOf(n.key)}
    <div>
      <div class="small muted">{shortLabel(n)}</div>
      <div class="mid">{amount(day[n.key] ?? 0)} <span class="unit">{nutrientUnit(n.unit)}</span></div>
      {#if goal}
        {@const ratio = goal.value > 0 ? (day[n.key] ?? 0) / goal.value : 0}
        <div class="meter" role="img" aria-label={t(goal.limit ? 'food.diary.meterLimit' : 'food.diary.meter', { name: nutrientName(n), value: num(day[n.key], 0), goal: num(goal.value), unit: nutrientUnit(n.unit) })}>
          <div class:over={goal.limit && ratio > 1} style:width={`${Math.min(100, ratio * 100)}%`}></div>
        </div>
      {/if}
      {#if goal}
        <div class="small" class:muted={!(goal.limit && (day[n.key] ?? 0) > goal.value)} class:over={goal.limit && (day[n.key] ?? 0) > goal.value}>
          {goal.limit ? ((day[n.key] ?? 0) > goal.value ? t('food.diary.overLimit', { value: num(goal.value) }) : t('food.diary.limit', { value: num(goal.value) })) : t('food.diary.goal', { value: num(goal.value) })}
        </div>
      {/if}
      {#if pct != null}<div class="small muted">{t('food.diary.pctEnergy', { pct: num(pct) })}</div>{/if}
    </div>
  {/each}
  <div class="all">
    <button class="link small" aria-expanded={showAll} onclick={() => (showAll = !showAll)}>
      {showAll ? t('food.diary.hideAll') : t('food.diary.showAll')}
    </button>
    {#if showAll}
      {#each groupsMore as gr}
        <h3>{gr.label}</h3>
        <dl>
          {#each gr.items as n}
            {@const goal = goalFor(n.key)}
            {@const over = goal?.limit && (day[n.key] ?? 0) > goal.value}
            <div>
              <dt>{nutrientName(n)}</dt>
              <dd class:over>{day[n.key] != null ? t('units.value', { value: amount(day[n.key]), unit: nutrientUnit(n.unit) }) : '—'}{#if goal}<span class="muted">{' / '}{goal.limit ? t(over ? 'food.diary.overLimit' : 'food.diary.max', { value: amount(goal.value) }) : amount(goal.value)}</span>{/if}</dd>
            </div>
          {/each}
        </dl>
      {/each}
      {#if otherKeys.length}
        <h3>{t('food.otherValuesFromSource2')}</h3>
        <dl>{#each otherKeys as k}<div><dt>{k.slice(6)}</dt><dd>{amount(day[k])}</dd></div>{/each}</dl>
      {/if}
      <p class="small muted">{t('food.meansNoEntryToday')}</p>
    {/if}
  </div>
</section>

{#each groups as m (m.meal)}
  {@const planned = plannedFor(m.meal)}
  {@const eaten = planned.length ? loggedFoodSearch(m.items) : null}
  {@const width = sizes[m.meal]?.width}
  {@const plannedKcal = totalsOf(planned.flatMap((p) => p.items)).kcal}
  <section class="card meal" class:unmeasured={width == null} bind:contentRect={sizes[m.meal]} aria-labelledby={`meal-${m.meal}`}>
    <div class="spread">
      <h2 id={`meal-${m.meal}`}>{m.label} <span class="muted kcal-sum">{plannedKcal ? t('food.diary.kcalOfPlanned', { kcal: num(m.total.kcal), planned: num(plannedKcal) }) : t('food.kcalValue', { value: num(m.total.kcal) })}</span></h2>
      <button class="writes" onclick={() => onadd(m.meal)} aria-label={t('food.diary.addTo', { meal: m.label })}>{t('food.add')}</button>
    </div>
    {#each planned as pm (pm)}
      <div class="planned">
        <span class="small muted label">{t('mealPlans.planned')}</span>
        <ul>
          {#each pm.items as f (f)}
            {@const done = eaten?.(f.name)}
            <li class:done>
              <span>{f.name}{' '}<span class="muted">{plannedDetail(f)}</span></span>
              {#if done}<span class="small muted">✓ {t('mealPlans.logged')}</span>
              {:else if onlog}<button class="small-btn writes" onclick={() => onlog(f, m.meal)} aria-label={t('mealPlans.logItLabel', { name: f.name })}>{t('mealPlans.logIt')}</button>{/if}
            </li>
          {/each}
        </ul>
        {#if pm.note}<p class="small muted">{pm.note}</p>{/if}
      </div>
    {/each}
    {#if !m.items.length}
      <p class="small muted">{t('food.nothingLogged')}</p>
    {:else if width == null || width > 460}
      <div use:focusOverflow class="table-wrap">
        <table>
          <thead>
            <tr>
              <th scope="col">{t('food.food')}</th>
              <th scope="col" class="num">{t('food.kcal')}</th>
              {#each columns as n}<th scope="col" class="num" class:extra={n.key === 'fiberG' || n.key === 'sugarG'}>{shortLabel(n)} ({nutrientUnit(n.unit)})</th>{/each}
            </tr>
          </thead>
          <tbody>
            {#each m.items as r (r.id)}
              {@const p = payloadOf(r)}
              <tr>
                <td>
                  <div class="food">
                    {#if p.photos?.length}
                      <button class="pic" onclick={() => onopen(r)} aria-label={p.name || t('food.diary.food')}><Photo id={p.photos[0]} thumb alt="" size={40} /></button>
                    {/if}
                    <div>
                      <button class="entry" onclick={() => onopen(r)}>{p.name ?? t('food.diary.food')}</button><CommentBadge count={counts[r.id]} />
                      <div class="small muted">
                        {when(r)} · {r.provenance.origin === ORIGIN_ANVILFIT ? 'AnvilFit' : originLabel(r.provenance.origin)}{r.userEdited ? t('food.diary.edited') : ''}{p.photos?.length ? t('food.diary.photos', { count: p.photos.length }) : ''}
                      </div>
                      {#if p.note}<div class="small note">{@html renderMarkdown(p.note)}</div>{/if}
                    </div>
                  </div>
                </td>
                <td class="num strong">{num(p.kcal)}</td>
                {#each columns as n}<td class="num" class:extra={n.key === 'fiberG' || n.key === 'sugarG'}>{g(p[n.key])}</td>{/each}
              </tr>
            {/each}
          </tbody>
          {#if m.items.length > 1}
            <tfoot>
              <tr>
                <th scope="row">{t('food.total')}</th>
                <td class="num strong">{num(m.total.kcal)}</td>
                {#each columns as n}<td class="num" class:extra={n.key === 'fiberG' || n.key === 'sugarG'}>{num(m.total[n.key], 1)}</td>{/each}
              </tr>
            </tfoot>
          {/if}
        </table>
      </div>
    {/if}
    {#if m.items.length && (width == null || width <= 460)}
      <!-- Narrow screens: one stacked row per entry instead of the table. -->
      <ul class="compact">
        {#each m.items as r (r.id)}
          {@const p = payloadOf(r)}
          <li>
            <div class="spread nowrap">
              <span class="food">
                {#if p.photos?.length}<Photo id={p.photos[0]} thumb alt="" size={32} />{/if}
                <button class="entry" onclick={() => onopen(r)}>{p.name ?? t('food.diary.food')}</button><CommentBadge count={counts[r.id]} />
              </span>
              <span class="strong num">{t('food.kcalValue', { value: num(p.kcal) })}</span>
            </div>
            <div class="small muted">
              {t('food.macroSummary', { protein: g(p.proteinG), carbs: g(p.carbsG), fat: g(p.fatG) })} · {when(r)}
            </div>
          </li>
        {/each}
        {#if m.items.length > 1}
          <li class="spread nowrap strong"><span>{t('food.total')}</span><span class="num">{t('food.kcalValue', { value: num(m.total.kcal) })}</span></li>
          <li class="small muted total-macros">{t('food.macroSummary', { protein: g(m.total.proteinG), carbs: g(m.total.carbsG), fat: g(m.total.fatG) })}</li>
        {/if}
      </ul>
    {/if}
  </section>
{/each}

<style>
  .summary { display: grid; gap: 16px; grid-template-columns: repeat(auto-fit, minmax(min(100%, 110px), 1fr)); margin-bottom: 12px; }
  .big { font-size: 1.6rem; font-weight: 700; font-variant-numeric: tabular-nums; }
  .mid { font-size: 1.2rem; font-weight: 600; font-variant-numeric: tabular-nums; }
  .unit { font-size: 0.8rem; font-weight: 400; color: var(--text-secondary); }
  .over { color: var(--danger); font-weight: 600; }
  .all { grid-column: 1 / -1; }
  .all h3 { font-size: 0.8rem; margin: 14px 0 4px; color: var(--text-secondary); text-transform: uppercase; letter-spacing: 0.04em; }
  .all dd.over { color: var(--danger); font-weight: 600; }
  .all dl { display: grid; gap: 8px 16px; grid-template-columns: repeat(auto-fill, minmax(min(100%, 150px), 1fr)); margin: 8px 0 0; }
  .all dl div { display: grid; gap: 2px; }
  .all dt { font-size: 0.8rem; color: var(--text-secondary); }
  .all dd { margin: 0; font-variant-numeric: tabular-nums; }
  .link { border: 0; background: none; color: var(--accent-text); padding: 0; }
  .meter { height: 6px; border-radius: 3px; background: var(--surface-2); margin: 4px 0; overflow: hidden; max-width: 160px; }
  .meter div { height: 100%; background: var(--accent); border-radius: 3px; }
  .meter div.over { background: var(--danger); }
  .meal { margin-bottom: 12px; container-type: inline-size; }
  .planned { margin-top: 8px; padding: 8px 10px; border: 1px dashed var(--border); border-radius: 8px; }
  .planned .label { text-transform: uppercase; letter-spacing: 0.04em; font-size: 0.72rem; }
  .planned ul { list-style: none; margin: 4px 0 0; padding: 0; display: grid; gap: 4px; }
  .planned li { display: flex; justify-content: space-between; gap: 8px; align-items: center; font-size: 0.9rem; }
  .planned li.done > span:first-child { color: var(--text-secondary); }
  .planned p { margin: 4px 0 0; }
  .small-btn { padding: 2px 10px; font-size: 0.8rem; }
  .meal h2 { margin: 0; font-size: 1.05rem; }
  .kcal-sum { font-weight: 400; font-size: 0.9rem; margin-left: 6px; }
  .table-wrap { margin-top: 8px; overflow-x: auto; }
  table { width: 100%; border-collapse: collapse; font-size: 0.9rem; }
  th, td { padding: 8px 6px; border-top: 1px solid var(--border); text-align: left; vertical-align: top; }
  thead th { border-top: 0; font-size: 0.75rem; font-weight: 500; color: var(--text-secondary); white-space: nowrap; }
  tfoot th, tfoot td { font-weight: 600; }
  .num { text-align: right; font-variant-numeric: tabular-nums; white-space: nowrap; }
  .strong { font-weight: 600; }
  .entry { border: 0; background: none; padding: 0; color: var(--text-primary); font: inherit; font-weight: 500; text-align: left; cursor: pointer; }
  .food { display: flex; gap: 10px; align-items: center; min-width: 0; }
  .pic { border: 0; padding: 0; background: none; cursor: pointer; flex-shrink: 0; }
  .note { color: var(--text-secondary); display: -webkit-box; -webkit-line-clamp: 2; line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; max-width: 46ch; }
  .note :global(p), .note :global(ul), .note :global(ol) { margin: 0; }
  .note :global(ul), .note :global(ol) { padding-left: 18px; }
  .entry:hover { color: var(--accent-text); text-decoration: underline; }
  .compact { display: block; list-style: none; margin: 8px 0 0; padding: 0; }
  .compact li { border-top: 1px solid var(--border); padding: 8px 0; display: grid; gap: 2px; }
  .compact li.spread { display: flex; }
  .compact li.total-macros { border-top: 0; padding-top: 0; }
  .nowrap { flex-wrap: nowrap; align-items: baseline; }
  /* Medium cards: drop fibre and sugar. Narrow cards: stacked rows instead of the table. */
  @container (max-width: 640px) { .extra { display: none; } }
  /* Before ResizeObserver reports the content width, let CSS choose the visible layout. */
  .unmeasured .compact { display: none; }
  @container (max-width: 460px) {
    .unmeasured .table-wrap { display: none; }
    .unmeasured .compact { display: block; }
  }
</style>
