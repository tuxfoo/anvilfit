<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!--
  Progress photos: front, side and back per date, retroactive (the date comes from the photo when it
  says when it was taken), a gallery by date, and two dates side by side. A coach viewing an assigned
  member can take them for the member; they're saved to the member's account, marked as the coach's.
  Private by default: coaches see only the ones they took unless the member shares them (Account).
-->
<script lang="ts">
  import { keepDraft } from '../lib/recovery.svelte';
  import { latestOnly } from '../lib/latest';
  import { onceWhileBusy } from '../lib/resilience';
  import { showDialog } from '../lib/dialog';
  import Trans from './Trans.svelte';
  import { intlLocale, t } from '../lib/i18n.svelte';
  import { api, newId } from '../lib/api';
  import { dateTime, isoToZoned, nowZoned, zonedToIso } from '../lib/format';
  import { noFuture } from '../lib/noFuture';
  import { uploadPhoto } from '../lib/media';
  import { enteredByLabel, myCoachTag, session, tz, type PersonRef } from '../lib/session.svelte';
  import { KINDS, ORIGIN_ANVILFIT, type SyncChange, type SyncRecord } from '../lib/types';
  import Photo from './Photo.svelte';

  type Pose = 'FRONT' | 'SIDE' | 'BACK' | 'OTHER';
  interface P { pose: Pose; photos: string[]; note?: string; enteredBy?: string }
  const POSES: { pose: Pose; label: string }[] = (['FRONT', 'SIDE', 'BACK', 'OTHER'] as const).map((pose) => ({ pose, get label() { return t(`progressPhotos.poseName.${pose}`); } }));
  const label = (p: Pose) => POSES.find((x) => x.pose === p)!.label;

  let records = $state<SyncRecord[]>([]);
  let coaches = $state<PersonRef[]>([]);
  let error = $state('');
  let saved = $state('');
  let busy = $state(false);
  const viewing = $derived(session.viewing);

  // New set.
  let at = $state(nowZoned(tz()));
  let atFromPhoto = $state<string | null>(null);
  let atTouched = $state(false);
  let slots = $state<Record<Pose, string | null>>({ FRONT: null, SIDE: null, BACK: null, OTHER: null });
  let uploading = $state<Pose | null>(null);
  let note = $state('');

  let dialog: HTMLDialogElement;
  function showPhoto(id: string, title: string) {
    viewer = { id, title };
    showDialog(dialog);
  }
  let viewer = $state<{ id: string; title: string } | null>(null);
  let cmpA = $state('');
  let cmpB = $state('');
  let cmpPose = $state<Pose>('FRONT');

  const gate = latestOnly();
  async function load() {
    const run = gate.start();
    const to = new Date(Date.now() + 86_400_000).toISOString();
    try {
      const data = await api.get<SyncRecord[]>(`/records?kinds=${KINDS.progressPhoto}&from=2000-01-01T00:00:00Z&to=${to}`);
      if (gate.stale(run)) return;
      records = data;
      if (!viewing) coaches = await api.get<PersonRef[]>('/me/coaches');
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : t('progressPhotos.couldNotLoad'); }
  }
  load();

  const day = (r: SyncRecord) => dateTime(r.startTime, tz()).split(',')[0];
  const dateKey = (r: SyncRecord) => isoToZoned(r.startTime, tz()).slice(0, 10);
  const groups = $derived.by(() => {
    const m = new Map<string, SyncRecord[]>();
    for (const r of [...records].sort((a, b) => b.startTime.localeCompare(a.startTime))) {
      const k = dateKey(r); m.set(k, [...(m.get(k) ?? []), r]);
    }
    return [...m.entries()];
  });
  $effect(() => { if (groups.length >= 2 && !cmpA) { cmpA = groups[groups.length - 1][0]; cmpB = groups[0][0]; } });
  const pick = (k: string, pose: Pose) => groups.find(([d]) => d === k)?.[1].find((r) => (r.payload as unknown as P).pose === pose) ?? null;

  async function choose(pose: Pose, e: Event) {
    const input = e.currentTarget as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (!file) return;
    uploading = pose; error = ''; saved = '';
    try {
      const img = await uploadPhoto(file, { asMember: !!viewing });
      slots[pose] = img.id;
      // Retroactive photos: use the date the camera recorded, unless a date was typed in.
      if (img.takenAt && !atTouched) { at = img.takenAt.slice(0, 16); atFromPhoto = at; }
    } catch (err) { error = err instanceof Error ? err.message : t('progressPhotos.uploadFailed'); }
    finally { uploading = null; }
  }

  async function save(e: SubmitEvent) {
    e.preventDefault();
    const filled = POSES.filter((p) => slots[p.pose]);
    if (!filled.length) { error = t('progressPhotos.addOne'); return; }
    if (busy) return;
    busy = true; error = ''; saved = '';
    const startTime = zonedToIso(at, tz());
    const changes: SyncChange[] = filled.map((p) => ({
      id: newId(), kind: KINDS.progressPhoto, provenance: { origin: ORIGIN_ANVILFIT }, startTime,
      payload: JSON.parse(JSON.stringify({ pose: p.pose, photos: [slots[p.pose]], note: note.trim() || undefined })),
    }));
    try {
      await api.push(changes, { asMember: !!viewing });
      saved = viewing ? t('progressPhotos.savedFor', { count: changes.length, name: viewing.displayName || viewing.email }) : t('progressPhotos.saved', { count: changes.length });
      slots = { FRONT: null, SIDE: null, BACK: null, OTHER: null }; note = ''; atTouched = false; atFromPhoto = null; at = nowZoned(tz());
      await load();
    } catch (err) { error = err instanceof Error ? err.message : t('common.couldNotSave'); }
    finally { busy = false; }
  }

  const canDelete = (r: SyncRecord) => !viewing || (r.payload as unknown as P).enteredBy === myCoachTag();
  const remove = onceWhileBusy(async (r: SyncRecord) => {
    if (!confirm(t('progressPhotos.confirmDelete'))) return;
    try { await api.remove(r, { asMember: !!viewing }); await load(); }
    catch (err) { error = err instanceof Error ? err.message : t('common.couldNotDelete'); }
  });

  keepDraft('ProgressPhotos', () => atTouched || note || Object.values(slots).some(Boolean) ? { at, atTouched, atFromPhoto, slots, note } : undefined, (draft) => {
    ({ at, atTouched, atFromPhoto, slots, note } = draft);
  });
