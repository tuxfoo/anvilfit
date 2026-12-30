<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- The exercise library: search and read it; coaches add their own, copy and adapt bundled ones,
     and choose which ones members see. -->
<script lang="ts">
  import { keepDraft } from '../lib/recovery.svelte';
  import { focusFirstField } from '../lib/focus';
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { num } from '../lib/format';
  import { session } from '../lib/session.svelte';
  import { route, go } from '../lib/router.svelte';
  import Markdown from '../components/Markdown.svelte';
  import EquipmentEditor from '../components/EquipmentEditor.svelte';
  import { videoFor } from '../lib/markdown';
  import {
    CATEGORIES, EQUIPMENT, LEVELS, MUSCLES, categoryLabel, equipmentLabel, isPublicDomain, levelLabel, licenseName,
    licenseUrl, muscleLabel, newExercise, safeUrl,
    type Exercise, type ExercisePage, type ExerciseSummary, type ExerciseView,
  } from '../lib/exercises';

  const PAGE = 50;
  const staff = $derived(!!session.me?.isStaff && !session.viewing);

  // ---- searching ----

  let q = $state('');
  let muscle = $state('');
  let equipment = $state('');
  let category = $state('');
  let level = $state('');
  /** Staff: '' everything, 'false' what members see, 'only' hidden ones. */
  let shown = $state('');
  let ours = $state(false);
  /** Only what my equipment allows. */
  let doable = $state(false);
  const myEquipment = $derived(session.settings?.equipment ?? []);
  const tab = $derived(route.params.get('tab') === 'equipment' ? 'equipment' : 'library');
  let results = $state<ExerciseSummary[] | null>(null);
  let total = $state(0);
  let loading = $state(false);
  let error = $state('');
  let notice = $state('');
  let busy = $state(false);
  let seq = 0;

  function query(offset: number) {
    const p = new URLSearchParams();
    if (q.trim()) p.set('q', q.trim());
    if (muscle) p.set('muscle', muscle);
    if (equipment) p.set('equipment', equipment);
    if (category) p.set('category', category);
    if (level) p.set('level', level);
    if (staff && shown) p.set('hidden', shown);
    if (staff && ours) p.set('custom', 'true');
    if (doable) p.set('doable', 'true');
    p.set('limit', String(PAGE));
    if (offset) p.set('offset', String(offset));
    return `/exercises?${p}`;
  }

  async function search(more = false) {
    const mine = ++seq;
    loading = true; error = '';
    try {
      const page = await api.get<ExercisePage>(query(more ? results?.length ?? 0 : 0));
      if (mine !== seq) return;
      results = more && results ? [...results, ...page.items] : page.items;
      total = page.total;
    } catch (e) {
      if (mine === seq) error = e instanceof Error ? e.message : t('exercises.couldNotLoad');
    } finally {
      if (mine === seq) loading = false;
    }
  }

  // Search as filters change; typing waits for a pause.
  let timer: ReturnType<typeof setTimeout> | undefined;
  $effect(() => {
    void [q, muscle, equipment, category, level, shown, ours, doable];
    clearTimeout(timer);
    timer = setTimeout(() => search(), 250);
    return () => { ++seq; clearTimeout(timer); };
  });
  const filtered = $derived(!!(q.trim() || muscle || equipment || category || level || shown || ours || doable));
  function clearFilters() { q = ''; muscle = ''; equipment = ''; category = ''; level = ''; shown = ''; ours = false; doable = false; }

  // ---- one exercise ----

  const openId = $derived(route.params.get('id'));
  let open = $state<ExerciseView | null>(null);
  let openError = $state('');
  /** What to edit once the page has moved: an exercise's id, or 'new'. */
  let attempt = $state(0);
  let pendingEdit: string | null = null;
  $effect(() => {
    void attempt;
    let live = true;
    const id = openId;
    open = null; openError = ''; editing = null;
    if (!id) {
      if (pendingEdit === 'new') editing = { id: null, ex: newExercise(), aliases: '' };
      pendingEdit = null;
      return;
    }
    api.get<ExerciseView>(`/exercises/${encodeURIComponent(id)}`)
      .then((v) => {
        if (!live) return;
        open = v;
        if (pendingEdit === id) startEdit(v);
        pendingEdit = null;
      })
      .catch((e) => { if (live) openError = e instanceof Error ? e.message : t('exercises.couldNotLoad'); });
    return () => { live = false; };
  });
  const show = (id: string) => go('exercises', { id });
  const back = () => go('exercises');

  async function act<T>(fn: () => Promise<T>, done?: string): Promise<T | null> {
    if (busy) return null;
    busy = true; error = ''; notice = ''; openError = '';
    try { const r = await fn(); if (done) notice = done; return r; }
    catch (e) { openError = e instanceof Error ? e.message : t('common.somethingWrong'); return null; }
    finally { busy = false; }
  }

  async function setPublished(v: ExerciseView, published: boolean) {
    const r = await act(() => api.put<ExerciseView>(`/exercises/${v.id}/published`, { published }), published ? t('exercises.nowShown') : t('exercises.nowHidden'));
    if (r) { open = r; search(); }
  }
  async function copy(v: ExerciseView) {
    const r = await act(() => api.post<ExerciseView>(`/exercises/${v.id}/copy`), t('exercises.copied'));
    if (r) { search(); pendingEdit = r.id; show(r.id); }
  }
  async function remove(v: ExerciseView) {
    if (!confirm(t('exercises.confirmDelete', { name: v.exercise.name }))) return;
    if ((await act(() => api.del(`/exercises/${v.id}`), t('exercises.deleted'))) !== null) { search(); back(); }
  }

  // ---- writing ----

  /** id null: a new exercise. aliases as typed (comma-separated). */
  let editing = $state<{ id: string | null; ex: Exercise; aliases: string } | null>(null);
  function startNew() {
    if (openId) { pendingEdit = 'new'; go('exercises'); }
    else editing = { id: null, ex: newExercise(), aliases: '' };
  }
  function startEdit(v: ExerciseView) {
    editing = { id: v.id, ex: structuredClone($state.snapshot(v.exercise)) as Exercise, aliases: v.exercise.aliases.join(', ') };
  }
  function toggle(list: string[], item: string) {
    const i = list.indexOf(item);
    if (i >= 0) list.splice(i, 1); else list.push(item);
  }
  async function save(e: SubmitEvent) {
    e.preventDefault();
    if (!editing) return;
    const { id } = editing;
    const ex = $state.snapshot(editing.ex) as Exercise;
    ex.aliases = editing.aliases.split(',').map((a) => a.trim()).filter(Boolean);
    ex.video = ex.video?.trim() || null;
    ex.level = ex.level || null;
    const r = await act(() => (id ? api.put<ExerciseView>(`/exercises/${id}`, ex) : api.post<ExerciseView>('/exercises', ex)), t('exercises.saved'));
    if (!r) return;
    editing = null;
    search();
    if (id) open = r; else show(r.id);
  }
  const videoOk = (v: string | null | undefined) => !v?.trim() || (/^https:\/\//.test(v.trim()) && !/\s/.test(v.trim()));

  const summaryLine = (s: { primaryMuscles: string[]; equipment: string[]; category: string }) =>
    [
      s.primaryMuscles.map(muscleLabel).join(', '),
      s.equipment.length ? s.equipment.map(equipmentLabel).join(', ') : t('exercises.bodyweight'),
      s.category !== 'strength' ? categoryLabel(s.category) : '',
    ].filter(Boolean).join(' · ');

  keepDraft(() => 'exercise:' + (openId ?? ''), () => editing ? { editing } : undefined, (draft) => {
    ({ editing } = draft);
  });
</script>

{#snippet chips(list: string[], options: readonly string[], label: (s: string) => string, legend: string)}
  <fieldset class="chips">
    <legend>{legend}</legend>
    {#each options as o}
      <label class="chip" class:on={list.includes(o)}><input type="checkbox" checked={list.includes(o)} onchange={() => toggle(list, o)} />{label(o)}</label>
    {/each}
  </fieldset>
{/snippet}

<div class="spread head">
  <h1>{t('exercises.title')}</h1>
  {#if staff && !editing}<button class="primary" onclick={startNew}>{t('exercises.new')}</button>{/if}
</div>
<p class="muted">{staff ? t('exercises.introCoach') : t('exercises.intro')}</p>
{#if !editing && !openId}
  <div class="tabs" role="group" aria-label={t('exercises.title')}>
    <button aria-pressed={tab === 'library'} class:active={tab === 'library'} onclick={() => go('exercises')}>{t('exercises.tabLibrary')}</button>
    <button aria-pressed={tab === 'equipment'} class:active={tab === 'equipment'} onclick={() => go('exercises', { tab: 'equipment' })}>
      {t('exercises.tabEquipment')}{#if myEquipment.length}<span class="count-badge">{num(myEquipment.length)}</span>{/if}
    </button>
  </div>
{/if}
<p class="ok" role="status" class:sr-only={!notice}>{notice}</p>

{#if tab === 'equipment' && !editing && !openId}
  <EquipmentEditor onsaved={() => search()} />
{:else if editing}
  {@const ex = editing.ex}
  <form class="card editor" onsubmit={save} use:focusFirstField>
    <h2>{editing.id ? t('exercises.editTitle') : t('exercises.newTitle')}</h2>
    {#if openError}<p class="error" role="alert">{openError}{#if !open && !editing} <button type="button" onclick={() => attempt++}>{t('common.retry')}</button>{/if}</p>{/if}
    <label>{t('exercises.name')}<input bind:value={ex.name} maxlength="120" required /></label>
    <label>{t('exercises.aliases')}<input bind:value={editing.aliases} maxlength="600" placeholder={t('exercises.aliasesHint')} /></label>
    <div class="row">
      <label>{t('exercises.categoryLabel')}
        <select bind:value={ex.category}>{#each CATEGORIES as c}<option value={c}>{categoryLabel(c)}</option>{/each}</select>
      </label>
      <label>{t('exercises.levelLabel')}
        <select bind:value={ex.level}><option value={null}>{t('exercises.anyLevel')}</option>{#each LEVELS as l}<option value={l}>{levelLabel(l)}</option>{/each}</select>
      </label>
    </div>
    {@render chips(ex.primaryMuscles, MUSCLES, muscleLabel, t('exercises.primary'))}
    {@render chips(ex.secondaryMuscles, MUSCLES.filter((m) => !ex.primaryMuscles.includes(m)), muscleLabel, t('exercises.secondary'))}
    {@render chips(ex.equipment, EQUIPMENT, equipmentLabel, t('exercises.equipmentNeeded'))}
    <label>{t('exercises.instructions')}<textarea bind:value={ex.instructions} rows="8" maxlength="10000" placeholder={t('exercises.instructionsHint')}></textarea></label>
    <label>{t('exercises.video')}<input type="url" bind:value={ex.video} maxlength="500" placeholder="https://…" aria-invalid={!videoOk(ex.video)} aria-describedby={!videoOk(ex.video) ? 'video-error' : undefined} /></label>
    {#if !videoOk(ex.video)}<p class="error small" id="video-error" role="alert">{t('exercises.videoError')}</p>{/if}
    {#if ex.video && videoOk(ex.video) && !videoFor(ex.video)}<p class="small muted">{t('exercises.videoLinkOnly')}</p>{/if}
    {#if ex.source}<p class="small muted">{t('exercises.keepsCredit')}</p>{/if}
    <div class="row end">
      <button type="button" onclick={() => (editing = null)}>{t('common.cancel')}</button>
      <button class="primary" disabled={busy || !ex.name.trim() || !videoOk(ex.video)}>{t('common.save')}</button>
    </div>
  </form>
{:else if openId}
  <p><button class="link" onclick={back}>← {t('exercises.backToList')}</button></p>
  {#if openError}<p class="error" role="alert">{openError}{#if !open && !editing} <button type="button" onclick={() => attempt++}>{t('common.retry')}</button>{/if}</p>{/if}
  {#if open}
    {@const ex = open.exercise}
    <article class="card detail">
      <div class="spread">
        <h2>{ex.name}</h2>
        <span class="row tags">
          {#if open.custom}<span class="badge">{t('exercises.ours')}</span>{/if}
          {#if !open.published}<span class="badge warn">{t('exercises.hidden')}</span>{/if}
        </span>
      </div>
      {#if ex.aliases.length}<p class="small muted">{t('exercises.alsoCalled', { names: ex.aliases.join(', ') })}</p>{/if}
      <dl class="facts">
        <dt>{t('exercises.primary')}</dt><dd>{ex.primaryMuscles.map(muscleLabel).join(', ') || '—'}</dd>
        {#if ex.secondaryMuscles.length}<dt>{t('exercises.secondary')}</dt><dd>{ex.secondaryMuscles.map(muscleLabel).join(', ')}</dd>{/if}
        <dt>{t('exercises.equipmentLabel')}</dt><dd>{ex.equipment.length ? ex.equipment.map(equipmentLabel).join(', ') : t('exercises.bodyweight')}</dd>
        <dt>{t('exercises.categoryLabel')}</dt><dd>{categoryLabel(ex.category)}{ex.level ? ` · ${levelLabel(ex.level)}` : ''}</dd>
      </dl>
      {#if ex.video}
        {#if videoFor(ex.video)}<Markdown source={ex.video} />
        {:else if safeUrl(ex.video)}<p><a href={safeUrl(ex.video)} target="_blank" rel="noopener noreferrer">{t('exercises.watchVideo')}</a></p>{/if}
      {/if}
      {#if ex.instructions}
        <h3>{t('exercises.howTo')}</h3>
        <Markdown source={ex.instructions} class="instructions" />
      {:else}
        <p class="small muted">{t('exercises.noInstructions')}</p>
      {/if}
      {#if ex.source}
        {@const src = ex.source}
        {@const lic = licenseUrl(src.license)}
        <p class="credit small muted">
          {open.custom ? t('exercises.adaptedFrom') : t('exercises.from')}{' '}
          {#if safeUrl(src.url)}<a href={safeUrl(src.url)} target="_blank" rel="noopener noreferrer">{src.name}</a>{:else}{src.name}{/if}{src.authors.length ? ` ${t('exercises.by', { names: src.authors.join(', ') })}` : ''}{' · '}
          {#if lic}<a href={lic} target="_blank" rel="noopener noreferrer license">{licenseName(src.license)}</a>{:else}{licenseName(src.license)}{/if}{isPublicDomain(src.license) ? ` (${t('exercises.publicDomain')})` : ''}
        </p>
      {:else if open.createdBy}
        <p class="credit small muted">{t('exercises.writtenBy', { name: open.createdBy.displayName || open.createdBy.email })}</p>
      {/if}
      {#if staff}
        <div class="row acts">
          {#if open.custom}
            <button disabled={busy} onclick={() => open && startEdit(open)}>{t('exercises.edit')}</button>
          {:else}
            <button disabled={busy} onclick={() => open && copy(open)} title={t('exercises.copyHint')}>{t('exercises.copy')}</button>
          {/if}
          {#if open.published}
            <button disabled={busy} onclick={() => open && setPublished(open, false)}>{t('exercises.hide')}</button>
          {:else}
            <button class="primary" disabled={busy} onclick={() => open && setPublished(open, true)}>{t('exercises.show')}</button>
          {/if}
          {#if open.custom}<button class="danger" disabled={busy} onclick={() => open && remove(open)}>{t('common.delete')}</button>{/if}
        </div>
      {/if}
    </article>
  {:else if !openError}
    <p class="muted">{t('common.loading')}</p>
  {/if}
{:else}
  <div class="filters card">
    <input class="q" type="search" bind:value={q} maxlength="100" placeholder={t('exercises.searchHint')} aria-label={t('exercises.search')} />
    <select bind:value={muscle} aria-label={t('exercises.muscleLabel')}>
      <option value="">{t('exercises.anyMuscle')}</option>
      {#each MUSCLES as m}<option value={m}>{muscleLabel(m)}</option>{/each}
    </select>
    <select bind:value={equipment} aria-label={t('exercises.equipmentLabel')}>
      <option value="">{t('exercises.anyEquipment')}</option>
      <option value="bodyweight">{t('exercises.bodyweight')}</option>
      {#each EQUIPMENT as e}<option value={e}>{equipmentLabel(e)}</option>{/each}
    </select>
    <select bind:value={category} aria-label={t('exercises.categoryLabel')}>
      <option value="">{t('exercises.anyCategory')}</option>
      {#each CATEGORIES as c}<option value={c}>{categoryLabel(c)}</option>{/each}
    </select>
    <select bind:value={level} aria-label={t('exercises.levelLabel')}>
      <option value="">{t('exercises.anyLevel')}</option>
      {#each LEVELS as l}<option value={l}>{levelLabel(l)}</option>{/each}
    </select>
    {#if staff}
      <select bind:value={shown} aria-label={t('exercises.visibility')}>
        <option value="">{t('exercises.everything')}</option>
        <option value="false">{t('exercises.shownOnly')}</option>
        <option value="only">{t('exercises.hiddenOnly')}</option>
      </select>
      <label class="small ours"><input type="checkbox" bind:checked={ours} />{t('exercises.oursOnly')}</label>
    {/if}
    {#if myEquipment.length}
      <label class="small ours"><input type="checkbox" bind:checked={doable} />{t('exercises.doable')}</label>
    {:else}
      <a class="small standalone" href="#/exercises?tab=equipment">{t('exercises.setEquipment')}</a>
    {/if}
  </div>
  {#if error}<p class="error" role="alert">{error} <button type="button" onclick={() => { error = ''; search(); }}>{t('common.retry')}</button></p>{/if}
  {#if results}
    <p class="small muted count" aria-live="polite">
      {t('exercises.count', { count: total, n: num(total) })}
      {#if filtered}{' · '}<button class="clear" onclick={clearFilters}>{t('exercises.clear')}</button>{/if}
    </p>
    {#if results.length}
      <ul class="results">
        {#each results as s (s.id)}
          <li>
            <a class="standalone" href={`#/exercises?id=${s.id}`}>
              <span class="name">{s.name}</span>
              {#if s.custom}<span class="badge">{t('exercises.ours')}</span>{/if}
              {#if !s.published}<span class="badge warn">{t('exercises.hidden')}</span>{/if}
              <span class="small muted line">{summaryLine(s)}</span>
            </a>
          </li>
        {/each}
      </ul>
      {#if results.length < total}
        <button class="more" disabled={loading} onclick={() => search(true)}>{t('exercises.more')}</button>
      {/if}
    {:else}
      <p class="muted">{t('exercises.none')}</p>
    {/if}
  {:else if loading}
    <p class="muted">{t('common.loading')}</p>
  {/if}
{/if}

<style>
  .head { align-items: center; }
  .tabs { display: flex; gap: 4px; flex-wrap: wrap; border-bottom: 1px solid var(--border); margin-bottom: 12px; }
  .tabs button { border: 0; background: none; padding: 6px 10px; border-radius: 6px 6px 0 0; cursor: pointer; color: var(--text-secondary); font: inherit; }
  .tabs button.active { color: var(--text-primary); background: var(--surface-2); font-weight: 600; }
  .count-badge { margin-left: 6px; font-size: 0.75rem; padding: 0 6px; border-radius: 999px; background: var(--accent); color: var(--accent-ink); }
  .filters { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; padding: 10px; }
  .filters .q { flex: 1 1 220px; min-width: 0; }
  .filters select { flex: 1 1 140px; min-width: 0; }
  .clear { background: none; border: 0; padding: 0; color: var(--accent-text); text-decoration: underline; cursor: pointer; font: inherit; }
  .ours { display: inline-flex; gap: 4px; align-items: center; }
  .count { margin: 10px 0 4px; }
  .results { list-style: none; padding: 0; margin: 0; display: grid; gap: 1px; background: var(--border); border: 1px solid var(--border); border-radius: 10px; overflow: hidden; }
  .results a { display: flex; flex-wrap: wrap; gap: 2px 8px; align-items: baseline; padding: 9px 12px; background: var(--surface-1); color: inherit; text-decoration: none; }
  .results a:hover, .results a:focus-visible { background: var(--surface-2); }
  .results .name { font-weight: 600; }
  .results .line { flex-basis: 100%; }
  .more { margin-top: 10px; }
  .badge.warn { color: var(--warning-text); border: 1px solid var(--status-warning); }
  .detail h2 { margin: 0; }
  .tags { gap: 6px; }
  .facts { display: grid; grid-template-columns: max-content 1fr; gap: 4px 14px; margin: 12px 0; }
  .facts dt { color: var(--text-secondary); }
  .facts dd { margin: 0; }
  .detail h3 { font-size: 1rem; margin: 14px 0 4px; }
  .detail :global(.instructions ol) { padding-left: 1.5em; }
  .detail :global(.instructions li) { margin: 0.3em 0; }
  .credit { margin-top: 16px; border-top: 1px solid var(--border); padding-top: 8px; }
  .acts { margin-top: 12px; flex-wrap: wrap; }
  .editor { display: grid; gap: 10px; }
  .editor label { display: grid; gap: 4px; }
  .chips { border: 0; padding: 0; margin: 0; display: flex; flex-wrap: wrap; gap: 6px; }
  .chips legend { padding: 0; margin-bottom: 4px; font-size: 0.9rem; }
  .chip { display: inline-flex !important; align-items: center; gap: 0; padding: 3px 10px; border-radius: 999px; border: 1px solid var(--border); cursor: pointer; font-size: 0.85rem; user-select: none; }
  .chip input { position: absolute; opacity: 0; pointer-events: none; }
  .chip.on { font-weight: 700; background: var(--accent); border-color: var(--accent-text); color: var(--accent-ink); }
  .chip:focus-within { outline: 2px solid var(--focus); outline-offset: 2px; }
  [aria-invalid='true'] { border-color: var(--danger); }
</style>
