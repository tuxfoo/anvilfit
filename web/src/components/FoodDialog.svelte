<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!--
  Add, edit or view one food entry. Entries made in AnvilFit are editable; entries from other apps
  (via Health Connect) open read-only with every nutrient they carry.
-->
<script lang="ts">
  import { api, newId } from '../lib/api';
  import { dateTime, isoToZoned, num, originLabel, zonedToIso } from '../lib/format';
  import { MAIN, MEALS, MORE, mealOf, payloadOf, type Meal, type NutritionPayload } from '../lib/nutrition';
  import { tz } from '../lib/session.svelte';
  import { KINDS, ORIGIN_ANVILFIT, type SyncRecord } from '../lib/types';

  let { onsaved }: { onsaved: () => void } = $props();

  let dialog: HTMLDialogElement;
  let record = $state<SyncRecord | null>(null);
  let readOnly = $state(false);
  let busy = $state(false);
  let error = $state('');
  let showMore = $state(false);

  // Form state. Nutrient values are keyed by payload field name; null = not entered.
  let name = $state('');
  let meal = $state<Meal>('SNACK');
  let at = $state('');
  let kcal = $state<number | null>(null);
  let values = $state<Record<string, number | null>>({});
  let note = $state('');
  let other = $state<Record<string, number>>({});

  /** Opens the dialog for a new entry. */
  export function add(defaultMeal: Meal, defaultAt: string) {
    record = null; readOnly = false; error = '';
    name = ''; meal = defaultMeal; at = defaultAt; kcal = null; note = ''; other = {};
    values = Object.fromEntries([...MAIN, ...MORE].map((n) => [n.key, null]));
    showMore = false;
    dialog.showModal();
  }

  /** Opens an existing entry: editable if AnvilFit made it, otherwise read-only. */
  export function open(r: SyncRecord) {
    const p = payloadOf(r);
    record = r; readOnly = r.provenance.origin !== ORIGIN_ANVILFIT; error = '';
    name = p.name ?? ''; meal = mealOf(r, tz()); at = isoToZoned(r.startTime, tz()); kcal = Math.round(p.kcal);
    note = p.note ?? ''; other = p.other ?? {};
    const round = (v: number, step: number) => Math.round(v / step) * step;
    values = Object.fromEntries([...MAIN, ...MORE].map((n) => {
      const v = p[n.key] as number | undefined;
      return [n.key, v == null ? null : Number(round(v, n.step).toFixed(2))];
    }));
    showMore = MORE.some((n) => values[n.key] != null);
    dialog.showModal();
  }

  async function save(e: SubmitEvent) {
    e.preventDefault();
    if (readOnly || kcal == null) return;
    busy = true; error = '';
    const payload: NutritionPayload = { kcal, mealType: meal };
    if (name.trim()) payload.name = name.trim();
    if (note.trim()) payload.note = note.trim();
    if (Object.keys(other).length) payload.other = other;
    for (const [k, v] of Object.entries(values)) if (v != null && !Number.isNaN(v)) payload[k] = v;
    try {
      await api.push([{
        id: record?.id ?? newId(), kind: KINDS.nutrition, provenance: record?.provenance ?? { origin: ORIGIN_ANVILFIT },
        startTime: zonedToIso(at, tz()), payload, baseVersion: record?.version,
      }]);
      dialog.close();
      onsaved();
    } catch (err) { error = err instanceof Error ? err.message : 'Could not save'; }
    finally { busy = false; }
  }

  async function remove() {
    if (!record || readOnly) return;
    busy = true; error = '';
    try { await api.remove(record); dialog.close(); onsaved(); }
    catch (err) { error = err instanceof Error ? err.message : 'Could not delete'; }
    finally { busy = false; }
  }

  const title = $derived(readOnly ? (name || 'Food') : record ? 'Edit food' : 'Add food');
  const otherEntries = $derived(Object.entries(other));
</script>

