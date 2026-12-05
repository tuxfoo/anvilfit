<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!--
  Add or edit a food entry. Entries from other apps (via Health Connect) can be edited too: the
  change is kept in AnvilFit, and later syncs from that app won't overwrite it.
  Every nutrient Health Connect knows is available, grouped; servings scale all amounts.
-->
<script lang="ts">
  import { api, newId } from '../lib/api';
  import { isoToZoned, num, originLabel, zonedToIso } from '../lib/format';
  import { MEALS, allNutrients, amount, mainNutrients, mealOf, moreByGroup, payloadOf, shortLabel, type Meal, type NutritionPayload } from '../lib/nutrition';
  import { tz } from '../lib/session.svelte';
  import { KINDS, ORIGIN_ANVILFIT, type SyncRecord } from '../lib/types';

  let { onsaved }: { onsaved: () => void } = $props();

  let dialog: HTMLDialogElement;
  let record = $state<SyncRecord | null>(null);
  let busy = $state(false);
  let error = $state('');
  let showMore = $state(false);

  // Form state. Nutrient values are keyed by catalog key; null = not reported.
  let name = $state('');
  let meal = $state<Meal>('SNACK');
  let at = $state('');
  let kcal = $state<number | null>(null);
  let values = $state<Record<string, number | null>>({});
  let servings = $state(1);
  let servingSize = $state('');
  let note = $state('');
  let other = $state<Record<string, number>>({});

  const external = $derived(record != null && record.provenance.origin !== ORIGIN_ANVILFIT);
  const round = (v: number) => Number(v.toFixed(Math.abs(v) >= 100 ? 0 : Math.abs(v) >= 1 ? 1 : 2));

  /** Opens the dialog for a new entry. */
  export function add(defaultMeal: Meal, defaultAt: string) {
    record = null; error = '';
    name = ''; meal = defaultMeal; at = defaultAt; kcal = null; note = ''; other = {};
    servings = 1; servingSize = '';
    values = Object.fromEntries(allNutrients().map((n) => [n.key, null]));
    showMore = false;
    dialog.showModal();
  }

  /** Opens an existing entry for editing, whichever app made it. */
  export function open(r: SyncRecord) {
    const p = payloadOf(r);
    record = r; error = '';
    name = p.name ?? ''; meal = mealOf(r, tz()); at = isoToZoned(r.startTime, tz()); kcal = Math.round(p.kcal);
    note = p.note ?? ''; other = p.other ?? {};
    servings = p.servings ?? 1; servingSize = p.servingSize ?? '';
    values = Object.fromEntries(allNutrients().map((n) => {
      const v = p[n.key] as number | undefined;
      return [n.key, v == null ? null : round(v)];
    }));
    showMore = moreByGroup().some((g) => g.items.some((n) => values[n.key] != null)) || Object.keys(other).length > 0;
    dialog.showModal();
  }

  /** Changing servings scales calories and every nutrient by the same factor. */
  function setServings(next: number) {
    if (!(next > 0) || !(servings > 0)) { servings = next; return; }
    const f = next / servings;
    if (kcal != null) kcal = Math.round(kcal * f);
    for (const k of Object.keys(values)) if (values[k] != null) values[k] = round(values[k]! * f);
    other = Object.fromEntries(Object.entries(other).map(([k, v]) => [k, v * f]));
    servings = next;
  }

  const perServing = $derived.by(() => {
    if (kcal == null || !(servings > 0)) return null;
    const parts = [`${num(kcal / servings)} kcal`];
    for (const n of mainNutrients().slice(0, 3)) {
      const v = values[n.key];
      if (v != null) parts.push(`${amount(v / servings)} ${n.unit} ${shortLabel(n).toLowerCase()}`);
    }
    return parts.join(' · ');
  });

  async function save(e: SubmitEvent) {
    e.preventDefault();
    if (kcal == null) return;
    busy = true; error = '';
    // Start from the stored payload so fields this form doesn't show are kept.
    const payload: NutritionPayload = { ...(record ? payloadOf(record) : {}), kcal, mealType: meal, other };
    payload.name = name.trim() || undefined;
    payload.note = note.trim() || undefined;
    payload.servings = servings !== 1 ? servings : undefined;
    payload.servingSize = servingSize.trim() || undefined;
    for (const [k, v] of Object.entries(values)) payload[k] = v != null && !Number.isNaN(v) ? v : undefined;
    try {
      await api.push([{
        id: record?.id ?? newId(), kind: KINDS.nutrition, provenance: record?.provenance ?? { origin: ORIGIN_ANVILFIT },
        // Round-trip through JSON to drop undefined fields.
        startTime: zonedToIso(at, tz()), payload: JSON.parse(JSON.stringify(payload)), baseVersion: record?.version,
      }]);
      dialog.close();
      onsaved();
    } catch (err) { error = err instanceof Error ? err.message : 'Could not save'; }
    finally { busy = false; }
  }

  async function remove() {
    if (!record) return;
    busy = true; error = '';
    try { await api.remove(record); dialog.close(); onsaved(); }
    catch (err) { error = err instanceof Error ? err.message : 'Could not delete'; }
    finally { busy = false; }
  }

  const otherEntries = $derived(Object.entries(other));
