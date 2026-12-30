<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Meal plans: write them (members, and coaches for their members), follow one at a time, and, for
     coaches, give a copy of one of their own to a member or another coach. -->
<script lang="ts">
  import { keepDraft } from '../lib/recovery.svelte';
  import { latestOnly } from '../lib/latest';
  import Resource from '../components/Resource.svelte';
  import { focusFirstField } from '../lib/focus';
  import { t } from '../lib/i18n.svelte';
  import { api, forMember } from '../lib/api';
  import { longDate, num, todayIn } from '../lib/format';
  import { session, tz, type PersonRef } from '../lib/session.svelte';
  import { MEALS, type Meal } from '../lib/nutrition';
  import {
    MAX_PLAN_DAYS, dayName, emptyDay, newPlan, totalsOf,
    type MealPlan, type MealPlanView, type PlanDay, type PlannedMeal,
  } from '../lib/mealplans';

  let plans = $state<MealPlanView[] | null>(null);
  let error = $state('');
  let notice = $state('');
  let busy = $state(false);
  /** The plan being written: a new one (id null) or a copy of a saved one. */
  let editing = $state<{ id: string | null; plan: MealPlan } | null>(null);
  let dayIdx = $state(0);
  let following = $state<{ id: string; start: string } | null>(null);
  let giving = $state<{ id: string; to: string } | null>(null);
  let members = $state<PersonRef[]>([]);
  let coaches = $state<PersonRef[]>([]);

  const viewing = $derived(session.viewing);
  const canGive = $derived(!!session.me?.isStaff && !viewing);
  const whose = $derived(viewing ? viewing.displayName || viewing.email : null);
  const name = (p: PersonRef) => p.displayName || p.email;

  const gate = latestOnly();
  async function load() {
    const run = gate.start();
    try {
      const data = await api.get<MealPlanView[]>('/meal-plans');
      if (gate.stale(run)) return;
      plans = data;
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : t('mealPlans.couldNotLoad'); }
  }
  load();

  async function act(fn: () => Promise<unknown>, done?: string) {
    if (busy) return false;
    busy = true; error = ''; notice = '';
    try { await fn(); await load(); if (done) notice = done; return true; }
    catch (e) { error = e instanceof Error ? e.message : t('common.somethingWrong'); return false; }
    finally { busy = false; }
  }

  // ---- writing ----

  type Repeat = 'daily' | 'weekly' | 'cycle';
  const repeatOf = (p: MealPlan): Repeat => (p.weekdays ? 'weekly' : p.days.length === 1 ? 'daily' : 'cycle');
  const hasFood = (d: PlanDay) => d.meals.some((m) => m.items.length);

  function startNew() { editing = { id: null, plan: newPlan() }; dayIdx = 0; }
  function startEdit(v: MealPlanView) { editing = { id: v.id, plan: structuredClone($state.snapshot(v.plan)) as MealPlan }; dayIdx = 0; }

  /** Changes how the plan repeats, keeping the days there are (and asking before dropping any with food). */
  function setDays(count: number, weekdays: boolean) {
    if (!editing) return;
    const p = editing.plan;
    const n = Math.max(1, Math.min(MAX_PLAN_DAYS, Math.round(count) || 1));
    if (p.days.slice(n).some(hasFood) && !confirm(t('mealPlans.confirmDropDays', { count: p.days.length - n }))) return;
    p.days = n <= p.days.length ? p.days.slice(0, n) : [...p.days, ...Array.from({ length: n - p.days.length }, emptyDay)];
    p.weekdays = weekdays;
    dayIdx = Math.min(dayIdx, n - 1);
  }
  function setRepeat(r: Repeat) {
    if (r === 'daily') setDays(1, false);
    else if (r === 'weekly') setDays(7, true);
    else setDays(Math.max(2, editing!.plan.days.length === 7 && editing!.plan.weekdays ? 7 : editing!.plan.days.length), false);
  }

  function addMeal(d: PlanDay) {
    const used = new Set(d.meals.map((m) => m.meal));
    const meal: Meal = MEALS.find((m) => !used.has(m.meal))?.meal ?? 'SNACK';
    d.meals.push({ meal, items: [{ name: '' }] });
    d.meals.sort((a, b) => MEALS.findIndex((m) => m.meal === a.meal) - MEALS.findIndex((m) => m.meal === b.meal));
  }
  function copyToAll() {
    if (!editing) return;
    const day = $state.snapshot(editing.plan.days[dayIdx]) as PlanDay;
    if (editing.plan.days.some((d, i) => i !== dayIdx && hasFood(d)) && !confirm(t('mealPlans.confirmCopyAll'))) return;
    editing.plan.days = editing.plan.days.map((d, i) => (i === dayIdx ? d : structuredClone(day)));
  }

  /** Drops empty rows and blank optional fields before saving. */
  function tidy(p: MealPlan): MealPlan {
    const n = (v: number | null | undefined) => (v == null || Number.isNaN(v) ? null : v);
    return {
      ...p,
      days: p.days.map((d) => ({
        note: d.note?.trim() || null,
        meals: d.meals.map((m): PlannedMeal => ({
          meal: m.meal, note: m.note?.trim() || null,
          items: m.items.filter((f) => f.name.trim()).map((f) => ({
            name: f.name.trim(), amount: f.amount?.trim() || null, kcal: n(f.kcal), proteinG: n(f.proteinG), carbsG: n(f.carbsG), fatG: n(f.fatG),
          })),
        })).filter((m) => m.items.length || m.note),
      })),
    };
  }

  async function save(e: SubmitEvent) {
    e.preventDefault();
    if (!editing) return;
    const { id } = editing;
    const plan = tidy($state.snapshot(editing.plan) as MealPlan);
    if (await act(() => (id ? api.put(forMember(`/meal-plans/${id}`), plan) : api.post(forMember('/meal-plans'), plan)), t('mealPlans.saved'))) editing = null;
  }

  // ---- following and giving ----

  async function follow() {
    const f = following;
    if (!f) return;
    if (await act(() => api.put(forMember('/meal-plans/active'), { planId: f.id, startDate: f.start }), t('mealPlans.nowFollowing'))) following = null;
  }
  const stopFollowing = () => act(() => api.put(forMember('/meal-plans/active'), { planId: null }));
  async function remove(v: MealPlanView) {
    if (!confirm(t('mealPlans.confirmDelete', { name: v.plan.name }))) return;
    await act(() => api.del(forMember(`/meal-plans/${v.id}`)));
  }
  async function give() {
    const g = giving;
    if (!g?.to) return;
    const who = [...members, ...coaches].find((p) => p.id === g.to);
    if (await act(() => api.post(`/meal-plans/${g.id}/give`, { userId: g.to }), t('mealPlans.given', { name: who ? name(who) : '' }))) giving = null;
  }

  const repeatLabel = (p: MealPlan) => p.weekdays ? t('mealPlans.weekly') : p.days.length === 1 ? t('mealPlans.daily') : t('mealPlans.cycle', { count: p.days.length });
  const mealLabel = (m: Meal) => MEALS.find((x) => x.meal === m)?.label ?? m;
  const dayTotal = (d: PlanDay) => {
    const tot = totalsOf(d.meals.flatMap((m) => m.items));
    return t('mealPlans.dayTotal', { kcal: num(tot.kcal), p: num(tot.proteinG), c: num(tot.carbsG), f: num(tot.fatG) });
  };
  const kcalOf = (items: { kcal?: number | null }[]) => items.reduce((a, f) => a + (f.kcal ?? 0), 0);

  keepDraft('MealPlans', () => editing || following || giving ? { editing, dayIdx, following, giving } : undefined, (draft) => {
    ({ editing, dayIdx, following, giving } = draft);
  });
