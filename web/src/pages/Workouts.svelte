<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Workouts (library exercises with sets, reps, weights…) and programs (workouts over weeks). Put
     them on Today as tasks: for yourself, or (coaches) for members and groups. -->
<script lang="ts">
  import { keepDraft } from '../lib/recovery.svelte';
  import { latestOnly } from '../lib/latest';
  import Resource from '../components/Resource.svelte';
  import { focusFirstField } from '../lib/focus';
  import { intlLocale, t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { distanceUnit, num as formatNumber, fromKg, toKg, todayIn, weightUnit } from '../lib/format';
  import { session, tz, type PersonRef } from '../lib/session.svelte';
  import { route, go } from '../lib/router.svelte';
  import { dayNames, type Group } from '../lib/tasks';
  import { equipmentLabel, type ExerciseSummary, type ExerciseView } from '../lib/exercises';
  import {
    MAX_ITEMS, MAX_WEEKS, closestWeight, newProgram, newWorkout, step, targetText,
    type Program, type ProgramView, type Workout, type WorkoutItem, type WorkoutView,
  } from '../lib/workouts';
  import AudiencePicker from '../components/AudiencePicker.svelte';
  import ExercisePicker from '../components/ExercisePicker.svelte';

  const staff = $derived(!!session.me?.isStaff);
  const units = $derived(session.settings?.units ?? 'METRIC');
  const wUnit = $derived(weightUnit(units));
  const dUnit = $derived(distanceUnit(units));
  const M_PER = $derived(units === 'IMPERIAL' ? 1609.344 : 1000);
  const tab = $derived(route.params.get('tab') === 'programs' ? 'programs' : 'workouts');
  const myKinds = $derived(new Set((session.settings?.equipment ?? []).map((e) => e.kind)));

  let workouts = $state<WorkoutView[] | null>(null);
  let programs = $state<ProgramView[] | null>(null);
  let members = $state<PersonRef[]>([]);
  let groups = $state<Group[]>([]);
  let coaches = $state<PersonRef[]>([]);
  let error = $state('');
  let notice = $state('');
  let busy = $state(false);

  const gate = latestOnly();
  async function load() {
    const run = gate.start();
    try {
      const data = await Promise.all([api.get<WorkoutView[]>('/workouts'), api.get<ProgramView[]>('/programs')]);
      if (gate.stale(run)) return;
      [workouts, programs] = data;
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : t('workouts.couldNotLoad'); }
  }
  load();

  async function act<T>(fn: () => Promise<T>, done?: string): Promise<T | null> {
    if (busy) return null;
    busy = true; error = ''; notice = '';
    try { const r = await fn(); await load(); if (done) notice = done; return r; }
    catch (e) { error = e instanceof Error ? e.message : t('common.somethingWrong'); return null; }
    finally { busy = false; }
  }

  // ---- writing a workout ----

  /** Form values in the reader's units; `kinds` is what the exercise needs, when known. */
  interface ItemForm {
    exerciseId: string | null; name: string; sets: number | null; reps: string; weight: number | null; seconds: number | null;
    distance: number | null; rest: number | null; note: string; kinds: string[] | null;
  }
  let editingW = $state<{ id: string | null; name: string; description: string; items: ItemForm[] } | null>(null);

  const r1 = (v: number) => Math.round(v * 100) / 100;
  function toForm(i: WorkoutItem): ItemForm {
    const tg = i.target ?? {};
    return {
      exerciseId: i.exerciseId ?? null, name: i.name, sets: tg.sets ?? null, reps: tg.reps ?? '',
      weight: tg.weightKg != null ? r1(fromKg(tg.weightKg, units)) : null, seconds: tg.seconds ?? null,
      distance: tg.distanceM != null ? r1(tg.distanceM / M_PER) : null, rest: tg.restSeconds ?? null, note: i.note ?? '', kinds: null,
    };
  }
  const num = (v: number | null | undefined) => (v == null || Number.isNaN(v) || v === 0 ? null : v);
  function fromForm(f: ItemForm): WorkoutItem {
    const w = num(f.weight), d = num(f.distance);
    return {
      exerciseId: f.exerciseId, name: f.name.trim(), note: f.note.trim() || null,
      target: {
        sets: num(f.sets), reps: f.reps.trim() || null, weightKg: w != null ? Math.round(toKg(w, units) * 1000) / 1000 : null,
        seconds: num(f.seconds), distanceM: d != null ? Math.round(d * M_PER) : null, restSeconds: num(f.rest),
      },
    };
  }

  function startNewWorkout() { editingW = { id: null, ...newWorkout(), items: [] }; notice = ''; }
  function startEditWorkout(v: WorkoutView) {
    editingW = { id: v.id, name: v.workout.name, description: v.workout.description, items: v.workout.items.map(toForm) };
    notice = '';
    // What each exercise needs, for "closest weight you have".
    for (const f of editingW.items) {
      if (!f.exerciseId) continue;
      const id = f.exerciseId;
      api.get<ExerciseView>(`/exercises/${id}`).then((e) => {
        editingW?.items.filter((x) => x.exerciseId === id).forEach((x) => (x.kinds = e.exercise.equipment));
      }).catch((e) => { if (editingW?.id === v.id) error = e.message; });
    }
  }
  function addExercise(e: ExerciseSummary) {
    editingW?.items.push({ exerciseId: e.id, name: e.name, sets: 3, reps: '', weight: null, seconds: null, distance: null, rest: null, note: '', kinds: e.equipment });
  }
  function addStep() {
    editingW?.items.push({ exerciseId: null, name: '', sets: null, reps: '', weight: null, seconds: null, distance: null, rest: null, note: '', kinds: [] });
  }
  function move(i: number, by: number) {
    if (!editingW) return;
    const j = i + by;
    if (j < 0 || j >= editingW.items.length) return;
    const [x] = editingW.items.splice(i, 1);
    editingW.items.splice(j, 0, x);
  }
  async function saveWorkout(e: SubmitEvent) {
    e.preventDefault();
    if (!editingW) return;
    const { id } = editingW;
    const body: Workout = { name: editingW.name.trim(), description: editingW.description.trim(), items: $state.snapshot(editingW.items).map(fromForm) };
    if (await act(() => (id ? api.put(`/workouts/${id}`, body) : api.post('/workouts', body)), t('workouts.saved'))) editingW = null;
  }
  async function removeWorkout(v: WorkoutView) {
    if (!confirm(t('workouts.confirmDelete', { name: v.workout.name }))) return;
    await act(() => api.del(`/workouts/${v.id}`), t('workouts.deleted'));
  }

  /** The weight closest to the target among the reader's equipment the exercise uses. */
  function closest(f: ItemForm): string {
    if (!f.weight || !f.kinds?.length) return '';
    const kg = toKg(f.weight, units);
    for (const k of f.kinds) {
      const c = closestWeight(session.settings?.equipment ?? [], k, kg);
      if (c != null && Math.abs(c - kg) > 0.01) return t('workouts.closestYouHave', { v: r1(fromKg(c, units)), unit: wUnit, what: equipmentLabel(k).toLocaleLowerCase(intlLocale()) });
    }
    return '';
  }

  // ---- writing a program ----

  /** [inc]: the weekly increase in the reader's units (0: none). */
  let editingP = $state<{ id: string | null; program: Program; inc: number | null; every: number } | null>(null);
  let weekIdx = $state(0);
  function startNewProgram() { editingP = { id: null, program: newProgram(), inc: null, every: 1 }; weekIdx = 0; notice = ''; }
  function startEditProgram(v: ProgramView) {
    const g = v.program.progression;
    editingP = {
      id: v.id, program: structuredClone($state.snapshot(v.program)) as Program,
      inc: g?.weightKg ? r1(fromKg(g.weightKg, units)) : null, every: g?.everyWeeks ?? 1,
    };
    weekIdx = 0; notice = '';
  }
  const progressionOf = (e: { inc: number | null; every: number }) => {
    const inc = num(e.inc);
    return inc != null && inc > 0 ? { weightKg: Math.round(toKg(inc, units) * 1000) / 1000, everyWeeks: Math.max(1, Math.min(12, Math.round(e.every) || 1)) } : null;
  };
  /** "+2.5 kg every week". */
  function progressionText(g: Program['progression']): string {
    if (!g || !(g.weightKg > 0)) return '';
    const v = r1(fromKg(g.weightKg, units));
    return g.everyWeeks > 1 ? t('workouts.progressionEveryN', { v, unit: wUnit, count: g.everyWeeks }) : t('workouts.progressionWeekly', { v, unit: wUnit });
  }
  function setWeeks(count: number) {
    if (!editingP) return;
    const p = editingP.program;
    const n = Math.max(1, Math.min(MAX_WEEKS, Math.round(count) || 1));
    if (p.weeks.slice(n).some((w) => w.days.length) && !confirm(t('workouts.confirmDropWeeks', { count: p.weeks.length - n }))) return;
    p.weeks = n <= p.weeks.length ? p.weeks.slice(0, n) : [...p.weeks, ...Array.from({ length: n - p.weeks.length }, () => ({ days: [] }))];
    weekIdx = Math.min(weekIdx, n - 1);
  }
  const workoutsOn = (p: Program, week: number, day: number) => p.weeks[week]?.days.filter((d) => d.weekday === day).map((d) => d.workoutId) ?? [];
  function addToDay(week: number, day: number, workoutId: string) {
    const w = editingP!.program.weeks[week];
    if (!workoutId || w.days.some((d) => d.weekday === day && d.workoutId === workoutId)) return;
    // Stable: a day's workouts keep the order they were added in.
    w.days = [...w.days, { weekday: day, workoutId }].map((d, i) => ({ d, i })).sort((a, b) => a.d.weekday - b.d.weekday || a.i - b.i).map((x) => x.d);
  }
  function removeFromDay(week: number, day: number, workoutId: string) {
    const w = editingP!.program.weeks[week];
    w.days = w.days.filter((d) => !(d.weekday === day && d.workoutId === workoutId));
  }
  /** Which weeks are lighter stays as it is: copying a deload week would stop every increase. */
  function copyWeekToAll() {
    if (!editingP) return;
    const src = $state.snapshot(editingP.program.weeks[weekIdx]);
    if (editingP.program.weeks.some((w, i) => i !== weekIdx && w.days.length) && !confirm(t('workouts.confirmCopyWeek'))) return;
    editingP.program.weeks = editingP.program.weeks.map((w, i) => (i === weekIdx ? w : { ...structuredClone(src), deload: w.deload }));
  }
  async function saveProgram(e: SubmitEvent) {
    e.preventDefault();
    if (!editingP) return;
    const { id } = editingP;
    const p = $state.snapshot(editingP.program) as Program;
    const progression = progressionOf(editingP);
    const body: Program = {
      ...p, name: p.name.trim(), description: p.description.trim(), progression,
      weeks: p.weeks.map((w) => ({ ...w, note: w.note?.trim() || null, deload: !!progression && !!w.deload })),
    };
    if (await act(() => (id ? api.put(`/programs/${id}`, body) : api.post('/programs', body)), t('workouts.programSaved'))) editingP = null;
  }
  async function removeProgram(v: ProgramView) {
    if (!confirm(t('workouts.confirmDeleteProgram', { name: v.program.name }))) return;
    await act(() => api.del(`/programs/${v.id}`), t('workouts.deleted'));
  }
  /** "Legs 12 → 16 kg" lines: how the weights go over the program. */
  function weightRange(p: Program): string {
    const last = step(p, p.weeks.length - 1);
    if (!last || !p.progression) return '';
    const parts: string[] = [];
    for (const id of new Set(p.weeks.flatMap((w) => w.days.map((d) => d.workoutId)))) {
      const w = workouts?.find((x) => x.id === id)?.workout;
      const item = w?.items.find((i) => i.target?.weightKg);
      if (!w || !item?.target.weightKg) continue;
      const from = item.target.weightKg, to = Math.min(500, from + p.progression.weightKg * last);
      parts.push(t('workouts.weightRange', { name: item.name, from: r1(fromKg(from, units)), to: r1(fromKg(to, units)), unit: wUnit }));
    }
    return parts.join(' · ');
  }
  const nameOf = (id: string) => workouts?.find((w) => w.id === id)?.workout.name ?? t('workouts.missing');
  const sessions = (p: Program) => p.weeks.reduce((a, w) => a + w.days.length, 0);

  // ---- giving a copy (coaches) ----

  let giving = $state<{ kind: 'workout' | 'program'; id: string; to: string } | null>(null);
  const canGive = $derived(staff && (members.length + coaches.length > 0));
  const personName = (p: PersonRef) => p.displayName || p.email;
  async function give() {
    const g = giving;
    if (!g?.to) return;
    const who = [...members, ...coaches].find((p) => p.id === g.to);
    if (await act(() => api.post(`/${g.kind}s/${g.id}/give`, { userId: g.to }), t('workouts.given', { name: who ? personName(who) : '' }))) giving = null;
  }

  // ---- putting on Today ----

  let assigning = $state<{
    kind: 'workout' | 'program'; id: string; date: string; repeat: 'ONCE' | 'DAYS'; weekdays: number[]; until: string;
    memberIds: string[]; groupIds: string[];
  } | null>(null);
  function startAssign(kind: 'workout' | 'program', id: string) {
    assigning = { kind, id, date: todayIn(tz()), repeat: 'ONCE', weekdays: [], until: '', memberIds: [], groupIds: [] };
    notice = ''; error = '';
  }
  async function assign(e: SubmitEvent) {
    e.preventDefault();
    const a = assigning;
    if (!a) return;
    const who = { memberIds: a.memberIds, groupIds: a.groupIds };
    const body = a.kind === 'program'
      ? { startDate: a.date, ...who }
      : { date: a.date, repeat: a.repeat, weekdays: a.repeat === 'DAYS' ? a.weekdays : [], until: (a.repeat === 'DAYS' && a.until) || null, ...who };
    const forOthers = a.memberIds.length + a.groupIds.length > 0;
    const r = await act(() => api.post<{ tasks: number }>(`/${a.kind}s/${a.id}/assign`, body));
    if (r) {
      notice = forOthers ? t('workouts.assignedOthers', { count: r.tasks }) : t('workouts.assignedMine', { count: r.tasks });
      assigning = null;
    }
  }
  /** What a workout needs that the reader hasn't listed (for their own Today). */
  const missing = (v: WorkoutView) => v.equipment.filter((k) => !myKinds.has(k));
  const needsLine = (v: WorkoutView) => (v.equipment.length ? v.equipment.map(equipmentLabel).join(', ') : t('exercises.bodyweight'));

  keepDraft('Workouts', () => editingW || editingP || assigning || giving ? { editingW, editingP, weekIdx, assigning, giving } : undefined, (draft) => {
    ({ editingW, editingP, weekIdx, assigning, giving } = draft);
  });
</script>

{#if session.me?.isStaff}
  <Resource read={() => api.get<PersonRef[]>('/coach/members')} apply={(m) => { members = m; }} />
  <Resource read={() => api.get<Group[]>('/coach/groups')} apply={(g) => { groups = g; }} />
  <Resource read={() => api.get<PersonRef[]>('/coach/coaches')} apply={(c) => { coaches = c.filter((x) => x.id !== session.me?.userId); }} />
{/if}

{#snippet giveRow(kind: 'workout' | 'program', id: string)}
  {#if giving?.kind === kind && giving.id === id}
    <div class="row give">
      <select bind:value={giving.to} aria-label={t('workouts.giveTo')}>
        <option value="">{t('workouts.choosePerson')}</option>
        {#if members.length}<optgroup label={t('workouts.yourMembers')}>{#each members as m}<option value={m.id}>{personName(m)}</option>{/each}</optgroup>{/if}
        {#if coaches.length}<optgroup label={t('workouts.otherCoaches')}>{#each coaches as c}<option value={c.id}>{personName(c)}</option>{/each}</optgroup>{/if}
      </select>
      <button class="primary" disabled={busy || !giving.to} onclick={give}>{t('workouts.give')}</button>
      <button onclick={() => (giving = null)}>{t('common.cancel')}</button>
    </div>
    {#if kind === 'program'}<p class="small muted">{t('workouts.giveProgramHint')}</p>{/if}
  {/if}
{/snippet}

{#snippet assignForm(kind: 'workout' | 'program', id: string, missingKinds: string[])}
  {#if assigning && assigning.kind === kind && assigning.id === id}
    {@const a = assigning}
    <form class="assign" onsubmit={assign}>
      <div class="row">
        <label class="small">{kind === 'program' ? t('workouts.startOn') : t('workouts.on')}<input type="date" bind:value={a.date} required /></label>
        {#if kind === 'workout'}
          <label class="small">{t('workouts.repeat')}
            <select bind:value={a.repeat}>
              <option value="ONCE">{t('workouts.once')}</option>
              <option value="DAYS">{t('workouts.everyWeek')}</option>
            </select>
          </label>
          {#if a.repeat === 'DAYS'}
            <label class="small">{t('workouts.until')}<input type="date" bind:value={a.until} min={a.date} /></label>
          {/if}
        {/if}
      </div>
      {#if kind === 'workout' && a.repeat === 'DAYS'}
        <fieldset class="weekdays">
          <legend class="small">{t('workouts.onDays')}</legend>
          {#each dayNames() as d, i}
            <label class="small"><input type="checkbox" checked={a.weekdays.includes(i + 1)} onchange={() => (a.weekdays = a.weekdays.includes(i + 1) ? a.weekdays.filter((x) => x !== i + 1) : [...a.weekdays, i + 1].sort())} />{d}</label>
          {/each}
        </fieldset>
      {/if}
      {#if staff}
        <AudiencePicker {members} {groups} bind:memberIds={a.memberIds} bind:groupIds={a.groupIds} label={t('workouts.forWho')} />
        <p class="small muted">{a.memberIds.length + a.groupIds.length ? t('workouts.forThem') : t('workouts.forMe')}</p>
      {/if}
      {#if missingKinds.length && !(a.memberIds.length + a.groupIds.length)}
        <p class="small warn-text">{t('workouts.youHavent', { list: missingKinds.map(equipmentLabel).join(', ') })} <a href="#/exercises?tab=equipment">{t('workouts.editEquipment')}</a></p>
      {/if}
      <div class="row end">
        <button type="button" onclick={() => (assigning = null)}>{t('common.cancel')}</button>
        <button class="primary" disabled={busy || !a.date || (a.repeat === 'DAYS' && kind === 'workout' && !a.weekdays.length)}>{t('workouts.putOnToday')}</button>
      </div>
    </form>
  {/if}
{/snippet}

<div class="spread head">
  <h1>{t('workouts.title')}</h1>
  {#if !editingW && !editingP}
    {#if tab === 'workouts'}<button class="primary" onclick={startNewWorkout}>{t('workouts.newWorkout')}</button>
    {:else}<button class="primary" onclick={startNewProgram} disabled={!workouts?.length}>{t('workouts.newProgram')}</button>{/if}
  {/if}
</div>
<p class="muted">{staff ? t('workouts.introCoach') : t('workouts.intro')}</p>
{#if !editingW && !editingP}
  <div class="tabs" role="group" aria-label={t('workouts.title')}>
    <button aria-pressed={tab === 'workouts'} class:active={tab === 'workouts'} onclick={() => go('workouts')}>{t('workouts.tabWorkouts')}</button>
    <button aria-pressed={tab === 'programs'} class:active={tab === 'programs'} onclick={() => go('workouts', { tab: 'programs' })}>{t('workouts.tabPrograms')}</button>
  </div>
{/if}
{#if error}<p class="error" role="alert">{error} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.reload')}</button></p>{/if}
<p class="ok" role="status" class:sr-only={!notice}>{#if notice}{notice} <a href="#/today">{t('workouts.seeToday')}</a>{/if}</p>

{#if editingW}
  {@const w = editingW}
  <form class="card editor" onsubmit={saveWorkout} use:focusFirstField>
    <h2>{w.id ? t('workouts.editWorkout') : t('workouts.newWorkout')}</h2>
    <label>{t('workouts.name')}<input bind:value={w.name} maxlength="100" required /></label>
    <label>{t('workouts.description')}<textarea bind:value={w.description} rows="2" maxlength="2000" placeholder={t('workouts.descriptionHint')}></textarea></label>
    <h3>{t('workouts.exercises')}</h3>
    {#each w.items as f, i}
      <fieldset class="item">
        <legend class="sr-only">{f.name || t('workouts.step')}</legend>
        <div class="spread">
          {#if f.exerciseId}
            <a class="name standalone" href={`#/exercises?id=${f.exerciseId}`} target="_blank" rel="noopener">{formatNumber(i + 1)}. {f.name}</a>
          {:else}
            <label class="grow">{t('workouts.stepName')}<input bind:value={f.name} maxlength="120" required placeholder={t('workouts.stepHint')} /></label>
          {/if}
          <span class="row tools">
            <button type="button" class="icon" aria-label={t('workouts.moveUp')} disabled={i === 0} onclick={() => move(i, -1)}>↑</button>
            <button type="button" class="icon" aria-label={t('workouts.moveDown')} disabled={i === w.items.length - 1} onclick={() => move(i, 1)}>↓</button>
            <button type="button" class="icon danger" aria-label={t('workouts.removeItem', { name: f.name })} onclick={() => w.items.splice(i, 1)}>✕</button>
          </span>
        </div>
        <div class="fields">
          <label class="small">{t('workouts.setsLabel')}<input type="number" min="1" max="20" bind:value={f.sets} /></label>
          <label class="small">{t('workouts.repsLabel')}<input bind:value={f.reps} maxlength="20" placeholder={`${formatNumber(8)}–${formatNumber(12)}`} /></label>
          <label class="small">{t('workouts.weight', { unit: wUnit })}<input type="number" min="0" step="any" bind:value={f.weight} /></label>
          <label class="small">{t('workouts.time')}<input type="number" min="0" max="36000" bind:value={f.seconds} /></label>
          <label class="small">{t('workouts.distance', { unit: dUnit })}<input type="number" min="0" step="any" bind:value={f.distance} /></label>
          <label class="small">{t('workouts.restLabel')}<input type="number" min="0" max="3600" bind:value={f.rest} /></label>
        </div>
        {#if closest(f)}<p class="small muted">{closest(f)}</p>{/if}
        <input class="note" bind:value={f.note} maxlength="500" placeholder={t('workouts.noteHint')} aria-label={t('workouts.note')} />
      </fieldset>
    {:else}
      <p class="small muted">{t('workouts.noExercises')}</p>
    {/each}
    {#if w.items.length < MAX_ITEMS}
      <ExercisePicker onpick={addExercise} />
      <p><button type="button" class="small-btn" onclick={addStep}>{t('workouts.addStep')}</button></p>
    {/if}
    <div class="row end">
      <button type="button" onclick={() => (editingW = null)}>{t('common.cancel')}</button>
      <button class="primary" disabled={busy || !w.name.trim() || !w.items.length}>{t('common.save')}</button>
    </div>
  </form>
{:else if editingP}
  {@const p = editingP.program}
  <form class="card editor" onsubmit={saveProgram} use:focusFirstField>
    <h2>{editingP.id ? t('workouts.editProgram') : t('workouts.newProgram')}</h2>
    <label>{t('workouts.name')}<input bind:value={p.name} maxlength="100" required /></label>
    <label>{t('workouts.description')}<textarea bind:value={p.description} rows="2" maxlength="2000"></textarea></label>
    <label class="weeks">{t('workouts.weeks')}<input type="number" min="1" max={MAX_WEEKS} value={p.weeks.length} onchange={(e) => setWeeks(+(e.currentTarget as HTMLInputElement).value)} /></label>
    {#if p.weeks.length > 1}
      <div class="tabs weektabs" role="group" aria-label={t('workouts.weeks')}>
        {#each p.weeks as wk, i}
          <button type="button" aria-pressed={i === weekIdx} class:active={i === weekIdx} onclick={() => (weekIdx = i)}>
            {t('workouts.weekN', { n: i + 1 })}{#if wk.days.length}<span class="dot" aria-hidden="true"></span>{/if}
          </button>
        {/each}
      </div>
    {/if}
    <div class="days">
      {#each dayNames() as d, i}
        {@const on = workoutsOn(p, weekIdx, i + 1)}
        <div class="day" role="group" aria-label={d}>
          <span class="dname">{d}</span>
          <div class="dlist">
            {#each on as id}
              <span class="chip">{nameOf(id)}<button type="button" class="x" aria-label={t('workouts.removeFromDay', { name: nameOf(id), day: d })} onclick={() => removeFromDay(weekIdx, i + 1, id)}>✕</button></span>
            {:else}
              <span class="small muted">{t('workouts.rest_day')}</span>
            {/each}
            {#if (workouts ?? []).some((v) => !on.includes(v.id))}
              <select value="" aria-label={t('workouts.addOnDay', { day: d })} onchange={(e) => { const el = e.currentTarget as HTMLSelectElement; addToDay(weekIdx, i + 1, el.value); el.value = ''; }}>
                <option value="">{t('workouts.addWorkout')}</option>
                {#each (workouts ?? []).filter((v) => !on.includes(v.id)) as v}<option value={v.id}>{v.workout.name}</option>{/each}
              </select>
            {/if}
          </div>
        </div>
      {/each}
    </div>
    <label class="small">{t('workouts.weekNote')}<input bind:value={p.weeks[weekIdx].note} maxlength="500" /></label>
    {#if progressionOf(editingP) && weekIdx > 0}
      <label class="small check"><input type="checkbox" checked={!!p.weeks[weekIdx].deload} onchange={(e) => (p.weeks[weekIdx].deload = (e.currentTarget as HTMLInputElement).checked)} />{t('workouts.deload')}</label>
    {/if}
    {#if p.weeks.length > 1}<p><button type="button" class="small-btn" onclick={copyWeekToAll}>{t('workouts.copyWeek')}</button></p>{/if}
    <fieldset class="progress">
      <legend>{t('workouts.progression')}</legend>
      <div class="row">
        <label class="small">{t('workouts.addWeight', { unit: wUnit })}<input type="number" min="0" max={units === 'IMPERIAL' ? 55 : 25} step="any" bind:value={editingP.inc} /></label>
        <label class="small">{t('workouts.everyWeeks')}<input type="number" min="1" max="12" bind:value={editingP.every} /></label>
      </div>
      <p class="small muted">{progressionOf(editingP) && weekIdx === 0 ? t('workouts.progressionFirst') : progressionOf(editingP) ? t('workouts.progressionHint', { week: weekIdx + 1, v: r1((num(editingP.inc) ?? 0) * step({ ...p, progression: progressionOf(editingP) }, weekIdx)), unit: wUnit }) : t('workouts.progressionOff')}</p>
    </fieldset>
    <p class="small muted">{t('workouts.programHint')}</p>
    <div class="row end">
      <button type="button" onclick={() => (editingP = null)}>{t('common.cancel')}</button>
      <button class="primary" disabled={busy || !p.name.trim() || !sessions(p)}>{t('common.save')}</button>
    </div>
  </form>
{:else if tab === 'workouts'}
  {#if workouts && !workouts.length}
    <p class="muted">{t('workouts.none')}</p>
  {:else if workouts}
    <div class="list">
      {#each workouts as v (v.id)}
        <article class="card">
          <div class="spread"><h2>{v.workout.name}</h2></div>
          <p class="small muted">{[t('workouts.exerciseCount', { count: v.workout.items.length }), needsLine(v)].join(' · ')}</p>
          {#if v.workout.description}<p class="desc">{v.workout.description}</p>{/if}
          <ol class="items">
            {#each v.workout.items as item}
              {@const target = targetText(item.target, units)}
              <li>
                {#if item.exerciseId}<a class:standalone={!target && !item.note} href={`#/exercises?id=${item.exerciseId}`}>{item.name}</a>{:else}{item.name}{/if}
                {#if target}<span class="small muted">{' · '}{target}</span>{/if}
                {#if item.note}<span class="small muted">{' · '}{item.note}</span>{/if}
              </li>
            {/each}
          </ol>
          {@render assignForm('workout', v.id, missing(v))}
          {#if !(assigning?.kind === 'workout' && assigning.id === v.id)}
            <div class="row acts">
              <button class="primary" onclick={() => startAssign('workout', v.id)}>{t('workouts.putOnToday')}</button>
              <button onclick={() => startEditWorkout(v)}>{t('common.edit')}</button>
              {#if canGive && !(giving?.kind === 'workout' && giving.id === v.id)}<button onclick={() => (giving = { kind: 'workout', id: v.id, to: '' })}>{t('workouts.giveCopy')}</button>{/if}
              <button class="danger" disabled={busy} onclick={() => removeWorkout(v)}>{t('common.delete')}</button>
            </div>
            {@render giveRow('workout', v.id)}
          {/if}
        </article>
      {/each}
    </div>
  {:else}
    {#if !error}<p class="muted">{t('common.loading')}</p>{/if}
  {/if}
{:else}
  {#if programs && !programs.length}
    <p class="muted">{workouts?.length ? t('workouts.noPrograms') : t('workouts.programsNeedWorkouts')}</p>
  {:else if programs}
    <div class="list">
      {#each programs as v (v.id)}
        {@const p = v.program}
        <article class="card">
          <h2>{p.name}</h2>
          <p class="small muted">{[t('workouts.weekCount', { count: p.weeks.length }), t('workouts.sessionCount', { count: sessions(p) }), progressionText(p.progression)].filter(Boolean).join(' · ')}</p>
          {#if weightRange(p)}<p class="small muted">{weightRange(p)}</p>{/if}
          {#if p.description}<p class="desc">{p.description}</p>{/if}
          <details>
            <summary class="small">{t('workouts.showWeeks')}</summary>
            {#each p.weeks as wk, i}
              <p class="small"><strong>{t('workouts.weekN', { n: i + 1 })}:</strong>{' '}{wk.days.length ? wk.days.map((d) => `${dayNames()[d.weekday - 1]} ${nameOf(d.workoutId)}`).join(', ') : t('workouts.restWeek')}{wk.deload && p.progression ? ` · ${t('workouts.deloadShort')}` : ''}{wk.note ? ` · ${wk.note}` : ''}</p>
            {/each}
          </details>
          {@render assignForm('program', v.id, [])}
          {#if !(assigning?.kind === 'program' && assigning.id === v.id)}
            <div class="row acts">
              <button class="primary" onclick={() => startAssign('program', v.id)}>{t('workouts.start')}</button>
              <button onclick={() => startEditProgram(v)}>{t('common.edit')}</button>
              {#if canGive && !(giving?.kind === 'program' && giving.id === v.id)}<button onclick={() => (giving = { kind: 'program', id: v.id, to: '' })}>{t('workouts.giveCopy')}</button>{/if}
              <button class="danger" disabled={busy} onclick={() => removeProgram(v)}>{t('common.delete')}</button>
            </div>
            {@render giveRow('program', v.id)}
          {/if}
        </article>
      {/each}
    </div>
  {:else}
    {#if !error}<p class="muted">{t('common.loading')}</p>{/if}
  {/if}
{/if}

<style>
  .head { align-items: center; }
  .tabs { display: flex; gap: 4px; flex-wrap: wrap; border-bottom: 1px solid var(--border); margin-bottom: 12px; }
  .tabs button { border: 0; background: none; padding: 6px 10px; border-radius: 6px 6px 0 0; cursor: pointer; color: var(--text-secondary); font: inherit; }
  .tabs button.active { color: var(--text-primary); background: var(--surface-2); font-weight: 600; }
  .tabs .dot { display: inline-block; width: 6px; height: 6px; border-radius: 50%; background: var(--accent); margin-left: 5px; vertical-align: middle; }
  .list { display: grid; gap: 12px; }
  .list h2 { margin: 0; font-size: 1.1rem; }
  .desc { margin: 6px 0; }
  .items { margin: 6px 0; padding-left: 1.4em; display: grid; gap: 3px; }
  .acts { margin-top: 8px; }
  .editor { display: grid; gap: 10px; container-type: inline-size; }
  .editor > label { display: grid; gap: 4px; }
  .editor h3 { font-size: 1rem; margin: 6px 0 0; }
  .item { border: 1px solid var(--border); border-radius: 10px; padding: 8px 12px 10px; margin: 0; display: grid; gap: 6px; }
  .item .name { font-weight: 600; }
  .item .grow { display: grid; gap: 2px; flex: 1 1 200px; }
  .tools { gap: 4px; }
  .icon { padding: 2px 8px; }
  .fields { display: grid; grid-template-columns: repeat(6, minmax(0, 1fr)); gap: 6px; }
  .fields label { display: grid; gap: 2px; }
  .fields input { width: 100%; min-width: 0; }
  @container (max-width: 560px) { .fields { grid-template-columns: repeat(3, minmax(0, 1fr)); } }
  .note { width: 100%; }
  .small-btn { padding: 3px 10px; font-size: 0.85rem; }
  .weeks { max-width: 160px; }
  .days { display: grid; grid-template-columns: repeat(7, minmax(0, 1fr)); gap: 6px; }
  .day { display: grid; gap: 4px; font-size: 0.85rem; align-content: start; }
  .dname { font-weight: 600; }
  .dlist { display: grid; gap: 4px; }
  .day select { width: 100%; min-width: 0; }
  .chip { display: flex; align-items: center; justify-content: space-between; gap: 4px; padding: 2px 4px 2px 8px; border-radius: 6px; background: var(--surface-2); overflow-wrap: anywhere; }
  .chip .x { border: 0; background: none; padding: 0 4px; cursor: pointer; color: var(--text-secondary); font: inherit; }
  @container (max-width: 560px) { .days { grid-template-columns: 1fr; } .day { grid-template-columns: 4em 1fr; align-items: start; } }
  .progress { border: 1px solid var(--border); border-radius: 10px; padding: 8px 12px; margin: 0; display: grid; gap: 6px; }
  .progress legend { font-weight: 600; padding: 0 4px; }
  .progress label { display: grid; gap: 2px; max-width: 160px; }
  .check { display: inline-flex !important; gap: 6px; align-items: center; }
  .give { margin-top: 8px; }
  .assign { display: grid; gap: 8px; margin-top: 10px; padding-top: 10px; border-top: 1px solid var(--border); }
  .assign label { display: grid; gap: 2px; }
  .weekdays { border: 0; padding: 0; margin: 0; display: flex; flex-wrap: wrap; gap: 8px; }
  .weekdays legend { padding: 0; margin-bottom: 2px; }
  .weekdays label { display: inline-flex; gap: 4px; align-items: center; }
  .end { justify-content: flex-end; }
  .warn-text { color: var(--warning-text); }
</style>
