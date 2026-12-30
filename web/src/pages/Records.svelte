<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Personal records: the fastest 1 km, 5 km… per sport, found in workouts (or entered by hand), each
     with the efforts that held it before. A workout can be left out (a drive saved as a run), which
     brings back the record before it. -->
<script lang="ts">
  import { keepDraft } from '../lib/recovery.svelte';
  import { focusOverflow } from '../lib/focus';
  import { onceWhileBusy } from '../lib/resilience';
  import { intlLocale, t, type MessageKey } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { elapsed, isoToZoned, todayIn, zonedToIso } from '../lib/format';
  import WorkoutDialog from '../components/WorkoutDialog.svelte';
  import { session, tz, units } from '../lib/session.svelte';
  import { latestOnly } from '../lib/latest';
  import { RECORD_DISTANCES, type EffortView, type RecordSport, type RecordView, type RecordsView } from '../lib/types';

  const SPORTS: RecordSport[] = ['run', 'walk', 'ride'];
  let data = $state<RecordsView | null>(null);
  let error = $state('');
  let open = $state<string | null>(null);

  const gate = latestOnly();
  async function load() {
    const run = gate.start();
    error = '';
    try {
      const d = await api.get<RecordsView>('/personal-records');
      if (!gate.stale(run)) data = d; // a coach may have switched member meanwhile
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : t('records.couldNotLoad'); }
  }
  $effect(() => { void session.viewing; load(); });

  const key = (r: RecordView) => `${r.sport}:${r.distanceM}`;
  const bySport = $derived(SPORTS.map((s) => ({ sport: s, records: data?.records.filter((r) => r.sport === s) ?? [] })).filter((g) => g.records.length));

  /** "1 km", "1 mile", "Half marathon"… */
  function distanceName(m: number): string {
    if (m === 1609) return t('records.mile');
    if (m === 21097) return t('records.half');
    if (m === 42195) return t('records.marathon');
    return t('records.km', { km: new Intl.NumberFormat(intlLocale()).format(m / 1000) });
  }
  /** 4:32, 23:05, 1:42:10. */
  const clock = elapsed;
  /** Pace for runs and walks (per km or mile), speed for rides. */
  function pace(sport: RecordSport, metres: number, seconds: number): string {
    const imperial = units() === 'IMPERIAL';
    if (sport === 'ride') {
      const perHour = (metres / seconds) * 3.6 / (imperial ? 1.609344 : 1);
      return t(imperial ? 'records.mph' : 'records.kmh', { speed: new Intl.NumberFormat(intlLocale(), { maximumFractionDigits: 1 }).format(perHour) });
    }
    const per = seconds / (metres / (imperial ? 1609.344 : 1000));
    return t(imperial ? 'records.perMile' : 'records.perKm', { pace: clock(per) });
  }
  const day = (iso: string) => new Date(`${isoToZoned(iso, tz()).slice(0, 10)}T12:00:00Z`).toLocaleDateString(intlLocale(), { day: 'numeric', month: 'short', year: 'numeric', timeZone: 'UTC' });
  const sourceNote = (e: EffortView) => t(`records.src.${e.source}`);

  // Opened here, so closing it comes back to the records.
  let workoutDialog: WorkoutDialog;
  function openWorkout(e: EffortView) { openWorkoutId(e.id); }
  function openWorkoutId(id: string) {
    workoutDialog.openById(id).catch((err) => (error = err instanceof Error ? err.message : t('records.couldNotOpen')));
  }
  const SOURCES = ['route', 'distance', 'average', 'manual'] as const;

  const remove = onceWhileBusy(async (e: EffortView) => {
    if (!confirm(e.source === 'manual' ? t('records.confirmDeleteManual') : t('records.confirmLeaveOut'))) return;
    try { await api.del(`/personal-records/${e.id}`); await load(); } catch (err) { error = err instanceof Error ? err.message : String(err); }
  });
  const restore = onceWhileBusy(async (id: string) => {
    try { await api.del(`/personal-records/excluded/${id}`); await load(); } catch (err) { error = err instanceof Error ? err.message : String(err); }
  });

  // Entering one by hand (a race before the watch, a time from an event's results).
  let adding = $state(false);
  let form = $state({ sport: 'run' as RecordSport, distanceM: 5000, h: 0, m: 25, s: 0, date: '' });
  let formError = $state('');
  $effect(() => { if (!RECORD_DISTANCES[form.sport].includes(form.distanceM)) form.distanceM = RECORD_DISTANCES[form.sport][0]; });
  let saving = $state(false);
  async function add(ev: SubmitEvent) {
    ev.preventDefault();
    formError = '';
    const seconds = (form.h || 0) * 3600 + (form.m || 0) * 60 + (form.s || 0);
    if (seconds <= 0) { formError = t('records.enterTime'); return; }
    if (saving) return;
    saving = true;
    try {
      await api.post('/personal-records', { sport: form.sport, distanceM: form.distanceM, seconds, achievedAt: zonedToIso(`${form.date || todayIn(tz())}T12:00`, tz()) });
      adding = false;
      await load();
    } catch (err) { formError = err instanceof Error ? err.message : String(err); }
    finally { saving = false; }
  }
  const sportName = (s: RecordSport) => t(`records.sport.${s}` as MessageKey);

  keepDraft('Records', () => adding ? { adding, form } : undefined, (draft) => {
    ({ adding, form } = draft);
  });
