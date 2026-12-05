<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- One workout: its numbers, its route on a map, and editing (any workout, whichever app made it). -->
<script lang="ts">
  import { api } from '../lib/api';
  import { distance, duration, exerciseLabel, num, originLabel, time } from '../lib/format';
  import { tz, units } from '../lib/session.svelte';
  import { ORIGIN_ANVILFIT, type SyncRecord } from '../lib/types';
  import RouteMap from './RouteMap.svelte';

  let { onsaved, types }: { onsaved: () => void; types: string[] } = $props();

  interface Session {
    type: string; title?: string; activeKcal?: number; totalKcal?: number; distanceM?: number; elevationGainM?: number;
    route?: { t: string; lat: number; lon: number; alt?: number }[];
  }

  let dialog: HTMLDialogElement;
  let record = $state<SyncRecord | null>(null);
  let title = $state('');
  let type = $state('OTHER');
  let busy = $state(false);
  let error = $state('');

  const s = $derived((record?.payload ?? {}) as unknown as Session);
  const minutes = $derived(record?.endTime ? (Date.parse(record.endTime) - Date.parse(record.startTime)) / 60_000 : null);
  const pace = $derived.by(() => {
    if (!s.distanceM || !minutes || !['RUNNING', 'WALKING', 'HIKING'].includes(s.type)) return null;
    const per = units() === 'IMPERIAL' ? minutes / (s.distanceM / 1609.344) : minutes / (s.distanceM / 1000);
    const m = Math.floor(per); const sec = Math.round((per - m) * 60);
    return `${m}:${String(sec === 60 ? 0 : sec).padStart(2, '0')} /${units() === 'IMPERIAL' ? 'mi' : 'km'}`;
  });
  const speed = $derived(s.distanceM && minutes && s.type === 'BIKING'
    ? `${num((units() === 'IMPERIAL' ? s.distanceM / 1609.344 : s.distanceM / 1000) / (minutes / 60), 1)} ${units() === 'IMPERIAL' ? 'mph' : 'km/h'}` : null);

  export function open(r: SyncRecord) {
    record = r; error = '';
    const p = r.payload as unknown as Session;
    title = p.title ?? ''; type = p.type;
    dialog.showModal();
  }

  async function save(e: SubmitEvent) {
    e.preventDefault();
    if (!record) return;
    busy = true; error = '';
    try {
      const payload = { ...record.payload, type, title: title.trim() || undefined };
      await api.push([{ ...record, payload: JSON.parse(JSON.stringify(payload)), baseVersion: record.version }]);
      dialog.close(); onsaved();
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
</script>

<dialog bind:this={dialog} aria-labelledby="workout-title">
  {#if record}
    <form onsubmit={save}>
      <div class="spread">
        <h2 id="workout-title">{s.title ?? exerciseLabel(s.type)}</h2>
        <button type="button" class="icon" aria-label="Close" onclick={() => dialog.close()}>✕</button>
      </div>
      <p class="small muted">
        {new Date(record.startTime).toLocaleDateString(undefined, { weekday: 'long', month: 'long', day: 'numeric', timeZone: tz() })},
        {time(record.startTime, tz())}{record.endTime ? `–${time(record.endTime, tz())}` : ''} · {originLabel(record.provenance.origin)}{record.userEdited ? ' (edited)' : ''}
      </p>
      <dl class="stats">
        {#if minutes}<div><dt>Duration</dt><dd>{duration(minutes)}</dd></div>{/if}
        {#if s.distanceM}<div><dt>Distance</dt><dd>{distance(s.distanceM, units())}</dd></div>{/if}
        {#if pace}<div><dt>Pace</dt><dd>{pace}</dd></div>{/if}
        {#if speed}<div><dt>Speed</dt><dd>{speed}</dd></div>{/if}
        {#if s.elevationGainM != null}<div><dt>Climb</dt><dd>{units() === 'IMPERIAL' ? `${num(s.elevationGainM * 3.28084)} ft` : `${num(s.elevationGainM)} m`}</dd></div>{/if}
        {#if s.activeKcal != null}<div><dt>Active calories</dt><dd>{num(s.activeKcal)} kcal</dd></div>{/if}
      </dl>
      {#if s.route?.length}
        <RouteMap points={s.route} label={`Route of ${s.title ?? exerciseLabel(s.type)}, ${distance(s.distanceM, units())}`} />
      {/if}
      <fieldset disabled={busy}>
        <label>Type <select bind:value={type}>{#each types as t}<option value={t}>{exerciseLabel(t)}</option>{/each}</select></label>
        <label>Title <input bind:value={title} maxlength="200" placeholder={exerciseLabel(type)} /></label>
      </fieldset>
      {#if record.provenance.origin !== ORIGIN_ANVILFIT && !record.provenance.origin.startsWith('import:')}
        <p class="small muted">Changes are kept in AnvilFit; later syncs from {originLabel(record.provenance.origin)} won't overwrite them.</p>
      {/if}
      {#if error}<p class="error" role="alert">{error}</p>{/if}
      <div class="spread actions">
        <button type="button" class="danger" disabled={busy} onclick={remove}>Delete</button>
        <div class="row">
          <button type="button" onclick={() => dialog.close()}>Cancel</button>
          <button class="primary" disabled={busy}>Save changes</button>
        </div>
      </div>
    </form>
  {/if}
</dialog>

<style>
  dialog {
    border: 1px solid var(--border); border-radius: var(--radius); padding: 20px; width: min(760px, calc(100vw - 24px));
    background: var(--surface-1); color: var(--text-primary); max-height: calc(100vh - 32px);
  }
  dialog::backdrop { background: rgba(0, 0, 0, 0.45); }
  h2 { margin: 0; }
  form { display: grid; gap: 12px; }
  form > p { margin: 0; }
  .stats { display: grid; grid-template-columns: repeat(auto-fill, minmax(110px, 1fr)); gap: 12px; margin: 0; }
  dt { font-size: 0.8rem; color: var(--text-secondary); }
  dd { margin: 0; font-size: 1.2rem; font-weight: 600; font-variant-numeric: tabular-nums; }
  fieldset { border: 0; padding: 0; margin: 0; display: grid; gap: 12px; grid-template-columns: 1fr 2fr; min-width: 0; }
  .icon { border: 0; background: none; font-size: 1rem; }
  @media (max-width: 520px) { fieldset { grid-template-columns: 1fr; } }
</style>
