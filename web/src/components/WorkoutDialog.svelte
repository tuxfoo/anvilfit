<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- One workout: its numbers, its route on a map, and editing (any workout, whichever app made it). -->
<script lang="ts">
  import { focusOverflow } from '../lib/focus';
  import { keepDialog } from '../lib/recovery.svelte';
  import DraftNotice from './DraftNotice.svelte';
  import Resource from './Resource.svelte';
  import { latestOnly } from '../lib/latest';
  import Trans from './Trans.svelte';
  import { showDialog } from '../lib/dialog';
  import { intlLocale, t } from '../lib/i18n.svelte';
  import RevertButton from './RevertButton.svelte';
  import { api } from '../lib/api';
  import { elapsed, distance, duration, exerciseLabel, num, originLabel, time, workoutTitle } from '../lib/format';
  import { session, tz, units } from '../lib/session.svelte';
  import { ORIGIN_ANVILFIT, type SyncRecord } from '../lib/types';
  import RouteMap from './RouteMap.svelte';
  import RoutePrivacySelect from './RoutePrivacySelect.svelte';
  import CommentThread from './CommentThread.svelte';
  import WorkoutCharts, { type Row, type SeriesPoint } from './WorkoutCharts.svelte';

  const DEFAULT_TYPES = ['RUNNING', 'WALKING', 'HIKING', 'BIKING', 'STRENGTH_TRAINING', 'HIIT', 'YOGA', 'PILATES', 'GROUP_FITNESS', 'SWIMMING', 'ROWING', 'ELLIPTICAL', 'OTHER'];

  interface ZoneTime { zone: number; minBpm: number; maxBpm: number; seconds: number }
  interface Split { index: number; distanceM: number; seconds: number; climbM: number | null; avgHr: number | null }
  interface Detail {
    durationS: number; zones: ZoneTime[]; heartRate: SeriesPoint[]; elevation: SeriesPoint[]; speed: SeriesPoint[]; cadence: SeriesPoint[]; cadenceUnit?: 'spm' | 'rpm'; avgCadence?: number | null;
    power?: SeriesPoint[]; avgPowerW?: number | null; maxPowerW?: number | null; hrSamples?: number; climbM?: number | null; distanceM?: number | null;
    avgHr: number | null; maxHr: number | null; steps: number | null; maxSpeedMps: number | null; splitsKm: Split[]; splitsMi: Split[];
  }

  let { onsaved, types = DEFAULT_TYPES, oncomments }: { onsaved?: () => void; types?: string[]; oncomments?: () => void } = $props();

  interface Session {
    type: string; title?: string; activeKcal?: number; totalKcal?: number; distanceM?: number; elevationGainM?: number;
    route?: { t: string; lat: number; lon: number; alt?: number }[];
    /** Shared with coaches although routes aren't shared in general. */
    shareRoute?: boolean;
    /** A coach is looking and the member hasn't shared this route. */
    routeHidden?: boolean;
    /** A coach is looking: where the start and end were hidden (not centred on them). */
    routeZones?: { lat: number; lon: number; radiusM: number }[];
  }

  let dialog: HTMLDialogElement;
  let thread = $state<HTMLElement>();
  let record = $state.raw<SyncRecord | null>(null);
  let title = $state('');
  let type = $state('OTHER');
  let shareRoute = $state(false);
  let busy = $state(false);
  let error = $state('');
  let detail = $state.raw<Detail | null>(null);
  let detailError = $state('');

  const raw = $derived((record?.payload ?? {}) as unknown as Session);
  // Health Connect workouts carry no distance or climb of their own: the server works them out.
  const s = $derived({ ...raw, distanceM: raw.distanceM ?? detail?.distanceM ?? undefined, elevationGainM: raw.elevationGainM ?? detail?.climbM ?? undefined });
  const minutes = $derived(record?.endTime ? (Date.parse(record.endTime) - Date.parse(record.startTime)) / 60_000 : null);
  const pace = $derived.by(() => {
    if (!s.distanceM || !minutes || !['RUNNING', 'WALKING', 'HIKING'].includes(s.type)) return null;
    const per = units() === 'IMPERIAL' ? minutes / (s.distanceM / 1609.344) : minutes / (s.distanceM / 1000);
    return t(units() === 'IMPERIAL' ? 'records.perMile' : 'records.perKm', { pace: elapsed(per * 60, false) });
  });
  const speed = $derived(s.distanceM && minutes && s.type === 'BIKING'
    ? t(units() === 'IMPERIAL' ? 'records.mph' : 'records.kmh', { speed: num((units() === 'IMPERIAL' ? s.distanceM / 1609.344 : s.distanceM / 1000) / (minutes / 60), 1) }) : null);

  const gate = latestOnly();
  export function open(r: SyncRecord) {
    gate.start();
    record = r; error = '';
    const p = r.payload as unknown as Session;
    title = p.title ?? ''; type = p.type; shareRoute = !!p.shareRoute;
    detail = null; detailError = '';
    showDialog(dialog);
    loadDetail(r);
  }

  function loadDetail(r: SyncRecord) {
    api.get<Detail>(`/dashboard/workout?id=${r.id}`).then((d) => { if (record?.id === r.id) detail = d; })
      .catch((e) => { if (record?.id === r.id) detailError = e instanceof Error ? e.message : t('workout.dlg.couldNotLoadCharts'); });
  }

  /** Opens a workout from a summary (Today, Heart rate). */
  export async function openById(id: string) {
    const run = gate.start();
    try {
      const r = await api.get<SyncRecord>(`/records/${encodeURIComponent(id)}`);
      if (!gate.stale(run)) open(r);
    } catch (e) { if (!gate.stale(run)) throw e; }
  }

  async function save(e: SubmitEvent) {
    e.preventDefault();
    if (!record) return;
    if (busy) return;
    busy = true; error = '';
    try {
      const payload = { ...record.payload, type, title: title.trim() || undefined, shareRoute: s.route?.length && shareRoute ? true : undefined };
      await api.push([{ ...record, payload: JSON.parse(JSON.stringify(payload)), baseVersion: record.version }]);
      dialog.close(); onsaved?.();
    } catch (err) { error = err instanceof Error ? err.message : t('common.couldNotSave'); }
    finally { busy = false; }
  }

  // Members with coaches can share one route; routes are private to coaches unless shared.
  let coachCount = $state(0);
  /** Shared with coaches (all routes, or this one ticked). */
  const routeShared = $derived(!session.viewing && coachCount > 0 && (!!session.settings?.shareRoutes || shareRoute));
  /** The privacy zones: as the coach was sent them, or for the member, around their own start and end. */
  const zones = $derived.by(() => {
    if (session.viewing) return s.routeZones ?? [];
    const r = s.route ?? [], m = session.settings?.routePrivacyM ?? 200;
    if (!routeShared || !r.length || m <= 0) return [];
    const a = r[0], b = r[r.length - 1];
    const apart = Math.hypot((a.lat - b.lat) * 111_320, (a.lon - b.lon) * 111_320 * Math.cos((a.lat * Math.PI) / 180));
    return apart <= m ? [{ lat: a.lat, lon: a.lon, radiusM: m + apart }] : [{ lat: a.lat, lon: a.lon, radiusM: m }, { lat: b.lat, lon: b.lon, radiusM: m }];
  });
  /** Something to save: said next to the button, so a ticked "Share this route" isn't lost. */
  const unsaved = $derived(!!record && (shareRoute !== !!raw.shareRoute || type !== raw.type || title.trim() !== (raw.title ?? '')));

  const imperial = $derived(units() === 'IMPERIAL');
  const usePace = $derived(['RUNNING', 'WALKING', 'HIKING'].includes(s.type));
  const paceStr = (secPerUnit: number) => {
    if (!isFinite(secPerUnit) || secPerUnit <= 0) return '—';
    return elapsed(secPerUnit, false);
  };
  const unitM = $derived(imperial ? 1609.344 : 1000);
  const fmtClock = (s: number) => elapsed(s, false);
  const climb = (m: number) => t(imperial ? 'units.feet' : 'units.metres', { v: num(imperial ? m * 3.28084 : m) });

  const rows = $derived.by((): Row[] => {
    if (!detail) return [];
    const out: Row[] = [];
    if (detail.heartRate.length > 1) out.push({ key: 'hr', label: t('workout.dlg.heartRate'), unit: t('units.symbol.bpm'), points: detail.heartRate, fmt: (v) => num(v), color: 'var(--series-2)' });
    // Pace is shown as speed on the chart (up = faster); the value reads as pace for runs and walks.
    const sp = detail.speed.filter((p) => p.v > 0.3);
    if (sp.length > 1) out.push(usePace
      ? { key: 'pace', label: t('workout.dlg.pace'), unit: t(imperial ? 'units.symbol.minMi' : 'units.symbol.minKm'), points: sp, fmt: (v) => paceStr(unitM / v), color: 'var(--series-1)', higherFirst: true }
      : { key: 'speed', label: t('workout.dlg.speed'), unit: t(imperial ? 'units.symbol.mph' : 'units.symbol.kmh'), points: sp, fmt: (v) => num(v * (imperial ? 2.236936 : 3.6), 1), color: 'var(--series-1)' });
    if (detail.elevation.length > 1) out.push({ key: 'ele', label: t('workout.dlg.elevation'), unit: t(imperial ? 'units.symbol.ft' : 'units.symbol.m'), points: detail.elevation,
      fmt: (v) => num(imperial ? v * 3.28084 : v), area: true, color: 'var(--series-3)' });
    if ((detail.power?.length ?? 0) > 1) out.push({ key: 'pow', label: t('workout.dlg.power'), unit: t('units.symbol.watts'), points: detail.power!, fmt: (v) => num(v), color: 'var(--series-2)' });
    if (detail.cadence.length > 1) out.push({ key: 'cad', label: t('workout.dlg.cadence'), unit: detail.cadenceUnit === 'rpm' ? t('units.symbol.rpm') : t('workout.dlg.stepsPerMin'), points: detail.cadence, fmt: (v) => num(v), color: 'var(--text-secondary)' });
    return out;
  });
  const zoneTotal = $derived(detail?.zones.reduce((a, z) => a + z.seconds, 0) ?? 0);
  const splits = $derived(detail ? (imperial ? detail.splitsMi : detail.splitsKm) : []);
  const fastest = $derived(splits.length > 1 ? Math.min(...splits.filter((x) => x.distanceM >= unitM * 0.99).map((x) => x.seconds)) : null);

  async function remove() {
    if (busy || !confirm(t('common.confirmDelete'))) return;
    if (!record) return;
    busy = true; error = '';
    try { await api.remove(record); dialog.close(); onsaved?.(); }
    catch (err) { error = err instanceof Error ? err.message : t('common.couldNotDelete'); }
    finally { busy = false; }
  }

  keepDialog('workoutDialog', () => dialog, () => ({ record, title, type, shareRoute }), (fields) => {
    ({ record, title, type, shareRoute } = fields);
    if (record) loadDetail(record);
  }, open);
