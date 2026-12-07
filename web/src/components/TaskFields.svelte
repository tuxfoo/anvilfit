<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- The parts of a task form shared by coaches and members: how often it comes round, what result (if any)
     the member records, an optional timer, and (for coaches) parts, e.g. the exercises of a fitness test. -->
<script lang="ts" module>
  import type { Measure, MeasureKind, Repeat, Task, TaskPart } from '../lib/tasks';

  export interface MeasureForm { kind: '' | MeasureKind; unit: string; better: 'higher' | 'lower'; timer: number | null }
  export interface PartForm { id: string; title: string; measure: MeasureForm }
  export interface TaskFieldsForm { repeat: Repeat; weekdays: number[]; date: string; until: string; measure: MeasureForm; parts: PartForm[]; photos: string[] }

  export const blankMeasure = (): MeasureForm => ({ kind: '', unit: '', better: 'higher', timer: null });
  export const blankFields = (date: string): TaskFieldsForm => ({ repeat: 'ONCE', weekdays: [], date, until: '', measure: blankMeasure(), parts: [], photos: [] });

  const toForm = (m?: Measure | null): MeasureForm =>
    m ? { kind: m.kind, unit: m.unit ?? '', better: m.better, timer: m.timerSeconds ?? null } : blankMeasure();
  export const toMeasure = (f: MeasureForm): Measure | null =>
    f.kind ? { kind: f.kind, unit: f.kind === 'number' ? f.unit.trim() : null, better: f.better, timerSeconds: f.timer || null } : null;

  export function fieldsFrom(t: Task): TaskFieldsForm {
    return {
      repeat: t.repeat, weekdays: t.weekdays ?? [], date: t.date, until: t.until ?? '', measure: toForm(t.measure),
      parts: (t.parts ?? []).map((p) => ({ id: p.id, title: p.title, measure: toForm(p.measure) })),
      photos: t.photos ?? [],
    };
  }
  /** The fields as the API takes them. */
  export function fieldsBody(f: TaskFieldsForm) {
    return {
      date: f.date, repeat: f.repeat, until: (f.repeat !== 'ONCE' && f.until) || null,
      weekdays: f.repeat === 'DAYS' ? f.weekdays : [],
      measure: f.parts.length ? null : toMeasure(f.measure),
      parts: f.parts.map((p): TaskPart => ({ id: p.id, title: p.title, measure: toMeasure(p.measure) })),
      photos: f.photos,
    };
  }
</script>

<script lang="ts">
  import { DAY_NAMES, MEASURE_LABELS } from '../lib/tasks';

  let { form = $bindable(), allowParts = false }: { form: TaskFieldsForm; allowParts?: boolean } = $props();

  const kinds = Object.entries(MEASURE_LABELS) as [MeasureKind, string][];
  function toggleDay(d: number) {
    form.weekdays = form.weekdays.includes(d) ? form.weekdays.filter((x) => x !== d) : [...form.weekdays, d].sort();
  }
  const addPart = () => (form.parts = [...form.parts, { id: '', title: '', measure: blankMeasure() }]);
  const removePart = (i: number) => (form.parts = form.parts.filter((_, j) => j !== i));
  function move(i: number, by: number) {
    const ps = [...form.parts]; const [p] = ps.splice(i, 1); ps.splice(i + by, 0, p); form.parts = ps;
  }
  /** Sensible "which way is better" when the kind changes: shorter times (a 1 km run), more of the rest. */
  function kindChanged(m: MeasureForm) { m.better = m.kind === 'time' ? 'lower' : 'higher'; }
</script>

{#snippet measureFields(m: MeasureForm, label: string)}
  <label>{label}
    <select bind:value={m.kind} onchange={() => kindChanged(m)}>
      <option value="">Nothing, just tick it off</option>
      {#each kinds as [k, l] (k)}<option value={k}>{l}</option>{/each}
    </select>
  </label>
  {#if m.kind}
    {#if m.kind === 'number'}<label>Unit <input bind:value={m.unit} maxlength="20" required placeholder="e.g. laps, floors, cm" /></label>{/if}
    <label>Better is
      <select bind:value={m.better}><option value="higher">Higher (more, longer)</option><option value="lower">Lower (faster, fewer)</option></select>
    </label>
    <label>Timer (optional, seconds)
      <input type="number" min="5" max="3600" step="5" bind:value={m.timer} placeholder={m.kind === 'time' ? 'none: a stopwatch' : 'none'} />
    </label>
  {/if}
{/snippet}

<div class="form-grid">
  <label>Starts <input type="date" bind:value={form.date} required /></label>
  <label>Repeat
    <select bind:value={form.repeat}>
      <option value="ONCE">Once</option><option value="DAILY">Every day</option><option value="WEEKDAYS">Weekdays</option>
      <option value="WEEKLY">Once a week (any day that week)</option><option value="DAYS">On chosen days</option>
    </select>
  </label>
  {#if form.repeat !== 'ONCE'}<label>Until (optional) <input type="date" bind:value={form.until} min={form.date} /></label>{/if}
  {#if !form.parts.length}{@render measureFields(form.measure, 'Member records')}{/if}
</div>
{#if form.repeat === 'DAYS'}
  <fieldset class="days"><legend class="lbl">Days</legend>
    {#each DAY_NAMES as d, i (d)}
      <label class="day"><input type="checkbox" checked={form.weekdays.includes(i + 1)} onchange={() => toggleDay(i + 1)} /> {d}</label>
    {/each}
  </fieldset>
{/if}
{#if form.repeat === 'WEEKLY'}<p class="small muted hint">It shows all week, from the start date's day of the week, until it's done.</p>{/if}

{#if allowParts}
  <div class="parts">
    <span class="lbl">Parts {form.parts.length ? '' : '(optional: split it into steps, e.g. the exercises of a fitness test)'}</span>
    {#each form.parts as p, i (i)}
      <div class="part">
        <div class="form-grid">
          <label>Part {i + 1} <input bind:value={p.title} maxlength="120" required placeholder="e.g. 1 km run" /></label>
          {@render measureFields(p.measure, 'Records')}
        </div>
        <div class="row">
          {#if i > 0}<button type="button" class="small-btn" onclick={() => move(i, -1)} aria-label={`Move part ${i + 1} up`}>↑</button>{/if}
          {#if i < form.parts.length - 1}<button type="button" class="small-btn" onclick={() => move(i, 1)} aria-label={`Move part ${i + 1} down`}>↓</button>{/if}
          <button type="button" class="small-btn danger" onclick={() => removePart(i)}>Remove part</button>
        </div>
      </div>
    {/each}
    <button type="button" class="small-btn add" onclick={addPart}>Add a part</button>
  </div>
{/if}

<style>
  .days { border: 0; padding: 0; margin: 0; display: flex; gap: 12px; flex-wrap: wrap; align-items: center; }
  .day { display: flex; gap: 4px; align-items: center; font-size: 0.9rem; }
  .lbl { font-size: 0.85rem; color: var(--text-secondary); }
  .hint { margin: 0; }
  .parts { display: grid; gap: 8px; }
  .part { border: 1px solid var(--border); border-radius: 8px; padding: 10px; display: grid; gap: 8px; }
  .row { display: flex; gap: 8px; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
  .add { justify-self: start; }
</style>
