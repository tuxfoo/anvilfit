<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- The comment thread on one entry (workout or food): the member and their coaches talk about it.
     Coaches viewing a member can comment too; comments are saved on the member's entry. -->
<script lang="ts">
  import FileChip from './FileChip.svelte';
  import type { StoredFile } from '../lib/attachments';
  import FileAttach from './FileAttach.svelte';
  import Avatar from '../components/Avatar.svelte';
  import { commentKey, keepDraft } from '../lib/recovery.svelte';
  import { latestOnly } from '../lib/latest';
  import { t } from '../lib/i18n.svelte';
  import { untrack } from 'svelte';
  import { SvelteMap } from 'svelte/reactivity';
  import { api, forMember } from '../lib/api';
  import { dateTime } from '../lib/format';
  import { MAX_COMMENT_PHOTOS, type Comment } from '../lib/comments';
  import Markdown from './Markdown.svelte';
  import RichEditor from './RichEditor.svelte';
  import { galleryPhotos } from '../lib/markdown';
  import { uploadPhoto } from '../lib/media';
  import { session, tz } from '../lib/session.svelte';
  import Photo from './Photo.svelte';
  import VoiceNote from './VoiceNote.svelte';
  import VoiceRecorder from './VoiceRecorder.svelte';
  import ReactionBar, { type ReactionCount } from './ReactionBar.svelte';
  import ReportDialog from './ReportDialog.svelte';

  let uploading = $state(false);

  let { recordId, onchange, onread, memberId, title = t('comments.title'), placeholder, empty, reactToThread = true, senderOnly = false }: {
    recordId: string; onchange?: () => void; onread?: (last?: Comment) => void;
    /** Whose account the thread is in, when it isn't the member being viewed (e.g. a coach's messages). */
    memberId?: string;
    title?: string; placeholder?: string; empty?: string;
    /** Show reactions on the thread's subject (an entry) as well as on each comment. */
    reactToThread?: boolean;
    /** Only authors delete (direct messages); on your own entries you can also remove others' comments. */
    senderOnly?: boolean;
  } = $props();
  /** Adds whose thread it is to a path: the explicit member, or the member being viewed. */
  const at = (path: string) => memberId ? `${path}${path.includes('?') ? '&' : '?'}member=${encodeURIComponent(memberId)}` : forMember(path);

  const batch = 50;
  let limit = $state(batch);
  let comments = $state.raw<Comment[]>([]);
  const visible = $derived(comments.slice(-limit));
  // Adding older rows must not reset local toggles in already mounted ReactionBars.
  const reactions = new SvelteMap<string, ReactionCount[]>();
  let loading = $state(true);
  const errorId = $props.id();
  let errorField = $state('');
  let error = $state('');
  let body = $state('');
  let files = $state<StoredFile[]>([]);
  let photos = $state<string[]>([]);
  let voice = $state<string | null>(null);
  let busy = $state(false);
  let editing = $state<string | null>(null);
  let editBody = $state('');
  let section: HTMLElement;
  keepDraft(() => commentKey(recordId, memberId), () => {
    // Native dialogs can stay mounted after Cancel.
    if (section.closest('dialog')?.open === false) return;
    if (body || files.length || photos.length || voice || editing) return { body, photos, files, voice, editing, editBody };
  }, (fields) => {
    ({ body, photos, files, voice, editing, editBody } = fields);
  });

  const viewing = $derived(session.viewing);
  const ownEntry = $derived(memberId ? memberId === session.me?.userId : !viewing);

  // Another thread opened (or the dialog closed) before this answered: drop it.
  const gate = latestOnly();
  // Keep target URLs bounded even after expanding a long thread and posting again.
  async function loadReactions(ids: string[], run: number) {
    for (let i = 0; i < ids.length; i += batch + 1) {
      const targets = ids.slice(i, i + batch + 1);
      const r = await api.get<Record<string, ReactionCount[]>>(at(`/reactions?targets=${targets.join(',')}`));
      if (gate.stale(run)) return;
      for (const id of targets) reactions.set(id, r[id] ?? []);
    }
  }

  let fetching = $state(false);
  async function older() {
    const run = gate.start();
    fetching = true;
    try {
      const previous = comments.slice(-limit - batch, -limit);
      await loadReactions(previous.map(c => c.id), run);
      if (gate.stale(run)) return;
      limit += batch;
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : t('comments.couldNotLoad'); }
    finally { if (!gate.stale(run)) fetching = false; }
  }

  async function load(initial = false) {
    const run = gate.start();
    fetching = true;
    try {
      const got = await api.get<Comment[]>(at(`/comments?record=${encodeURIComponent(recordId)}`));
      if (gate.stale(run)) return;
      comments = got;
      // A restored draft may be editing an older comment.
      if (editing) {
        const index = got.findIndex(c => c.id === editing);
        if (index >= 0) limit = Math.max(limit, got.length - index);
      }
      const ids = visible.map(c => c.id);
      if (reactToThread) ids.unshift(recordId);
      await loadReactions(ids, run);
      if (gate.stale(run)) return;
      if (initial && onread) onread(got.at(-1));
      else onchange?.();
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : t('comments.couldNotLoad'); }
    finally { if (!gate.stale(run)) { loading = false; fetching = false; } }
  }
  // Reload only when the thread changes. A prop passed as an expression re-runs effects whenever the
  // parent's source changes, even to the same value; $derived only notifies on a real change.
  const threadId = $derived(recordId);
  $effect(() => {
    void threadId;
    body = ''; photos = []; files = []; voice = null; editing = null; editBody = '';
    loading = true; comments = []; reactions.clear(); error = '';
    limit = batch;
    untrack(() => load(true));
  });

  async function addPhotos(e: Event) {
    const input = e.currentTarget as HTMLInputElement;
    const selected = [...(input.files ?? [])].slice(0, MAX_COMMENT_PHOTOS - photos.length - files.length);
    input.value = '';
    if (busy) return;
    busy = true; error = ''; errorField = '';
    try { for (const f of selected) photos = [...photos, (await uploadPhoto(f, memberId ? { memberId } : { asMember: !!viewing })).id]; }
    catch (err) { errorField = 'photo'; error = err instanceof Error ? err.message : t('comments.couldNotUpload'); }
    finally { busy = false; }
  }

  async function send(e: SubmitEvent) {
    e.preventDefault();
    if (uploading) return;
    if (!body.trim() && !photos.length && !files.length && !voice) return;
    if (busy) return;
    busy = true; error = ''; errorField = '';
    try {
      await api.post(at('/comments'), { recordId, body, photos, files, voice });
      body = ''; photos = []; files = []; voice = null;
      await load();
    } catch (err) { errorField = 'new'; error = err instanceof Error ? err.message : t('comments.couldNotPost'); }
    finally { busy = false; }
  }

  async function saveEdit(c: Comment) {
    if (busy) return;
    busy = true; error = ''; errorField = '';
    try { await api.put(at(`/comments/${c.id}`), { body: editBody, photos: c.photos }); editing = null; await load(); }
    catch (err) { errorField = 'edit'; error = err instanceof Error ? err.message : t('common.couldNotSave'); }
    finally { busy = false; }
  }

  async function remove(c: Comment) {
    if (!confirm(c.mine ? t('comments.confirmDeleteOwn') : t('comments.confirmDeleteOther', { name: c.author?.displayName || c.author?.email || t('comments.someone') }))) return;
    if (busy) return;
    busy = true; error = ''; errorField = '';
    try { await api.del(at(`/comments/${c.id}`)); await load(); }
    catch (err) { error = err instanceof Error ? err.message : t('common.couldNotDelete'); }
    finally { busy = false; }
  }

  const who = (c: Comment) => (c.mine ? t('comments.you') : c.author ? c.author.displayName || c.author.email : t('comments.deletedAccount'));
  let reportDialog: ReportDialog;