</script>

{#if session.me?.isStaff && !session.viewing}
  <Resource read={() => api.get<PersonRef[]>('/coach/members')} apply={(m) => { members = m; }} />
  <Resource read={() => api.get<PersonRef[]>('/coach/coaches')} apply={(c) => { coaches = c.filter((x) => x.id !== session.me?.userId); }} />
{/if}

<div class="spread head">
  <h1>{t('mealPlans.title')}</h1>
  {#if !editing}<button class="primary" onclick={startNew}>{t('mealPlans.new')}</button>{/if}
</div>
<p class="muted">{whose ? t('mealPlans.introViewing', { name: whose }) : canGive ? t('mealPlans.introCoach') : t('mealPlans.intro')}</p>
{#if error}<p class="error" role="alert">{error} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.reload')}</button></p>{/if}
<p class="ok" role="status" class:sr-only={!notice}>{notice}</p>

{#if editing}
  {@const p = editing.plan}
  {@const d = p.days[dayIdx]}
  <form class="card editor" onsubmit={save} use:focusFirstField>
    <h2>{editing.id ? t('mealPlans.editTitle') : t('mealPlans.newTitle')}</h2>
    <label>{t('mealPlans.name')}<input bind:value={p.name} maxlength="100" required /></label>
    <label>{t('mealPlans.description')}<textarea bind:value={p.description} rows="2" maxlength="2000" placeholder={t('mealPlans.descriptionHint')}></textarea></label>
    <div class="row repeat">
      <label>{t('mealPlans.repeats')}
        <select value={repeatOf(p)} onchange={(e) => setRepeat((e.currentTarget as HTMLSelectElement).value as Repeat)}>
          <option value="daily">{t('mealPlans.daily')}</option>
          <option value="weekly">{t('mealPlans.weeklyOption')}</option>
          <option value="cycle">{t('mealPlans.cycleOption')}</option>
        </select>
      </label>
      {#if repeatOf(p) === 'cycle'}
        <label>{t('mealPlans.days')}<input type="number" min="2" max={MAX_PLAN_DAYS} value={p.days.length} onchange={(e) => setDays(+(e.currentTarget as HTMLInputElement).value, false)} style="width: 80px" /></label>
      {/if}
    </div>

    {#if p.days.length > 1}
      <div class="tabs" role="group" aria-label={t('mealPlans.daysLabel')}>
        {#each p.days as day, i}
          <button type="button" aria-pressed={i === dayIdx} class:active={i === dayIdx} onclick={() => (dayIdx = i)}>
            {dayName(p.weekdays, i)}{#if hasFood(day)}<span class="dot" aria-hidden="true"></span>{/if}
          </button>
        {/each}
      </div>
    {/if}

    <section class="day" aria-label={dayName(p.weekdays, dayIdx)}>
      {#each d.meals as m, mi}
        <fieldset class="meal">
          <legend class="sr-only">{mealLabel(m.meal)}</legend>
          <div class="spread">
            <span class="row mealhead">
              <select bind:value={m.meal} aria-label={t('mealPlans.mealType')}>
                {#each MEALS as x}<option value={x.meal}>{x.label}</option>{/each}
              </select>
              <span class="small muted">{t('mealPlans.kcal', { v: num(kcalOf(m.items)) })}</span>
            </span>
            <button type="button" class="link danger small" onclick={() => d.meals.splice(mi, 1)}>{t('mealPlans.removeMeal')}</button>
          </div>
          <div class="items">
            <div class="item hdr small muted" aria-hidden="true">
              <span>{t('mealPlans.food')}</span><span>{t('mealPlans.amount')}</span><span>{t('food.kcal')}</span><span>{t('mealPlans.p')}</span><span>{t('mealPlans.c')}</span><span>{t('mealPlans.f')}</span><span></span>
            </div>
            {#each m.items as f, fi}
              <div class="item">
                <input bind:value={f.name} maxlength="100" placeholder={t('mealPlans.foodPlaceholder')} aria-label={t('mealPlans.food')} />
                <input bind:value={f.amount} maxlength="60" placeholder={t('mealPlans.amountPlaceholder')} aria-label={t('mealPlans.amount')} />
                <input type="number" min="0" max="10000" step="any" bind:value={f.kcal} aria-label={t('food.caloriesKcal')} placeholder={t('food.kcal')} />
                <input type="number" min="0" max="1000" step="any" bind:value={f.proteinG} aria-label={t('mealPlans.protein')} placeholder={t('mealPlans.p')} />
                <input type="number" min="0" max="1000" step="any" bind:value={f.carbsG} aria-label={t('mealPlans.carbs')} placeholder={t('mealPlans.c')} />
                <input type="number" min="0" max="1000" step="any" bind:value={f.fatG} aria-label={t('mealPlans.fat')} placeholder={t('mealPlans.f')} />
                <button type="button" class="x" aria-label={t('mealPlans.removeFood', { name: f.name || t('mealPlans.food') })} onclick={() => m.items.splice(fi, 1)}>✕</button>
              </div>
            {/each}
          </div>
          <div class="row">
            <button type="button" class="small-btn" disabled={m.items.length >= 30} onclick={() => m.items.push({ name: '' })}>{t('mealPlans.addFood')}</button>
            <input class="note" bind:value={m.note} maxlength="500" placeholder={t('mealPlans.mealNote')} aria-label={t('mealPlans.mealNote')} />
          </div>
        </fieldset>
      {:else}
        <p class="small muted">{t('mealPlans.noMeals')}</p>
      {/each}
      <div class="row">
        <button type="button" disabled={d.meals.length >= 8} onclick={() => addMeal(d)}>{t('mealPlans.addMeal')}</button>
        {#if p.days.length > 1 && hasFood(d)}<button type="button" onclick={copyToAll}>{t('mealPlans.copyToAll')}</button>{/if}
        <span class="small muted total">{dayTotal(d)}</span>
      </div>
      <label class="small">{t('mealPlans.dayNote')}<input bind:value={d.note} maxlength="500" /></label>
    </section>

    <div class="row end">
      <button type="button" onclick={() => (editing = null)}>{t('common.cancel')}</button>
      <button class="primary" disabled={busy || !p.name.trim()}>{t('common.save')}</button>
    </div>
  </form>
{:else if plans && !plans.length}
  <p class="muted">{t('mealPlans.none')}</p>
{:else if plans}
  <div class="list">
    {#each plans as v (v.id)}
      <article class="card plan" class:active={v.active}>
        <div class="spread">
          <h2>{v.plan.name}</h2>
          {#if v.active}<span class="badge">{t('mealPlans.followingSince', { date: longDate(v.startDate ?? '') })}</span>{/if}
        </div>
        <p class="small muted">
          {[repeatLabel(v.plan), v.averageKcal != null ? t('mealPlans.aboutKcal', { v: num(v.averageKcal) }) : '', v.createdBy ? t('mealPlans.from', { name: name(v.createdBy) }) : ''].filter(Boolean).join(' · ')}
        </p>
        {#if v.plan.description}<p class="desc">{v.plan.description}</p>{/if}
        <details>
          <summary class="small">{t('mealPlans.showDays')}</summary>
          {#each v.plan.days as day, i}
            <div class="read-day">
              {#if v.plan.days.length > 1}<h3>{dayName(v.plan.weekdays, i)}</h3>{/if}
              {#each day.meals as m}
                <p class="small"><strong>{mealLabel(m.meal)}:</strong>{' '}{m.items.map((f) => (f.amount ? `${f.name} (${f.amount})` : f.name)).join(', ')}{' '}<span class="muted">{[kcalOf(m.items) ? `· ${t('mealPlans.kcal', { v: num(kcalOf(m.items)) })}` : '', m.note ? `· ${m.note}` : ''].filter(Boolean).join(' ')}</span></p>
              {:else}<p class="small muted">{t('mealPlans.noMeals')}</p>{/each}
              {#if day.note}<p class="small muted">{day.note}</p>{/if}
            </div>
          {/each}
        </details>
        <div class="row acts">
          {#if v.active}
            <button disabled={busy} onclick={stopFollowing}>{t('mealPlans.stop')}</button>
          {:else if following?.id === v.id}
            <label class="small">{t('mealPlans.startOn')}<input type="date" required bind:value={following.start} /></label>
            <button class="primary" disabled={busy || !following.start} onclick={follow}>{t('mealPlans.follow')}</button>
            <button onclick={() => (following = null)}>{t('common.cancel')}</button>
          {:else}
            <button class="primary" onclick={() => (following = { id: v.id, start: todayIn(tz()) })}>{t('mealPlans.followThis')}</button>
          {/if}
          <button onclick={() => startEdit(v)}>{t('common.edit')}</button>
          {#if canGive && (members.length || coaches.length)}
            {#if giving?.id === v.id}
              <select bind:value={giving.to} aria-label={t('mealPlans.giveTo')}>
                <option value="">{t('mealPlans.choosePerson')}</option>
                {#if members.length}<optgroup label={t('mealPlans.yourMembers')}>{#each members as m}<option value={m.id}>{name(m)}</option>{/each}</optgroup>{/if}
                {#if coaches.length}<optgroup label={t('mealPlans.otherCoaches')}>{#each coaches as c}<option value={c.id}>{name(c)}</option>{/each}</optgroup>{/if}
              </select>
              <button class="primary" disabled={busy || !giving.to} onclick={give}>{t('mealPlans.give')}</button>
              <button onclick={() => (giving = null)}>{t('common.cancel')}</button>
            {:else}
              <button onclick={() => (giving = { id: v.id, to: '' })}>{t('mealPlans.giveCopy')}</button>
            {/if}
          {/if}
          <button class="link danger" onclick={() => remove(v)}>{t('common.delete')}</button>
        </div>
      </article>
    {/each}
  </div>
{:else if !error}
  <p class="muted">{t('common.loading')}</p>
{/if}

<style>
  .head { align-items: center; }
  .list { display: grid; gap: 12px; }
  .plan { display: grid; gap: 6px; }
  .plan.active { border-left: 3px solid var(--accent); }
  .plan h2 { margin: 0; font-size: 1.1rem; }
  .plan p { margin: 0; }
  .desc { white-space: pre-wrap; }
  .badge { font-size: 0.75rem; padding: 2px 8px; border-radius: 999px; background: var(--surface-2); color: var(--text-secondary); }
  .read-day { margin-top: 8px; }
  .read-day h3 { margin: 0 0 2px; font-size: 0.85rem; }
  .acts { flex-wrap: wrap; gap: 8px; align-items: center; margin-top: 4px; }
  .editor { display: grid; gap: 12px; }
  .editor h2 { margin: 0; }
  .editor label { display: grid; gap: 4px; }
  .repeat { gap: 12px; align-items: end; }
  .tabs { display: flex; gap: 4px; flex-wrap: wrap; border-bottom: 1px solid var(--border); }
  .tabs button { border: 0; background: none; padding: 6px 10px; border-radius: 6px 6px 0 0; cursor: pointer; color: var(--text-secondary); font: inherit; position: relative; }
  .tabs button.active { color: var(--text-primary); background: var(--surface-2); font-weight: 600; }
  .tabs .dot { display: inline-block; width: 6px; height: 6px; border-radius: 50%; background: var(--accent); margin-left: 5px; vertical-align: middle; }
  .day { display: grid; gap: 10px; }
  .meal { border: 1px solid var(--border); border-radius: 8px; padding: 10px; display: grid; gap: 8px; margin: 0; min-width: 0; container-type: inline-size; }
  .meal .spread { gap: 8px; align-items: center; }
  .mealhead { gap: 10px; align-items: center; }
  .items { display: grid; gap: 4px; }
  .item { display: grid; grid-template-columns: minmax(140px, 2fr) minmax(80px, 1fr) repeat(4, 70px) 28px; gap: 4px; align-items: center; }
  /* Narrow: name and amount on one line, the numbers under them. */
  @container (max-width: 560px) {
    .item.hdr > :nth-child(1), .item.hdr > :nth-child(2) { display: none; }
    .item.hdr { border-bottom: 0; padding-bottom: 0; }
    .item { grid-template-columns: repeat(4, minmax(0, 1fr)) 28px; padding-bottom: 6px; border-bottom: 1px solid var(--border); }
    .item > :nth-child(1) { grid-column: 1 / 4; }
    .item > :nth-child(2) { grid-column: 4 / 6; }
  }
  .item input { min-width: 0; width: 100%; box-sizing: border-box; }
  .x { width: 26px; height: 26px; padding: 0; }
  .note { flex: 1; min-width: 160px; }
  .total { margin-left: auto; }
  .end { justify-content: flex-end; }
  .link { border: 0; background: none; padding: 0; cursor: pointer; color: var(--accent-text); font: inherit; }
  .link.danger { color: var(--danger, #c0392b); }
  .small-btn { padding: 3px 10px; font-size: 0.85rem; }
  .ok { color: var(--good-text); }
  .sr-only { position: absolute; width: 1px; height: 1px; overflow: hidden; clip: rect(0 0 0 0); }
</style>
