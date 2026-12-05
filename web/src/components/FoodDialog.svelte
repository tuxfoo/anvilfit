<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!--
  Add or edit a food entry. Entries from other apps (via Health Connect) can be edited too: the
  change is kept in AnvilFit, and later syncs from that app won't overwrite it.
-->
<script lang="ts">
  import { api, newId } from '../lib/api';
  import { isoToZoned, num, originLabel, zonedToIso } from '../lib/format';
  import { MAIN, MEALS, MORE, mealOf, payloadOf, type Meal, type NutritionPayload } from '../lib/nutrition';
  import { tz } from '../lib/session.svelte';
  import { KINDS, ORIGIN_ANVILFIT, type SyncRecord } from '../lib/types';

  let { onsaved }: { onsaved: () => void } = $props();

  let dialog: HTMLDialogElement;
  let record = $state<SyncRecord | null>(null);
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

  const external = $derived(record != null && record.provenance.origin !== ORIGIN_ANVILFIT);

  /** Opens the dialog for a new entry. */
  export function add(defaultMeal: Meal, defaultAt: string) {
    record = null; error = '';
    name = ''; meal = defaultMeal; at = defaultAt; kcal = null; note = ''; other = {};
    values = Object.fromEntries([...MAIN, ...MORE].map((n) => [n.key, null]));
    showMore = false;
    dialog.showModal();
  }

  /** Opens an existing entry for editing, whichever app made it. */
  export function open(r: SyncRecord) {
    const p = payloadOf(r);
    record = r; error = '';
    name = p.name ?? ''; meal = mealOf(r, tz()); at = isoToZoned(r.startTime, tz()); kcal = Math.round(p.kcal);
    note = p.note ?? ''; other = p.other ?? {};
    const round = (v: number, step: number) => Math.round(v / step) * step;
    values = Object.fromEntries([...MAIN, ...MORE].map((n) => {
      const v = p[n.key] as number | undefined;
      return [n.key, v == null ? null : Number(round(v, n.step).toFixed(2))];
    }));
    showMore = MORE.some((n) => values[n.key] != null) || Object.keys(other).length > 0;
    dialog.showModal();
  }

  async function save(e: SubmitEvent) {
    e.preventDefault();
    if (kcal == null) return;
    busy = true; error = '';
    // Start from the stored payload so fields this form doesn't show are kept.
    const payload: NutritionPayload = { ...(record ? payloadOf(record) : {}), kcal, mealType: meal };
    payload.name = name.trim() || undefined;
    payload.note = note.trim() || undefined;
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
        {#if otherEntries.length}
          <dl class="grid">
            {#each otherEntries as [k, v]}<div><dt>{k}</dt><dd>{num(v, 2)}</dd></div>{/each}
          </dl>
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
  textarea { font: inherit; resize: vertical; }
  .icon { border: 0; background: none; font-size: 1rem; }
  .link { justify-self: start; border: 0; background: none; color: var(--accent); padding: 0; }
  .actions { margin-top: 16px; }
</style>