</script>

<section bind:this={section} class="thread" aria-label={t('comments.title')}>
  <div class="spread head">
    <h3>{comments.length ? t('comments.titleCount', { title, count: comments.length }) : title}</h3>
    {#if !loading && reactToThread}<ReactionBar targetId={recordId} reactions={reactions.get(recordId)} {memberId} />{/if}
  </div>
  {#if loading}
    <p class="small muted">{t('common.loading')}</p>
  {:else}
    {#if comments.length > limit}
      <button type="button" disabled={busy || fetching} onclick={older}>{t('comments.showMore', { count: comments.length - limit })}</button>
    {/if}
    {#each visible as c (c.id)}
      <article class="comment" class:mine={c.mine}>
        <div class="meta small">
          {#if c.author}<Avatar id={c.author.id} picture={c.author.picture} name={c.author.displayName || c.author.email} />{/if}
          <strong>{who(c)}</strong>
          <span class="muted">{dateTime(c.createdAt, tz())}{c.editedAt ? t('comments.edited') : ''}</span>
          <span class="acts">
            {#if c.mine && editing !== c.id}<button type="button" class="link" onclick={() => { editing = c.id; editBody = c.body; }}>{t('common.edit')}</button>{/if}
            {#if c.mine || (ownEntry && !senderOnly)}<button type="button" class="link danger" onclick={() => remove(c)}>{t('common.delete')}</button>{/if}
            {#if !c.mine && c.author}<button type="button" class="link" onclick={() => reportDialog.open({ kind: 'comment', id: c.id, label: t('comments.reportLabel', { name: who(c) }), person: c.author })}>{t('comments.report')}</button>{/if}
          </span>
        </div>
        {#if editing === c.id}
          <RichEditor compact autofocus existingPhotos={c.photos} errorId={error && errorField === 'edit' ? errorId : undefined} bind:value={editBody} rows={3} maxlength={4000} label={t('comments.editLabel')} {memberId} />
          <div class="row"><button type="button" onclick={() => (editing = null)}>{t('common.cancel')}</button><button type="button" class="primary" disabled={busy} onclick={() => saveEdit(c)}>{t('common.save')}</button></div>
        {:else}
          {#if c.body}<Markdown source={c.body} photos={c.photos} {memberId} />{/if}
        {/if}
        {#if galleryPhotos(c.photos, c.body).length}
          <div class="photos">{#each galleryPhotos(c.photos, c.body) as p (p)}<Photo id={p} thumb alt={t('comments.photoIn')} size={96} {memberId} />{/each}</div>
        {/if}
        {#each c.files ?? [] as file (file.id)}<FileChip {file} {memberId} />{/each}
        {#if c.voice}<VoiceNote id={c.voice} {memberId} label={t('voice.from', { name: who(c) })} />{/if}
        <ReactionBar targetId={c.id} reactions={reactions.get(c.id)} small {memberId} />
      </article>
    {:else}
      <p class="small muted">{empty ?? (viewing ? t('comments.emptyViewing', { name: viewing.displayName || viewing.email }) : t('comments.empty'))}</p>
    {/each}
    <form class="new" onsubmit={send}>
      {#key threadId}<RichEditor compact errorId={error && errorField === 'new' ? errorId : undefined} bind:value={body} bind:photos maxPhotos={MAX_COMMENT_PHOTOS - files.length} {memberId} asMember={!memberId && !!viewing}
        rows={2} maxlength={4000} placeholder={placeholder ?? (viewing ? t('comments.placeholderViewing') : t('comments.placeholder'))} label={t('comments.newLabel')} />{/key}
      {#if galleryPhotos(photos, body).length}
        <div class="photos">
          {#each galleryPhotos(photos, body) as p (p)}
            <span class="pending"><Photo id={p} thumb alt={t('comments.photoToAttach')} size={64} {memberId} /><button type="button" class="x" aria-label={t('comments.removePhoto')} onclick={() => (photos = photos.filter((x) => x !== p))}>✕</button></span>
          {/each}
        </div>
      {/if}
      <div class="spread">
        <span class="adds">
        <label class="attach small" class:disabled={busy || uploading || photos.length + files.length >= MAX_COMMENT_PHOTOS}>
          {t('comments.addPhoto')}
          <input aria-describedby={error && errorField === 'photo' ? errorId : undefined} type="file" accept="image/*" multiple onchange={addPhotos} disabled={busy || uploading || photos.length + files.length >= MAX_COMMENT_PHOTOS} />
        </label>
        {#key threadId}<FileAttach bind:files bind:uploading photos={photos.length} disabled={busy} />{/key}
        <VoiceRecorder bind:voice disabled={busy} {memberId} asMember={!memberId && !!viewing} />
        </span>
        <button class="primary" disabled={busy || uploading || (!body.trim() && !photos.length && !files.length && !voice)}>{t('comments.post')}</button>
      </div>
    </form>
  {/if}
  {#if error}<p class="error small" id={errorId} role="alert">{error} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.reload')}</button></p>{/if}
</section>

<ReportDialog bind:this={reportDialog} onblocked={load} />

<style>
  .head { gap: 8px; flex-wrap: wrap; }
  .thread { display: grid; gap: 10px; border-top: 1px solid var(--border); padding-top: 12px; }
  h3 { font-size: 0.85rem; margin: 0; color: var(--text-secondary); font-weight: 600; text-transform: uppercase; letter-spacing: 0.04em; }
  .comment { background: var(--surface-2); border-radius: 8px; padding: 8px 10px; display: grid; gap: 4px; }
  .comment.mine { border-left: 3px solid var(--accent); }
  .meta { display: flex; gap: 8px; align-items: baseline; flex-wrap: wrap; }
  .acts { margin-left: auto; display: flex; gap: 8px; }
  .photos { display: flex; gap: 6px; flex-wrap: wrap; }
  .new { display: grid; gap: 6px; }
  .adds { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
  .link { border: 0; background: none; padding: 0; cursor: pointer; color: var(--accent-text); font-size: inherit; }
  .link.danger { color: var(--danger, #c0392b); }
  /* The same look as Attach file beside it. */
  .attach { position: relative; display: inline-flex; align-items: center; min-height: var(--target); padding: 6px 10px; border: 1px dashed var(--border); border-radius: 8px; cursor: pointer; }
  .attach.disabled { opacity: 0.5; cursor: default; }
  .attach input { position: absolute; width: 1px; height: 1px; opacity: 0; }
  .attach:focus-within { outline: 2px solid var(--focus); outline-offset: 2px; }
  .pending { position: relative; }
  .x { position: absolute; top: 2px; right: 2px; border: 0; border-radius: 50%; width: 20px; height: 20px; padding: 0; font-size: 0.7rem; background: rgba(0,0,0,0.6); color: #fff; cursor: pointer; }
</style>