</script>

{#snippet reading(value: string, caption: string)}
  <Trans key="units.withLabel" values={{ value, label: caption }}>
    {#snippet label(text: string)}<span class="sub">{text}</span>{/snippet}
  </Trans>
{/snippet}

<dialog bind:this={dialog} aria-labelledby="workout-title">
  <DraftNotice dialog="workoutDialog" />
  {#if !session.viewing}<Resource read={() => api.get<unknown[]>('/me/coaches')} apply={(c) => { coachCount = c.length; }} />{/if}
  {#if record}
    <form onsubmit={save}>
      <div class="spread">
        <!-- The kind first: apps' own titles are often just a date stamp. -->
        <h2 tabindex="-1" id="workout-title">{exerciseLabel(s.type)}{#if workoutTitle(s.title, s.type)}{' '}<span class="muted small">{workoutTitle(s.title, s.type)}</span>{/if}</h2>
        <div class="row">
          <button type="button" class="small-btn" onclick={() => thread?.focus()}>{t('workout.comments')}</button>
          <button type="button" class="icon" aria-label={t('common.close')} onclick={() => dialog.close()}>✕</button>
        </div>
      </div>
      <p class="small muted">
        {new Date(record.startTime).toLocaleDateString(intlLocale(), { weekday: 'long', month: 'long', day: 'numeric', timeZone: tz() })},
        {time(record.startTime, tz())}{record.endTime ? `–${time(record.endTime, tz())}` : ''} · {originLabel(record.provenance.origin)}{record.userEdited ? t('food.diary.edited') : ''}
        <RevertButton {record} onreverted={(r) => { open(r); onsaved?.(); }} />
      </p>
      <dl class="stats">
        {#if minutes}<div><dt>{t('workout.duration')}</dt><dd>{duration(minutes)}</dd></div>{/if}
        {#if s.distanceM}<div><dt>{t('workout.distance')}</dt><dd>{distance(s.distanceM, units())}</dd></div>{/if}
        {#if pace}<div><dt>{t('workout.pace')}</dt><dd>{pace}</dd></div>{/if}
        {#if speed}<div><dt>{t('workout.speed')}</dt><dd>{speed}</dd></div>{/if}
        {#if s.elevationGainM != null}<div><dt>{t('workout.climb')}</dt><dd>{climb(s.elevationGainM)}</dd></div>{/if}
        {#if s.activeKcal != null}<div><dt>{t('workout.activeCalories')}</dt><dd>{t('food.kcalValue', { value: num(s.activeKcal) })}</dd></div>{/if}
        {#if detail?.avgHr}<div><dt>{t('workout.heartRate')}</dt><dd>{@render reading(num(detail.avgHr), t('workout.avg'))} · {@render reading(num(detail.maxHr), t('workout.max'))}{#if detail.hrSamples}<br /><span class="sub">{t('workout.hrSamples', { count: detail.hrSamples })}</span>{/if}</dd></div>{/if}
        {#if detail?.steps}<div><dt>{t('workout.steps')}</dt><dd>{num(detail.steps)}</dd></div>{/if}
        {#if detail?.avgPowerW}<div><dt>{t('workout.powerW')}</dt><dd>{@render reading(num(detail.avgPowerW), t('workout.avg'))} · {@render reading(num(detail.maxPowerW), t('workout.max'))}</dd></div>{/if}
        {#if detail?.avgCadence}<div><dt>{t('workout.cadence')}</dt><dd>{@render reading(num(detail.avgCadence), t('workout.dlg.avgUnit', { unit: detail.cadenceUnit === 'rpm' ? t('units.symbol.rpm') : t('units.symbol.spm') }))}</dd></div>{/if}
      </dl>
      {#if s.routeHidden}
        <p class="small muted">{t('workout.dlg.routeNotShared', { name: session.viewing?.displayName || t('workout.dlg.theMember') })}</p>
      {/if}
      {#if s.route?.length}
        <RouteMap points={s.route} {zones} label={t('workout.dlg.routeOf', { name: s.title ?? exerciseLabel(s.type), distance: distance(s.distanceM, units()) })} />
        {#if zones.length}<p class="small muted">{session.viewing ? t('routePrivacy.coachNote', { name: session.viewing.displayName || t('workout.dlg.theMember') }) : t('routePrivacy.memberNote')}</p>{/if}
        <button class="link small gpx" onclick={() => record && api.download(`/records/${record.id}/gpx`, 'workout.gpx').catch((e) => (detailError = e instanceof Error ? e.message : t('workout.dlg.couldNotDownload')))}>{t('workout.downloadGpx')}</button>
      {/if}
      {#if detailError}<p class="small error" role="alert">{detailError}</p>{/if}
      {#if detail && zoneTotal > 0}
        <section aria-labelledby="zones-h">
          <h3 id="zones-h">{t('workout.heartRateZones')}</h3>
          <ul class="zones">
            {#each [...detail.zones].reverse() as z (z.zone)}
              {@const pct = (z.seconds / zoneTotal) * 100}
              <li>
                <span class="zl">{z.zone ? t('workout.dlg.zone', { n: z.zone }) : t('workout.dlg.below')} <span class="muted small">{z.zone === 5 ? `${num(z.minBpm)}+` : z.zone ? `${num(z.minBpm)}–${num(z.maxBpm)}` : `< ${num(z.maxBpm + 1)}`}</span></span>
                <span class="bar" aria-hidden="true"><span style:width={`${pct}%`} style:background={z.zone ? `var(--zone-${z.zone})` : 'var(--axis)'}></span></span>
                <span class="zt">{fmtClock(z.seconds)} <span class="muted small">{num(Math.round(pct))}%</span></span>
              </li>
            {/each}
          </ul>
          <p class="small muted">{session.viewing ? t('workout.zonesFromMaxHeartThey', { name: session.viewing.displayName || t('workout.dlg.theMember') }) : t('workout.zonesFromMaxHeart')}</p>
        </section>
      {/if}
      {#if rows.length}
        <section aria-labelledby="charts-h">
          <h3 id="charts-h">{t('workout.overWorkout')}</h3>
          <WorkoutCharts {rows} durationS={detail!.durationS} />
        </section>
      {:else if detail}
        <p class="small muted">{t('workout.noHeartRateRoute')}</p>
      {/if}
      {#if splits.length > 1}
        <section aria-labelledby="splits-h">
          <h3 id="splits-h">{t('workout.splits')}</h3>
          <div use:focusOverflow class="table-scroll"><table class="splits">
            <thead><tr><th>{imperial ? t('workout.dlg.mile') : t('workout.dlg.km')}</th><th class="n">{t('workout.time')}</th><th class="n">{t('workout.pace')}</th><th class="n">{t('workout.climb')}</th><th class="n">{t('workout.avgHr')}</th></tr></thead>
            <tbody>
              {#each splits as sp (sp.index)}
                <tr class:best={sp.seconds === fastest && sp.distanceM >= unitM * 0.99}>
                  <td>{sp.distanceM >= unitM * 0.99 ? num(sp.index) : num(sp.distanceM / unitM, 2)}</td>
                  <td class="n">{fmtClock(sp.seconds)}</td>
                  <td class="n">{paceStr(sp.seconds / (sp.distanceM / unitM))}</td>
                  <td class="n">{sp.climbM != null ? climb(sp.climbM) : '—'}</td>
                  <td class="n">{num(sp.avgHr)}</td>
                </tr>
              {/each}
            </tbody>
          </table></div>
          {#if fastest != null}<p class="small muted">{imperial ? t('workout.dlg.fastestMile') : t('workout.dlg.fastestKm')}</p>{/if}
        </section>
      {/if}
      <fieldset class="writes" disabled={busy}>
        <label>{t('workout.type')} <select bind:value={type}>{#each types.includes(type) ? types : [...types, type] as t}<option value={t}>{exerciseLabel(t)}</option>{/each}</select></label>
        <label>{t('workout.title')} <input bind:value={title} maxlength="200" placeholder={exerciseLabel(type)} /></label>
        {#if s.route?.length && coachCount > 0}
          {#if !session.settings?.shareRoutes}
            <label class="share"><input type="checkbox" bind:checked={shareRoute} /> {t('workout.shareRouteMyCoaches')}</label>
          {:else}
            <p class="small muted">{t('routePrivacy.allShared')}</p>
          {/if}
          {#if routeShared}<RoutePrivacySelect />{/if}
        {/if}
      </fieldset>
      {#if record.provenance.origin !== ORIGIN_ANVILFIT && !record.provenance.origin.startsWith('import:')}
        <p class="small muted">{t('workout.dlg.kept', { app: originLabel(record.provenance.origin) })}</p>
      {/if}
      {#if error}<p class="error" role="alert">{error}</p>{/if}
      <div class="spread actions writes">
        <button type="button" class="danger" disabled={busy} onclick={remove}>{t('common.delete')}</button>
        <div class="row">
          {#if unsaved}<span class="unsaved small" role="status">{t('routePrivacy.unsaved')}</span>{/if}
          <button type="button" onclick={() => dialog.close()}>{t('common.cancel')}</button>
          <button class="primary" disabled={busy}>{t('workout.saveChanges')}</button>
        </div>
      </div>
    </form>
    <div tabindex="-1" bind:this={thread}><CommentThread recordId={record.id} onchange={oncomments} /></div>
  {/if}
</dialog>

<style>
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
  .unsaved { color: var(--warning-text); font-weight: 600; }
  .row { display: flex; gap: 6px; align-items: center; }
  .gpx { border: 0; background: none; padding: 0; color: var(--accent-text); cursor: pointer; justify-self: start; }
  dialog {
    border: 1px solid var(--border); border-radius: var(--radius); padding: 20px; width: min(760px, calc(100vw - 24px));
    background: var(--surface-1); color: var(--text-primary); max-height: calc(100vh - 32px); overflow: auto;
  }
  dialog > :global(.thread) { margin-top: 14px; }
  dialog::backdrop { background: rgba(0, 0, 0, 0.45); }
  h2 { margin: 0; }
  form { display: grid; gap: 12px; grid-template-columns: minmax(0, 1fr); }
  form > * { min-width: 0; }
  form > p { margin: 0; }
  .stats { display: grid; grid-template-columns: repeat(auto-fill, minmax(min(100%, 110px), 1fr)); gap: 12px; margin: 0; }
  dt { font-size: 0.8rem; color: var(--text-secondary); }
  dd { margin: 0; font-size: 1.2rem; font-weight: 600; font-variant-numeric: tabular-nums; }
  fieldset { border: 0; padding: 0; margin: 0; display: grid; gap: 12px; grid-template-columns: 1fr 2fr; min-width: 0; }
  h3 { font-size: 0.85rem; margin: 4px 0 8px; color: var(--text-secondary); font-weight: 600; text-transform: uppercase; letter-spacing: 0.04em; }
  section p { margin: 6px 0 0; }
  .sub { font-size: 0.75rem; font-weight: 400; color: var(--text-secondary); }
  .zones { list-style: none; padding: 0; margin: 0; display: grid; gap: 6px; }
  .zones li { display: grid; grid-template-columns: 140px 1fr 90px; gap: 10px; align-items: center; }
  .bar { height: 12px; background: var(--surface-2); border-radius: 4px; overflow: hidden; }
  .bar span { display: block; height: 100%; border-radius: 0 4px 4px 0; min-width: 0; }
  .zt { text-align: right; font-variant-numeric: tabular-nums; }
  .splits { width: 100%; border-collapse: collapse; font-size: 0.9rem; }
  .splits th, .splits td { padding: 4px 6px; border-top: 1px solid var(--border); text-align: left; }
  .splits thead th { border-top: 0; font-size: 0.8rem; font-weight: 500; color: var(--text-secondary); }
  .splits .n { text-align: right; font-variant-numeric: tabular-nums; }
  .splits tr.best td { font-weight: 700; }
  @media (max-width: 520px) { .zones li { grid-template-columns: 96px 1fr 76px; gap: 6px; } }
  .icon { border: 0; background: none; font-size: 1rem; }
  .share { grid-column: 1 / -1; display: flex; gap: 8px; align-items: center; }
  @media (max-width: 520px) { fieldset { grid-template-columns: 1fr; } }
</style>
