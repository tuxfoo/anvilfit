<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!--
  Add or edit a food entry. Entries from other apps (via Health Connect) can be edited too: the
  change is kept in AnvilFit, and later syncs from that app won't overwrite it.
  Every nutrient Health Connect knows is available, grouped; servings scale all amounts.
  Photos, a Markdown note, and an optional clock time (Clear = just the day and meal).
-->
<script lang="ts">
  import RevertButton from './RevertButton.svelte';
  import { api, newId } from '../lib/api';
  import { isoToZoned, nowZoned, num, originLabel, zonedToIso } from '../lib/format';
  import { MAX_PHOTOS, photoUrl, uploadPhoto } from '../lib/media';
  import { renderMarkdown } from '../lib/markdown';
  import Photo from './Photo.svelte';
  import CommentThread from './CommentThread.svelte';
  import { MEAL_TIMES, MEALS, allNutrients, amount, mainNutrients, mealOf, moreByGroup, payloadOf, shortLabel, type Meal, type NutritionPayload } from '../lib/nutrition';
  import { tz } from '../lib/session.svelte';
  import { KINDS, ORIGIN_ANVILFIT, type SyncRecord } from '../lib/types';

  let { onsaved, oncomments }: { onsaved: () => void; oncomments?: () => void } = $props();

  let dialog: HTMLDialogElement;
  let record = $state<SyncRecord | null>(null);
  let busy = $state(false);
  let error = $state('');
  let showMore = $state(false);

  // Form state. Nutrient values are keyed by catalog key; null = not reported.
  let name = $state('');
  let meal = $state<Meal>('SNACK');
  let date = $state('');
  /** HH:MM, or '' when the entry has no clock time. */
  let clock = $state('');
  let photos = $state<string[]>([]);
  let uploading = $state(0);
  let viewing = $state<string | null>(null);
  let notePreview = $state(false);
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
    name = ''; meal = defaultMeal; date = defaultAt.slice(0, 10); clock = defaultAt.slice(11, 16); kcal = null; note = ''; other = {};
    photos = []; viewing = null; notePreview = false;
    servings = 1; servingSize = '';
    values = Object.fromEntries(allNutrients().map((n) => [n.key, null]));
    showMore = false;
    dialog.showModal();
  }

  /** Opens an existing entry for editing, whichever app made it. */
  export function open(r: SyncRecord) {
    const p = payloadOf(r);
    record = r; error = '';
    const at = isoToZoned(r.startTime, tz());
    name = p.name ?? ''; meal = mealOf(r, tz()); date = at.slice(0, 10); clock = p.timeUnknown ? '' : at.slice(11, 16); kcal = Math.round(p.kcal);
    photos = [...(p.photos ?? [])]; viewing = null; notePreview = false;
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

  function setNow() { const n = nowZoned(tz()); date = n.slice(0, 10); clock = n.slice(11, 16); }

  async function addPhotos(e: Event) {
    const input = e.currentTarget as HTMLInputElement;
    const files = [...(input.files ?? [])].slice(0, MAX_PHOTOS - photos.length);
    input.value = '';
    error = '';
    for (const f of files) {
      uploading++;
      try { photos = [...photos, (await uploadPhoto(f)).id]; }
      catch (err) { error = `${f.name}: ${err instanceof Error ? err.message : 'upload failed'}`; }
      finally { uploading--; }
    }
  }

  async function openFull(id: string) { viewing = id; await photoUrl(id); }

  async function save(e: SubmitEvent) {
    e.preventDefault();
    if (kcal == null || uploading) return;
    busy = true; error = '';
    // Start from the stored payload so fields this form doesn't show are kept.
    const payload: NutritionPayload = { ...(record ? payloadOf(record) : {}), kcal, mealType: meal, other };
    payload.name = name.trim() || undefined;
    payload.note = note.trim() || undefined;
    payload.servings = servings !== 1 ? servings : undefined;
    payload.servingSize = servingSize.trim() || undefined;
    payload.timeUnknown = clock ? undefined : true;
    payload.photos = photos.length ? photos : undefined;
    for (const [k, v] of Object.entries(values)) payload[k] = v != null && !Number.isNaN(v) ? v : undefined;
    try {
      await api.push([{
        id: record?.id ?? newId(), kind: KINDS.nutrition, provenance: record?.provenance ?? { origin: ORIGIN_ANVILFIT },
        // Round-trip through JSON to drop undefined fields.
        startTime: zonedToIso(`${date}T${clock || MEAL_TIMES[meal]}`, tz()), payload: JSON.parse(JSON.stringify(payload)), baseVersion: record?.version,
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
      <RevertButton {record} onreverted={(r) => { open(r); onsaved(); }} />
    {/if}

    <fieldset disabled={busy}>
      <label class="wide">Name <input bind:value={name} maxlength="200" placeholder="e.g. Porridge with milk" /></label>
      <div class="photos" aria-label="Photos">
        {#each photos as id, i (id)}
          <div class="thumb">
            <button type="button" class="open" onclick={() => openFull(id)} aria-label={`Show photo ${i + 1}`}>
              <Photo {id} thumb alt={`Photo ${i + 1} of ${name || 'this food'}`} size={72} />
            </button>
            <button type="button" class="remove" aria-label={`Remove photo ${i + 1}`} onclick={() => (photos = photos.filter((p) => p !== id))}>✕</button>
          </div>
        {/each}
        {#if uploading}<div class="thumb pending small muted" role="status">Uploading…</div>{/if}
        {#if photos.length + uploading < MAX_PHOTOS}
          <label class="add-photo">
            <span aria-hidden="true">＋</span><span class="small">Photo</span>
            <input type="file" accept="image/*" multiple onchange={addPhotos} />
          </label>
        {/if}
      </div>
      {#if viewing}
        <button type="button" class="viewer" onclick={() => (viewing = null)} aria-label="Close photo">
          <Photo id={viewing} alt={`Photo of ${name || 'this food'}`} />
        </button>
      {/if}
      <div class="grid">
        <label>Servings
          <input type="number" min="0.01" step="any" value={servings} required
            onchange={(e) => setServings(Number(e.currentTarget.value))} />
        </label>
        <label>Serving size <input bind:value={servingSize} maxlength="100" placeholder="e.g. 1 cup" /></label>
        <label>Meal
          <select bind:value={meal}>{#each MEALS as m}<option value={m.meal}>{m.label}</option>{/each}</select>
        </label>
        <label>Date <input type="date" bind:value={date} required /></label>
        <div class="time">
          <label>Time <input type="time" bind:value={clock} /></label>
          <div class="row">
            <button type="button" class="link" onclick={setNow}>Now</button>
            <button type="button" class="link" onclick={() => (clock = '')} disabled={!clock}>Clear</button>
          </div>
        </div>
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
      {#if !clock}<p class="small muted base">No time: logged for the day under {MEALS.find((m) => m.meal === meal)?.label}.</p>{/if}
      <div class="wide note">
        <div class="spread">
          <label for="food-note">Note</label>
          <div class="row small" role="group" aria-label="Note view">
            <button type="button" class="link" aria-pressed={!notePreview} onclick={() => (notePreview = false)}>Write</button>
            <button type="button" class="link" aria-pressed={notePreview} onclick={() => (notePreview = true)} disabled={!note.trim()}>Preview</button>
          </div>
        </div>
        {#if notePreview && note.trim()}
          <div class="md">{@html renderMarkdown(note)}</div>
        {:else}
          <textarea id="food-note" bind:value={note} maxlength="4000" rows="3" placeholder="optional"></textarea>
          <span class="small muted">Markdown: **bold**, *italic*, - lists, [links](https://…)</span>
        {/if}
      </div>
    </fieldset>

    {#if error}<p class="error" role="alert">{error}</p>{/if}

    <div class="spread actions writes">
      <div>{#if record}<button type="button" class="danger" disabled={busy} onclick={remove}>Delete</button>{/if}</div>
      <div class="row">
        <button type="button" onclick={() => dialog.close()}>Cancel</button>
        <button class="primary" disabled={busy || uploading > 0}>{record ? 'Save changes' : 'Add food'}</button>
      </div>
    </div>
  </form>
  {#if record}<CommentThread recordId={record.id} onchange={oncomments} />{/if}
</dialog>

<style>
  dialog > :global(.thread) { margin-top: 14px; }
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
  .base { margin: -4px 0 0; }
  textarea { font: inherit; resize: vertical; }
  .icon { border: 0; background: none; font-size: 1rem; }
  .link { justify-self: start; border: 0; background: none; color: var(--accent-text); padding: 0; }
  .actions { margin-top: 16px; }
  .link[aria-pressed='true'] { font-weight: 600; text-decoration: underline; }
  .link:disabled { color: var(--text-secondary); }
  .time { display: grid; gap: 4px; }
  .time .row { gap: 12px; }
  .note { display: grid; gap: 4px; }
  .note label { font-size: 0.85rem; color: var(--text-secondary); }
  .md { border: 1px solid var(--border); border-radius: 8px; padding: 8px 12px; min-height: 60px; }
  .md :global(p), .md :global(ul), .md :global(ol) { margin: 0 0 6px; }
  .photos { display: flex; flex-wrap: wrap; gap: 8px; }
  .thumb { position: relative; width: 72px; height: 72px; }
  .thumb .open { border: 0; padding: 0; background: none; cursor: zoom-in; border-radius: 8px; }
  .thumb .remove {
    position: absolute; top: -6px; right: -6px; width: 22px; height: 22px; padding: 0; border-radius: 999px;
    font-size: 0.7rem; line-height: 1; background: var(--surface-1); border: 1px solid var(--border);
  }
  .pending { display: grid; place-items: center; border: 1px dashed var(--border); border-radius: 8px; text-align: center; }
  .add-photo {
    width: 72px; height: 72px; border: 1px dashed var(--border); border-radius: 8px; display: grid; place-items: center;
    align-content: center; gap: 0; cursor: pointer; color: var(--text-secondary);
  }
  .add-photo:focus-within { outline: 2px solid var(--accent); outline-offset: 2px; }
  .add-photo input { position: absolute; width: 1px; height: 1px; opacity: 0; }
  .viewer { border: 0; padding: 0; background: none; cursor: zoom-out; justify-self: start; max-width: 100%; }
  .viewer :global(img) { max-height: 60vh; }
</style>