</script>

<dialog bind:this={dialog} aria-labelledby="food-dialog-title">
  <form onsubmit={save}>
    <div class="spread">
      <h2 id="food-dialog-title">{record ? 'Edit food' : 'Add food'}</h2>
      <button type="button" class="icon" aria-label="Close" onclick={() => dialog.close()}>✕</button>
    </div>
    {#if external && record}
      <p class="small muted">
        From {originLabel(record.provenance.origin)} via Health Connect{record.userEdited ? ', edited in AnvilFit' : ''}.
        Changes you make here are kept in AnvilFit; later syncs from {originLabel(record.provenance.origin)} won't overwrite them.
      </p>
    {/if}

    <fieldset disabled={busy}>
      <label class="wide">Name <input bind:value={name} maxlength="200" placeholder="e.g. Porridge with milk" /></label>
      <div class="grid">
        <label>Servings
          <input type="number" min="0.01" step="any" value={servings} required
            onchange={(e) => setServings(Number(e.currentTarget.value))} />
        </label>
        <label>Serving size <input bind:value={servingSize} maxlength="100" placeholder="e.g. 1 cup" /></label>
        <label>Meal
          <select bind:value={meal}>{#each MEALS as m}<option value={m.meal}>{m.label}</option>{/each}</select>
        </label>
        <label class="span2">Time <input type="datetime-local" bind:value={at} required /></label>
      </div>
      <div class="grid">
        <label>Calories (kcal) <input type="number" min="0" max="20000" step="any" bind:value={kcal} required /></label>
        {#each mainNutrients() as n}
          <label>{shortLabel(n)} ({n.unit}) <input type="number" min="0" step="any" bind:value={values[n.key]} /></label>
        {/each}
      </div>
      {#if perServing && servings !== 1}
        <p class="small muted base">Per serving{servingSize ? ` (${servingSize})` : ''}: {perServing}</p>
      {/if}

      <button type="button" class="link" aria-expanded={showMore} onclick={() => (showMore = !showMore)}>
        {showMore ? 'Hide' : 'Show'} fats, minerals, vitamins and more
      </button>
      {#if showMore}
        {#each moreByGroup() as g}
          <div>
            <h3>{g.label}</h3>
            <div class="grid">
              {#each g.items as n}
                <label>{n.label} ({n.unit}) <input type="number" min="0" step="any" bind:value={values[n.key]} /></label>
              {/each}
            </div>
          </div>
        {/each}
        {#if otherEntries.length}
          <div>
            <h3>Other values from the source app</h3>
            <dl class="grid">
              {#each otherEntries as [k, v]}<div><dt>{k}</dt><dd>{amount(v)}</dd></div>{/each}
            </dl>
          </div>
        {/if}
      {/if}
      <label class="wide">Note <textarea bind:value={note} maxlength="4000" rows="2" placeholder="optional"></textarea></label>
    </fieldset>

    {#if error}<p class="error" role="alert">{error}</p>{/if}

    <div class="spread actions">
      <div>{#if record}<button type="button" class="danger" disabled={busy} onclick={remove}>Delete</button>{/if}</div>
      <div class="row">
        <button type="button" onclick={() => dialog.close()}>Cancel</button>
        <button class="primary" disabled={busy}>{record ? 'Save changes' : 'Add food'}</button>
      </div>
    </div>
  </form>
</dialog>

<style>
  dialog {
    border: 1px solid var(--border); border-radius: var(--radius); padding: 20px; width: min(680px, calc(100vw - 24px));
    background: var(--surface-1); color: var(--text-primary); max-height: calc(100vh - 32px);
  }
  dialog::backdrop { background: rgba(0, 0, 0, 0.45); }
  h2 { margin: 0; }
  h3 { font-size: 0.85rem; margin: 4px 0 8px; color: var(--text-secondary); font-weight: 600; text-transform: uppercase; letter-spacing: 0.04em; }
  fieldset { border: 0; padding: 0; margin: 12px 0 0; display: grid; gap: 12px; min-width: 0; }
  .grid { display: grid; gap: 12px; grid-template-columns: repeat(auto-fill, minmax(140px, 1fr)); margin: 0; }
  dl div { display: grid; gap: 2px; }
  dt { font-size: 0.8rem; color: var(--text-secondary); }
  dd { margin: 0; font-variant-numeric: tabular-nums; }
  .wide { grid-column: 1 / -1; }
  .span2 { grid-column: span 2; }
  .base { margin: -4px 0 0; }
  textarea { font: inherit; resize: vertical; }
  .icon { border: 0; background: none; font-size: 1rem; }
  .link { justify-self: start; border: 0; background: none; color: var(--accent-text); padding: 0; }
  .actions { margin-top: 16px; }
</style>
