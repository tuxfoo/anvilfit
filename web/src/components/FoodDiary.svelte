<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- One day's food, grouped by meal, with macros per entry, per meal and for the day. -->
<script lang="ts">
  import { num, originLabel, time } from '../lib/format';
  import { MAIN, MEALS, energySplit, mealOf, payloadOf, totals, type Meal } from '../lib/nutrition';
  import { ORIGIN_ANVILFIT, type MacroTargets, type SyncRecord } from '../lib/types';

  let { entries, tz, targetKcal, macroTargets = null, onopen, onadd }: {
    entries: SyncRecord[]; tz: string; targetKcal: number | null; macroTargets?: MacroTargets | null;
    onopen: (r: SyncRecord) => void; onadd: (meal: Meal) => void;
  } = $props();

  const sorted = $derived([...entries].sort((a, b) => a.startTime.localeCompare(b.startTime)));
  const groups = $derived(MEALS.map((m) => {
    const items = sorted.filter((r) => mealOf(r, tz) === m.meal);
    return { ...m, items, total: totals(items) };
  }));
  const day = $derived(totals(entries));
  const split = $derived(energySplit(day));
  const remaining = $derived(targetKcal != null ? targetKcal - day.kcal : null);
  const g = (v: unknown) => (v == null ? '—' : num(v as number, 1));

  /** Target for a nutrient column, if one is set. Sugar is a limit, the rest are goals. */
  function goalFor(key: string): { value: number; limit: boolean } | null {
    const m = macroTargets;
    if (!m) return null;
    const v = { proteinG: m.proteinG, carbsG: m.carbsG, fatG: m.fatG, fiberG: m.fiberG, sugarG: m.sugarMaxG }[key];
    return v == null ? null : { value: v, limit: key === 'sugarG' };
  }
  const pctOf = (key: string) =>
    split ? { proteinG: split.protein, carbsG: split.carbs, fatG: split.fat }[key] ?? null : null;
</script>