</script>

<section class="card pp">
  <h2>{t('progressPhotos.progressPhotos')}</h2>
  <p class="small muted">
    {#if viewing}
      <Trans key="progressPhotos.forMember" values={{ name: viewing.displayName || viewing.email }}>{#snippet strong(s: string)}<strong>{s}</strong>{/snippet}</Trans>
      {#if !session.memberSettings?.shareProgressPhotos}{t('progressPhotos.onlyYours')}{/if}
    {:else}
      {session.settings?.shareProgressPhotos ? t('progressPhotos.introShared') : t('progressPhotos.introPrivate')}
      {t('progressPhotos.stripped')}
    {/if}
  </p>

  <form onsubmit={save}>
    <div class="slots">
      {#each POSES.slice(0, 3).concat(slots.OTHER ? [POSES[3]] : []) as p (p.pose)}
        <div class="slot">
          {#if slots[p.pose]}
            <Photo id={slots[p.pose]!} thumb alt={p.label} size={100} height={150} />
            <button type="button" class="small-btn" aria-label={t('progressPhotos.removePose', { pose: p.label })} onclick={() => (slots[p.pose] = null)}>{t('progressPhotos.remove')}</button>
          {:else}
            <label class="add" class:busy={uploading === p.pose}>
              <span>{uploading === p.pose ? t('progressPhotos.uploading') : t('progressPhotos.addPose', { pose: p.label })}</span>
              <input type="file" aria-invalid={error === t('progressPhotos.addOne')} aria-describedby={error === t('progressPhotos.addOne') ? 'photos-error' : undefined} accept="image/*" onchange={(e) => choose(p.pose, e)} disabled={uploading != null} />
            </label>
          {/if}
        </div>
      {/each}
    </div>
    <div class="row wrap">
      <label>{t('progressPhotos.taken')} <input type="datetime-local" bind:value={at} use:noFuture={tz()} required oninput={() => (atTouched = true)} /></label>
      <label class="grow">{t('progressPhotos.note')} <input bind:value={note} maxlength="2000" placeholder={t('progressPhotos.optionalEGStart')} /></label>
    </div>
    {#if atFromPhoto && at === atFromPhoto}<p class="small muted">{t('progressPhotos.dateTimeFromPhoto')}</p>{/if}
    {#if error}<p class="error small" id="photos-error" role="alert">{error} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.reload')}</button></p>{/if}
    <p class="small" role="status" class:sr-only={!saved}>{saved}</p>
    <div><button class="primary" disabled={busy || uploading != null}>{t('progressPhotos.savePhotos')}</button></div>
  </form>

  {#if groups.length >= 2}
    <h3>{t('progressPhotos.compare')}</h3>
    <div class="row wrap">
      <label>{t('progressPhotos.from')} <select bind:value={cmpA}>{#each groups as [k, rs]}<option value={k}>{day(rs[0])}</option>{/each}</select></label>
      <label>{t('progressPhotos.to')} <select bind:value={cmpB}>{#each groups as [k, rs]}<option value={k}>{day(rs[0])}</option>{/each}</select></label>
      <label>{t('progressPhotos.pose')} <select bind:value={cmpPose}>{#each POSES as p}<option value={p.pose}>{p.label}</option>{/each}</select></label>
    </div>
    <div class="compare">
      {#each [cmpA, cmpB] as k, i (i)}
        {@const r = pick(k, cmpPose)}
        <figure>
          {#if r}<Photo id={(r.payload as unknown as P).photos[0]} alt={t('photos.poseOn', { pose: label(cmpPose), date: day(r) })} />
          {:else}<div class="none small muted">{t('progressPhotos.noneThatDay', { pose: label(cmpPose).toLocaleLowerCase(intlLocale()) })}</div>{/if}
          <figcaption class="small">{groups.find(([d]) => d === k) ? day(groups.find(([d]) => d === k)![1][0]) : ''}</figcaption>
        </figure>
      {/each}
    </div>
  {/if}

  <h3>{t('progressPhotos.allPhotos')}</h3>
  {#each groups as [k, rs] (k)}
    <div class="day">
      <div class="small"><strong>{day(rs[0])}</strong>
        {#if (rs[0].payload as unknown as P).note}<span class="muted"> · {(rs[0].payload as unknown as P).note}</span>{/if}
        {#if enteredByLabel((rs[0].payload as unknown as P).enteredBy, coaches)}<span class="badge">{enteredByLabel((rs[0].payload as unknown as P).enteredBy, coaches)}</span>{/if}
      </div>
      <div class="thumbs">
        {#each rs as r (r.id)}
          {@const p = r.payload as unknown as P}
          <div class="t">
            <button type="button" class="open" onclick={() => showPhoto(p.photos[0], t('progressPhotos.viewerTitle', { pose: label(p.pose), day: day(r) }))} aria-label={t('progressPhotos.show', { pose: label(p.pose), day: day(r) })}>
              <Photo id={p.photos[0]} thumb alt="" size={90} height={135} />
            </button>
            <span class="small muted">{label(p.pose)}</span>
            {#if canDelete(r)}<button type="button" class="del" onclick={() => remove(r)} aria-label={t('progressPhotos.deletePose', { pose: label(p.pose) })}>{t('common.delete')}</button>{/if}
          </div>
        {/each}
      </div>
    </div>
  {:else}
    <p class="small muted">{t('progressPhotos.noProgressPhotosYet')}</p>
  {/each}

  <dialog bind:this={dialog} class="viewer" aria-labelledby="photo-title" onclose={() => (viewer = null)}>
    {#if viewer}
      <div class="spread"><h2 id="photo-title" tabindex="-1">{viewer.title}</h2><button type="button" onclick={() => dialog.close()}>{t('common.close')}</button></div>
      <Photo id={viewer.id} alt={viewer.title} />
    {/if}
  </dialog>
</section>

<style>
  .pp { display: grid; gap: 12px; margin: 16px 0; }
  .pp h2, .pp p { margin: 0; }
  h3 { font-size: 0.85rem; margin: 8px 0 0; color: var(--text-secondary); font-weight: 600; text-transform: uppercase; letter-spacing: 0.04em; }
  form { display: grid; gap: 10px; }
  .slots { display: flex; gap: 12px; flex-wrap: wrap; }
  .slot { display: grid; gap: 6px; justify-items: start; }
  .add { width: 100px; height: 150px; border: 1px dashed var(--border); border-radius: 8px; display: grid; place-items: center; cursor: pointer; color: var(--text-secondary); }
  .add.busy { cursor: progress; }
  .add:focus-within { outline: 2px solid var(--focus); outline-offset: 2px; }
  .add input { position: absolute; width: 1px; height: 1px; opacity: 0; }
  .wrap { flex-wrap: wrap; gap: 12px; align-items: end; }
  .grow { flex: 1; min-width: 200px; }
  .compare { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
  figure { margin: 0; display: grid; gap: 4px; }
  figure :global(img) { max-height: 420px; object-fit: contain; width: 100%; background: var(--surface-2); }
  .none { min-height: 200px; display: grid; place-items: center; background: var(--surface-2); border-radius: 8px; text-align: center; padding: 8px; }
  .day { border-top: 1px solid var(--border); padding-top: 8px; display: grid; gap: 6px; }
  .badge { margin-left: 8px; font-size: 0.75rem; padding: 1px 8px; border-radius: 999px; background: var(--surface-2); }
  .thumbs { display: flex; gap: 10px; flex-wrap: wrap; }
  .t { display: grid; justify-items: center; gap: 2px; }
  .del { border: 0; background: none; padding: 0; color: var(--danger); font-size: 0.8rem; }
  .del:hover { text-decoration: underline; }
  .open { border: 0; padding: 0; background: none; cursor: zoom-in; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
  .viewer[open] { width: calc(100% - 32px); height: calc(100% - 32px); color: var(--text-primary); background: var(--surface-1); border: 1px solid var(--border); border-radius: var(--radius); padding: 12px; display: grid; grid-template-rows: auto 1fr; gap: 8px; overflow: auto; }
  .viewer :global(img) { max-height: calc(100vh - 110px); margin: 0 auto; object-fit: contain; }
</style>
