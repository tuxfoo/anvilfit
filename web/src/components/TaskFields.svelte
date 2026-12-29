<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- The parts of a task form shared by coaches and members: how often it comes round, what result (if any)
     the member records, an optional timer, and (for coaches) parts, e.g. the exercises of a fitness test. -->
<script lang="ts" module>
  import type { Measure, MeasureKind, Repeat, Task, TaskPart } from '../lib/tasks';
  import type { ExerciseTarget } from '../lib/workouts';

  export interface MeasureForm { kind: '' | MeasureKind; unit: string; better: 'higher' | 'lower'; timer: number | null }
  /** exerciseId and target come from a workout and are kept as they are. */
  export interface PartForm { id: string; title: string; measure: MeasureForm; details?: string | null; exerciseId?: string | null; target?: ExerciseTarget | null }
  export interface TaskFieldsForm { repeat: Repeat; weekdays: number[]; date: string; until: string; measure: MeasureForm; parts: PartForm[]; photos: string[]; files: import('../lib/attachments').StoredFile[] }

  export const blankMeasure = (): MeasureForm => ({ kind: '', unit: '', better: 'higher', timer: null });
  export const blankFields = (date: string): TaskFieldsForm => ({ repeat: 'ONCE', weekdays: [], date, until: '', measure: blankMeasure(), parts: [], photos: [], files: [] });

  const toForm = (m?: Measure | null): MeasureForm =>
    m ? { kind: m.kind, unit: m.unit ?? '', better: m.better, timer: m.timerSeconds ?? null } : blankMeasure();
  export const toMeasure = (f: MeasureForm): Measure | null =>
    f.kind ? { kind: f.kind, unit: f.kind === 'number' ? f.unit.trim() : null, better: f.better, timerSeconds: f.timer || null } : null;

  export function fieldsFrom(t: Task): TaskFieldsForm {
    return {
      repeat: t.repeat, weekdays: t.weekdays ?? [], date: t.date, until: t.until ?? '', measure: toForm(t.measure),
      parts: (t.parts ?? []).map((p) => ({ id: p.id, title: p.title, measure: toForm(p.measure), details: p.details, exerciseId: p.exerciseId, target: p.target })),
      photos: t.photos ?? [], files: t.files ?? [],
    };
  }
  /** The fields as the API takes them. */
  export function fieldsBody(f: TaskFieldsForm) {
    return {
      date: f.date, repeat: f.repeat, until: (f.repeat !== 'ONCE' && f.until) || null,
      weekdays: f.repeat === 'DAYS' ? f.weekdays : [],
      measure: f.parts.length ? null : toMeasure(f.measure),
      parts: f.parts.map((p): TaskPart => ({ id: p.id, title: p.title, measure: toMeasure(p.measure), details: p.details ?? null, exerciseId: p.exerciseId ?? null, target: p.target ?? null })),
      photos: f.photos, files: f.files,
    };
  }
</script>

<script lang="ts">
  import { t } from '../lib/i18n.svelte';
  import { dayNames, MEASURE_KINDS, measureLabel } from '../lib/tasks';

  let { form = $bindable(), allowParts = false }: { form: TaskFieldsForm; allowParts?: boolean } = $props();

  const kinds = $derived(MEASURE_KINDS.map((k) => [k, measureLabel(k)] as [MeasureKind, string]));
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
      <option value="">{t('tasks.fields.justTick')}</option>
      {#each kinds as [k, l] (k)}<option value={k}>{l}</option>{/each}
    </select>
  </label>
  {#if m.kind}
    {#if m.kind === 'number'}<label>{t('tasks.fields.unit')} <input bind:value={m.unit} maxlength="20" required placeholder={t('tasks.fields.unitPlaceholder')} /></label>{/if}
    <label>{t('tasks.fields.betterIs')}
      <select bind:value={m.better}><option value="higher">{t('tasks.fields.higher')}</option><option value="lower">{t('tasks.fields.lower')}</option></select>
    </label>
    <label>{t('tasks.fields.timer')}
      <input type="number" min="5" max="3600" step="5" bind:value={m.timer} placeholder={m.kind === 'time' ? t('tasks.fields.timerNoneStopwatch') : t('tasks.fields.timerNone')} />
    </label>
  {/if}
{/snippet}

<div class="form-grid">
  <label>{t('tasks.fields.starts')} <input type="date" bind:value={form.date} required /></label>
  <label>{t('tasks.fields.repeat')}
    <select bind:value={form.repeat}>
      <option value="ONCE">{t('tasks.fields.once')}</option><option value="DAILY">{t('tasks.repeat.daily')}</option><option value="WEEKDAYS">{t('tasks.repeat.weekdays')}</option>
      <option value="WEEKLY">{t('tasks.fields.weeklyAny')}</option><option value="DAYS">{t('tasks.fields.chosenDays')}</option>
    </select>
  </label>
  {#if form.repeat !== 'ONCE'}<label>{t('tasks.fields.until')} <input type="date" bind:value={form.until} min={form.date} /></label>{/if}
  {#if !form.parts.length}{@render measureFields(form.measure, t('tasks.fields.memberRecords'))}{/if}
</div>
{#if form.repeat === 'DAYS'}
  <fieldset class="days"><legend class="lbl">{t('tasks.fields.days')}</legend>
    {#each dayNames() as d, i (i)}
      <label class="day"><input type="checkbox" checked={form.weekdays.includes(i + 1)} onchange={() => toggleDay(i + 1)} /> {d}</label>
    {/each}
  </fieldset>
{/if}
{#if form.repeat === 'WEEKLY'}<p class="small muted hint">{t('tasks.fields.weeklyHint')}</p>{/if}

{#if allowParts}
  <div class="parts">
    <span class="lbl">{t('tasks.fields.parts')} {form.parts.length ? '' : t('tasks.fields.partsHint')}</span>
    {#each form.parts as p, i (i)}
      <div class="part">
        <div class="form-grid">
          <label>{t('tasks.fields.part', { n: i + 1 })} <input bind:value={p.title} maxlength="120" required placeholder={t('tasks.fields.partPlaceholder')} /></label>
          {@render measureFields(p.measure, t('tasks.fields.records'))}
        </div>
        <div class="row">
          {#if i > 0}<button type="button" class="small-btn" onclick={() => move(i, -1)} aria-label={t('tasks.fields.moveUp', { n: i + 1 })}>↑</button>{/if}
          {#if i < form.parts.length - 1}<button type="button" class="small-btn" onclick={() => move(i, 1)} aria-label={t('tasks.fields.moveDown', { n: i + 1 })}>↓</button>{/if}
          <button type="button" class="small-btn danger" onclick={() => removePart(i)}>{t('tasks.fields.removePart')}</button>
        </div>
      </div>
    {/each}
    <button type="button" class="small-btn add" onclick={addPart}>{t('tasks.fields.addPart')}</button>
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