<section class="card summary" aria-label="Day totals">
  <div class="kcal">
    <div class="small muted">Eaten</div>
    <div class="big">{num(day.kcal)} <span class="unit">kcal</span></div>
    {#if targetKcal != null && remaining != null}
      <div class="small" class:over={remaining < 0}>
        {remaining >= 0 ? `${num(remaining)} left of ${num(targetKcal)}` : `${num(-remaining)} over ${num(targetKcal)}`}
      </div>
    {/if}
  </div>
  {#each MAIN as n}
    {@const goal = goalFor(n.key)}
    {@const pct = pctOf(n.key)}
    <div>
      <div class="small muted">{n.label}</div>
      <div class="mid">
        {num(day[n.key], 0)}{#if goal}<span class="unit">{' / '}{goal.limit ? 'max ' : ''}{num(goal.value)}</span>{/if}
        <span class="unit">{n.unit}</span>
      </div>
      {#if goal}
        {@const ratio = goal.value > 0 ? day[n.key] / goal.value : 0}
        <div class="meter" role="img" aria-label={`${n.label}: ${num(day[n.key], 0)} of ${goal.limit ? 'a limit of ' : ''}${num(goal.value)} ${n.unit}`}>
          <div class:over={goal.limit && ratio > 1} style:width={`${Math.min(100, ratio * 100)}%`}></div>
        </div>
      {/if}
      {#if pct != null}<div class="small muted">{num(pct)}% of energy</div>{/if}
      {#if goal?.limit && day[n.key] > goal.value}<div class="small over">Over limit</div>{/if}
    </div>
  {/each}
</section>

{#each groups as m}
  <section class="card meal" aria-labelledby={`meal-${m.meal}`}>
    <div class="spread">
      <h2 id={`meal-${m.meal}`}>{m.label} <span class="muted kcal-sum">{num(m.total.kcal)} kcal</span></h2>
      <button onclick={() => onadd(m.meal)} aria-label={`Add food to ${m.label}`}>+ Add</button>
    </div>
    {#if m.items.length}
      <div class="table-wrap">
        <table>
          <thead>
            <tr>
              <th scope="col">Food</th>
              <th scope="col" class="num">kcal</th>
              {#each MAIN as n}<th scope="col" class="num" class:extra={n.key === 'fiberG' || n.key === 'sugarG'}>{n.label} ({n.unit})</th>{/each}
            </tr>
          </thead>
          <tbody>
            {#each m.items as r}
              {@const p = payloadOf(r)}
              <tr>
                <td>
                  <button class="entry" onclick={() => onopen(r)}>{p.name ?? 'Food'}</button>
                  <div class="small muted">
                    {time(r.startTime, tz)} · {r.provenance.origin === ORIGIN_ANVILFIT ? 'AnvilFit' : originLabel(r.provenance.origin)}{p.note ? ' · has note' : ''}
                  </div>
                </td>
                <td class="num strong">{num(p.kcal)}</td>
                {#each MAIN as n}<td class="num" class:extra={n.key === 'fiberG' || n.key === 'sugarG'}>{g(p[n.key])}</td>{/each}
              </tr>
            {/each}
          </tbody>
          {#if m.items.length > 1}
            <tfoot>
              <tr>
                <th scope="row">Total</th>
                <td class="num strong">{num(m.total.kcal)}</td>
                {#each MAIN as n}<td class="num" class:extra={n.key === 'fiberG' || n.key === 'sugarG'}>{num(m.total[n.key], 1)}</td>{/each}
              </tr>
            </tfoot>
          {/if}
        </table>
      </div>
      <!-- Narrow screens: one stacked row per entry instead of the table. -->
      <ul class="compact">
        {#each m.items as r}
          {@const p = payloadOf(r)}
          <li>
            <div class="spread nowrap">
              <button class="entry" onclick={() => onopen(r)}>{p.name ?? 'Food'}</button>
              <span class="strong num">{num(p.kcal)} kcal</span>
            </div>
            <div class="small muted">
              P {g(p.proteinG)} · C {g(p.carbsG)} · F {g(p.fatG)} g · {time(r.startTime, tz)}
            </div>
          </li>
        {/each}
        {#if m.items.length > 1}
          <li class="spread nowrap strong"><span>Total</span><span class="num">{num(m.total.kcal)} kcal</span></li>
          <li class="small muted total-macros">P {num(m.total.proteinG, 1)} · C {num(m.total.carbsG, 1)} · F {num(m.total.fatG, 1)} g</li>
        {/if}
      </ul>
    {:else}
      <p class="small muted">Nothing logged.</p>
    {/if}
  </section>
{/each}

<style>
  .summary { display: grid; gap: 16px; grid-template-columns: repeat(auto-fit, minmax(110px, 1fr)); margin-bottom: 12px; }
  .big { font-size: 1.6rem; font-weight: 700; font-variant-numeric: tabular-nums; }
  .mid { font-size: 1.2rem; font-weight: 600; font-variant-numeric: tabular-nums; }
  .unit { font-size: 0.8rem; font-weight: 400; color: var(--text-secondary); }
  .over { color: var(--danger); font-weight: 600; }
  .meter { height: 6px; border-radius: 3px; background: var(--surface-2); margin: 4px 0; overflow: hidden; max-width: 160px; }
  .meter div { height: 100%; background: var(--accent); border-radius: 3px; }
  .meter div.over { background: var(--danger); }
  .meal { margin-bottom: 12px; container-type: inline-size; }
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
  .entry:hover { color: var(--accent); text-decoration: underline; }
  .compact { display: none; list-style: none; margin: 8px 0 0; padding: 0; }
  .compact li { border-top: 1px solid var(--border); padding: 8px 0; display: grid; gap: 2px; }
  .compact li.spread { display: flex; }
  .compact li.total-macros { border-top: 0; padding-top: 0; }
  .nowrap { flex-wrap: nowrap; align-items: baseline; }
  /* Medium cards: drop fibre and sugar. Narrow cards: stacked rows instead of the table. */
  @container (max-width: 640px) { .extra { display: none; } }
  @container (max-width: 460px) { .table-wrap { display: none; } .compact { display: block; } }
</style>
