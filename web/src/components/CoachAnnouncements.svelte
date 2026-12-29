<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Announcements from a coach to any mix of members and groups: written with formatting and videos,
     shown on the members' Today page. Members reply privately (Messages). -->
<script lang="ts">
  import { keepDraft } from '../lib/recovery.svelte';
  import FileChip from './FileChip.svelte';
  import type { StoredFile } from '../lib/attachments';
  import FileAttach from './FileAttach.svelte';
  import { latestOnly } from '../lib/latest';
  import { onceWhileBusy } from '../lib/resilience';
  import Trans from './Trans.svelte';
  import { t } from '../lib/i18n.svelte';
  import { untrack } from 'svelte';
  import { api } from '../lib/api';
  import { relativeTime } from '../lib/format';
  import { session, type PersonRef } from '../lib/session.svelte';
  import { audienceLabel, type Announcement, type Group } from '../lib/tasks';
  import AudiencePicker from './AudiencePicker.svelte';
  import Markdown from './Markdown.svelte';
  import RichEditor from './RichEditor.svelte';
  import PhotoAttach from './PhotoAttach.svelte';
  import PhotoGallery from './PhotoGallery.svelte';
  import { galleryPhotos } from '../lib/markdown';

  let uploading = $state(false);

  let { members, groups, preset }: { members: PersonRef[]; groups: Group[]; preset?: { memberIds: string[]; groupIds: string[] } } = $props();

  const MAX = 10000;
  let list = $state<Announcement[] | null>(null);
  let body = $state('');
  let files = $state<StoredFile[]>([]);
  let photos = $state<string[]>([]);
  let memberIds = $state<string[]>(untrack(() => preset?.memberIds ?? []));
  let groupIds = $state<string[]>(untrack(() => preset?.groupIds ?? []));
  let editing = $state<Announcement | null>(null);
  let busy = $state(false);
  let error = $state('');
  let saved = $state('');
  let formEl = $state<HTMLElement>();

  const gate = latestOnly();
  async function load() {
    const run = gate.start();
    try {
      const data = await api.get<Announcement[]>('/coach/announcements');
      if (gate.stale(run)) return;
      list = data;
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : t('common.somethingWrong'); }
  }
  load();

  const ready = $derived(body.trim().length > 0 && body.length <= MAX && (memberIds.length + groupIds.length) > 0);

  async function send(e: SubmitEvent) {
    e.preventDefault();
    if (!ready) { error = !body.trim() ? t('coachAnnouncements.writeFirst') : !(memberIds.length + groupIds.length) ? t('coachAnnouncements.chooseWho') : t('coachAnnouncements.tooLong'); return; }
    if (busy || uploading) return;
    busy = true; error = ''; saved = '';
    try {
      const payload = { body, memberIds, groupIds, photos, files };
      if (editing) await api.put(`/coach/announcements/${editing.id}`, payload); else await api.post('/coach/announcements', payload);
      saved = editing ? t('coachAnnouncements.updated') : t('coachAnnouncements.posted');
      reset();
      await load();
    } catch (err) { error = err instanceof Error ? err.message : t('coachAnnouncements.couldNotPost'); }
    finally { busy = false; }
  }
  function reset() { editing = null; body = ''; photos = []; files = []; memberIds = []; groupIds = []; }
  function edit(a: Announcement) {
    if (hasWork() && !confirm(t('common.discardDraft'))) return;
    editing = a; body = a.body; files = a.files ?? []; photos = a.photos ?? []; memberIds = a.members.map((m) => m.id); groupIds = a.groups.map((g) => g.id); saved = ''; error = '';
    formEl?.querySelector<HTMLButtonElement>('[aria-haspopup="dialog"]')?.focus({ preventScroll: true });
    formEl?.scrollIntoView({ behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth', block: 'start' });
  }
  const remove = onceWhileBusy(async (a: Announcement) => {
    if (!confirm(t('coachAnnouncements.confirmDelete'))) return;
    try { await api.del(`/coach/announcements/${a.id}`); if (editing?.id === a.id) reset(); await load(); }
    catch (err) { error = err instanceof Error ? err.message : t('common.couldNotDelete'); }
  });

  const hasWork = () => editing || body || files.length || photos.length;
  keepDraft('announcement:' + JSON.stringify(untrack(() => preset)), () => hasWork() ? { body, photos, files, memberIds, groupIds, editing } : undefined, (draft) => {
    ({ body, photos, files, memberIds, groupIds, editing } = draft);
  });
</script>

<section class="card" aria-labelledby="ann-compose">
  <h2 id="ann-compose">{editing ? t('coachAnnouncements.edit') : t('coachAnnouncements.new')}</h2>
  <p class="small muted">{t('coachAnnouncements.showsTheirTodayPage')}</p>
  <form class="form" onsubmit={send} bind:this={formEl}>
    <AudiencePicker errorId={error === t('coachAnnouncements.chooseWho') ? 'coachAnnouncements-error' : undefined} {members} {groups} bind:memberIds bind:groupIds label={t('coachAnnouncements.to')} />
    <RichEditor required errorId={error === t('coachAnnouncements.writeFirst') || error === t('coachAnnouncements.tooLong') ? 'coachAnnouncements-error' : undefined}
      bind:value={body} bind:photos maxPhotos={4 - files.length} label={t('coachAnnouncements.label')} placeholder={t('coachAnnouncements.eGCheckIns')} maxlength={MAX} />
    <div class="row">
      <PhotoAttach bind:photos max={4 - files.length} disabled={busy || uploading} />
      {#key editing}<FileAttach bind:files={files} photos={photos.length} bind:uploading disabled={busy} />{/key}
    </div>
    {#if error}<p class="error small" id="coachAnnouncements-error" role="alert">{error} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.reload')}</button></p>{/if}
    <p class="small" role="status" class:sr-only={!saved}>{saved}</p>
    <div class="row">
      <button class="primary" disabled={uploading || busy}>{editing ? t('coachAnnouncements.saveChanges') : t('coachAnnouncements.post')}</button>
      {#if editing}<button type="button" onclick={reset}>{t('common.cancel')}</button>{/if}
    </div>
  </form>
</section>

<section class="card" aria-labelledby="ann-sent">
  <h2 id="ann-sent">{t('coachAnnouncements.sent')}</h2>
  {#if list == null}{#if !error}<p class="small muted">{t('common.loading')}</p>{/if}
  {:else if !list.length}<p class="small muted">{t('coachAnnouncements.nothingSentYet')}</p>
  {:else}
    <ul>
      {#each list as a (a.id)}
        <li>
          <div class="spread meta">
            <span class="small muted"><Trans key="coachAnnouncements.toLine" values={{ who: audienceLabel(a.members, a.groups), when: relativeTime(a.createdAt) }}>{#snippet strong(s: string)}<strong>{s}</strong>{/snippet}</Trans>{a.editedAt ? t('comments.edited') : ''}{a.author && a.author.id !== session.me?.userId ? t('coachAnnouncements.byName', { name: a.author.displayName || a.author.email }) : ''}</span>
            <span class="row">
              <button class="small-btn" onclick={() => edit(a)}>{t('common.edit')}</button>
              <button class="small-btn danger" onclick={() => remove(a)}>{t('common.delete')}</button>
            </span>
          </div>
          <Markdown source={a.body} />
          {#each a.files ?? [] as file (file.id)}<FileChip {file} />{/each}
          <PhotoGallery photos={galleryPhotos(a.photos, a.body)} alt={t('coachAnnouncements.pictureAnnouncement')} size={72} />
        </li>
      {/each}
    </ul>
  {/if}
</section>

<style>
  section + section { margin-top: 16px; }
  h2 { margin: 0 0 4px; }
  .form { display: grid; gap: 12px; margin-top: 8px; }
  ul { list-style: none; padding: 0; margin: 0; }
  li { border-top: 1px solid var(--border); padding: 10px 0; }
  .meta { gap: 12px; align-items: center; }
  .row { display: flex; gap: 8px; align-items: center; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
</style>