</script>

<div class="spread head">
  <div>
    <h1>{t('records.title')}</h1>
    <p class="muted">{session.viewing ? t('records.introThey') : t('records.introYou')}</p>
  </div>
  {#if !session.viewing}
    <button onclick={() => { adding = !adding; form.date = todayIn(tz()); }} aria-expanded={adding}>{t('records.addByHand')}</button>
  {/if}
</div>

{#if error}<p class="error" role="alert">{error} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.reload')}</button></p>{/if}

{#if adding}
  <form class="card add" onsubmit={add}>
    <label>{t('records.sportLabel')}
      <select bind:value={form.sport}>{#each SPORTS as s (s)}<option value={s}>{sportName(s)}</option>{/each}</select>
    </label>
    <label>{t('records.distanceLabel')}
      <select bind:value={form.distanceM}>{#each RECORD_DISTANCES[form.sport] as d (d)}<option value={d}>{distanceName(d)}</option>{/each}</select>
    </label>
    <fieldset class="time">
      <legend>{t('records.timeLabel')}</legend>
      <label><input type="number" min="0" max="167" bind:value={form.h} aria-invalid={formError === t('records.enterTime')} aria-describedby={formError ? 'records-error' : undefined} aria-label={t('records.hours')} /> {t('records.h')}</label>
      <label><input type="number" min="0" max="59" bind:value={form.m} aria-invalid={formError === t('records.enterTime')} aria-describedby={formError ? 'records-error' : undefined} aria-label={t('records.minutes')} /> {t('records.m')}</label>
      <label><input type="number" min="0" max="59" bind:value={form.s} aria-invalid={formError === t('records.enterTime')} aria-describedby={formError ? 'records-error' : undefined} aria-label={t('records.seconds')} /> {t('records.s')}</label>
    </fieldset>
    <label>{t('records.dateLabel')} <input type="date" bind:value={form.date} max={todayIn(tz())} required /></label>
    <div class="actions">
      <button class="primary" type="submit">{t('common.save')}</button>
      <button type="button" onclick={() => (adding = false)}>{t('common.cancel')}</button>
    </div>
    {#if formError}<p class="error" id="records-error" role="alert">{formError}</p>{/if}
  </form>
{/if}

{#if data == null}
  {#if !error}<p class="muted">{t('common.loading')}</p>{/if}
{:else if !data.records.length}
  <section class="card"><p>{session.viewing ? t('records.noneThey') : t('records.noneYou')}</p></section>
{:else}
  {#each bySport as g (g.sport)}
    <section class="card block">
      <h2>{sportName(g.sport)}</h2>
      <div use:focusOverflow class="table-scroll"><table>
        <thead><tr><th scope="col">{t('records.distance')}</th><th scope="col">{t('records.time')}</th><th scope="col">{g.sport === 'ride' ? t('records.speed') : t('records.pace')}</th><th scope="col">{t('records.date')}</th><th scope="col">{t('records.source')}</th><th scope="col"><span class="sr-only">{t('records.history')}</span></th></tr></thead>
        <tbody>
          {#each g.records as r (key(r))}
            <tr class:openrow={open === key(r)}>
              <th scope="row">{distanceName(r.distanceM)}</th>
              <td class="num strong">{clock(r.best.seconds)}</td>
              <td class="num">{pace(r.sport, r.distanceM, r.best.seconds)}</td>
              <td>{day(r.best.achievedAt)}</td>
              <td class="muted">{t(`records.src.${r.best.source}`)}{#if r.best.source === 'average'}<span class="note">*</span>{/if}</td>
              <td class="end">
                <button class="link" aria-expanded={open === key(r)} onclick={() => (open = open === key(r) ? null : key(r))}>
                  {r.history.length > 1 ? t('records.historyCount', { count: r.history.length }) : t('records.details')}
                </button>
              </td>
            </tr>
            {#if open === key(r)}
              <tr class="history"><td colspan="6">
                <ol>
                  {#each r.history as e, i (e.id)}
                    <li>
                      <span class="num strong">{clock(e.seconds)}</span>
                      <span class="muted">{[day(e.achievedAt), i + 1 < r.history.length ? t('records.fasterBy', { time: clock(r.history[i + 1].seconds - e.seconds) }) : '', sourceNote(e)].filter(Boolean).join(' · ')}</span>
                      <span class="acts">
                        {#if e.source !== 'manual'}<button class="link" onclick={() => openWorkout(e)}>{t('records.openWorkout')}</button>{/if}
                        {#if !session.viewing}<button class="link danger" onclick={() => remove(e)}>{e.source === 'manual' ? t('common.delete') : t('records.leaveOut')}</button>{/if}
                      </span>
                    </li>
                  {/each}
                </ol>
              </td></tr>
            {/if}
          {/each}
        </tbody>
      </table></div>
    </section>
  {/each}
  {#if data.records.some((r) => r.best.source === 'average')}
    <p class="small muted foot">* {t('records.averageExplain')}</p>
  {/if}
  <details class="card block how">
    <summary>{t('records.howTitle')}</summary>
    <dl>
      {#each SOURCES as s (s)}<dt>{t(`records.src.${s}`)}</dt><dd>{t(`records.how.${s}`)}</dd>{/each}
    </dl>
    <p class="small muted">{t('records.howIntro')}</p>
  </details>
{/if}

{#if data?.excluded.length}
  <section class="card block">
    <h2>{t('records.leftOut')}</h2>
    <p class="small muted">{t('records.leftOutExplain')}</p>
    <ul class="excluded">
      {#each data.excluded as x (x.workoutId)}
        <li>
          <span>{x.title || t('records.workout')} <span class="muted">· {day(x.start)}</span></span>
          <span class="actions">
            <button class="link" onclick={() => openWorkoutId(x.workoutId)}>{t('records.openWorkout')}</button>
            {#if !session.viewing}<button class="link" onclick={() => restore(x.workoutId)}>{t('records.countAgain')}</button>{/if}
          </span>
        </li>
      {/each}
    </ul>
  </section>
{/if}

<WorkoutDialog bind:this={workoutDialog} onsaved={load} />

<style>
  .how summary { cursor: pointer; font-weight: 600; }
  .how dl { margin: 10px 0 4px; display: grid; grid-template-columns: max-content 1fr; gap: 6px 14px; }
  .how dt { font-weight: 600; }
  .how dd { margin: 0; color: var(--text-secondary); }
  @media (max-width: 560px) { .how dl { grid-template-columns: 1fr; } .how dd { margin-bottom: 6px; } }
  .head { margin-bottom: 16px; gap: 12px; flex-wrap: wrap; }
  .block { margin-top: 16px; }
  h2 { margin: 0 0 8px; font-size: 1.1rem; }
  table { width: 100%; border-collapse: collapse; }
  th, td { text-align: left; padding: 8px 6px; border-bottom: 1px solid var(--border); vertical-align: baseline; }
  thead th { font-size: 0.8rem; color: var(--text-secondary); font-weight: 600; }
  tbody th { font-weight: 600; }
  .num { font-variant-numeric: tabular-nums; }
  .strong { font-weight: 600; }
  .end { text-align: right; }
  .note { color: var(--text-secondary); margin-left: 2px; }
  .openrow td, .openrow th { border-bottom: 0; }
  .history td { padding-top: 0; }
  .history ol { list-style: none; margin: 0; padding: 4px 0 4px 12px; border-left: 2px solid var(--border); display: grid; gap: 6px; }
  .history li { display: flex; flex-wrap: wrap; gap: 4px 10px; align-items: baseline; }
  .acts { margin-left: auto; display: flex; gap: 12px; }
  .link { border: 0; background: none; padding: 0; color: var(--accent-text); font: inherit; cursor: pointer; }
  .link:hover { text-decoration: underline; }
  .link.danger { color: var(--danger); }
  .foot { margin-top: 8px; }
  .add { display: flex; flex-wrap: wrap; gap: 12px; align-items: end; }
  .add label { display: grid; gap: 4px; }
  .time { display: flex; gap: 8px; border: 0; padding: 0; margin: 0; }
  .time legend { padding: 0; margin-bottom: 4px; font-size: 0.85rem; color: var(--text-secondary); }
  .time label { display: flex; align-items: center; gap: 4px; }
  .time input { width: 4.5em; }
  .actions { display: flex; gap: 8px; }
  .add .error { flex-basis: 100%; margin: 0; }
  .excluded { list-style: none; padding: 0; margin: 8px 0 0; display: grid; gap: 6px; }
  .excluded li { display: flex; gap: 12px; justify-content: space-between; }
  .excluded .actions { display: flex; gap: 12px; flex-wrap: wrap; }
  @media (max-width: 560px) {
    th:nth-child(4), td:nth-child(4) { display: none; }
    /* Phones: numbers and the history link on one line each; only "From" may wrap. */
    table { font-size: 0.9rem; }
    th, td { padding: 8px 4px; vertical-align: middle; }
    .num, .end, tbody th { white-space: nowrap; }
  }
</style>