<dialog bind:this={dialog} aria-labelledby="food-dialog-title">
  <form onsubmit={save}>
    <div class="spread">
      <h2 id="food-dialog-title">{title}</h2>
      <button type="button" class="icon" aria-label="Close" onclick={() => dialog.close()}>✕</button>
    </div>
    {#if readOnly && record}
      <p class="small muted">From {originLabel(record.provenance.origin)}. Read-only here: edit it in the app that logged it.</p>
    {/if}

    {#if readOnly && record}
      {@const p = payloadOf(record)}
      <dl class="grid view">
        <div><dt>Meal</dt><dd>{MEALS.find((m) => m.meal === meal)?.label}</dd></div>
        <div><dt>Time</dt><dd>{dateTime(record.startTime, tz())}</dd></div>
        <div><dt>Calories</dt><dd>{num(p.kcal)} kcal</dd></div>
        {#each [...MAIN, ...MORE].filter((n) => p[n.key] != null) as n}
          <div><dt>{n.label}</dt><dd>{num(p[n.key] as number, n.unit === 'g' || n.step < 1 ? 1 : 0)} {n.unit}</dd></div>
        {/each}
        {#each otherEntries as [k, v]}<div><dt>{k}</dt><dd>{num(v, 2)}</dd></div>{/each}
      </dl>
      {#if p.note}<p class="note">{p.note}</p>{/if}
    {:else}
      <fieldset disabled={busy}>
        <label class="wide">Name <input bind:value={name} maxlength="200" placeholder="e.g. Porridge with milk" /></label>
        <div class="grid">
          <label>Meal
            <select bind:value={meal}>{#each MEALS as m}<option value={m.meal}>{m.label}</option>{/each}</select>
          </label>
          <label class="span2">Time <input type="datetime-local" bind:value={at} required /></label>
          <label>Calories (kcal) <input type="number" min="0" max="20000" step="1" bind:value={kcal} required /></label>
          {#each MAIN as n}
            <label>{n.label} ({n.unit}) <input type="number" min="0" step={n.step} bind:value={values[n.key]} /></label>
          {/each}
        </div>
        <button type="button" class="link" aria-expanded={showMore} onclick={() => (showMore = !showMore)}>
          {showMore ? 'Hide' : 'More'} nutrients
        </button>
        {#if showMore}
          <div class="grid">
            {#each MORE as n}
              <label>{n.label} ({n.unit}) <input type="number" min="0" step={n.step} bind:value={values[n.key]} /></label>
            {/each}
          </div>
        {/if}
        <label class="wide">Note <textarea bind:value={note} maxlength="4000" rows="2" placeholder="optional"></textarea></label>
      </fieldset>
    {/if}

    {#if error}<p class="error" role="alert">{error}</p>{/if}

    <div class="spread actions">
      <div>{#if record && !readOnly}<button type="button" class="danger" disabled={busy} onclick={remove}>Delete</button>{/if}</div>
      <div class="row">
        <button type="button" onclick={() => dialog.close()}>{readOnly ? 'Close' : 'Cancel'}</button>
        {#if !readOnly}<button class="primary" disabled={busy}>{record ? 'Save changes' : 'Add food'}</button>{/if}
      </div>
    </div>
  </form>
</dialog>

<style>
  dialog {
    border: 1px solid var(--border); border-radius: var(--radius); padding: 20px; width: min(640px, calc(100vw - 24px));
    background: var(--surface-1); color: var(--text-primary); max-height: calc(100vh - 32px);
  }
  dialog::backdrop { background: rgba(0, 0, 0, 0.45); }
  h2 { margin: 0; }
  fieldset { border: 0; padding: 0; margin: 12px 0 0; display: grid; gap: 12px; min-width: 0; }
  .grid { display: grid; gap: 12px; grid-template-columns: repeat(auto-fill, minmax(140px, 1fr)); margin: 0; }
  dl div { display: grid; gap: 2px; }
  dt { font-size: 0.8rem; color: var(--text-secondary); }
  dd { margin: 0; font-variant-numeric: tabular-nums; }
  .wide { grid-column: 1 / -1; }
  .span2 { grid-column: span 2; }
  .view { margin-top: 12px; }
  .note { white-space: pre-wrap; margin: 12px 0 0; }
  textarea { font: inherit; resize: vertical; }
  .icon { border: 0; background: none; font-size: 1rem; }
  .link { justify-self: start; border: 0; background: none; color: var(--accent); padding: 0; }
  .actions { margin-top: 16px; }
</style>
