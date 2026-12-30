<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Group chats: for each group whose coach turned it on, its coaches and members post (with pictures),
     comment on posts and react. Members see each other's names only. -->
<script lang="ts">
  import FileChip from '../components/FileChip.svelte';
  import type { StoredFile } from '../lib/attachments';
  import FileAttach from '../components/FileAttach.svelte';
  import { selectConversation, focusConversation, reactionPicker } from '../lib/focus';
  import Avatar from '../components/Avatar.svelte';
  import { keepDraft } from '../lib/recovery.svelte';
  import { poll, onceWhileBusy } from '../lib/resilience';
  import { latestOnly } from '../lib/latest';
  import { intlLocale, t } from '../lib/i18n.svelte';
  import { onDestroy, untrack } from 'svelte';
  import { api } from '../lib/api';
  import { num, relativeTime } from '../lib/format';
  import { go, route } from '../lib/router.svelte';
  import { refreshBell } from '../lib/notifications.svelte';
  import { session } from '../lib/session.svelte';
  import { MAX_CHAT_BODY, REACTIONS, type ChatMessage, type ChatPage, type ChatSummary } from '../lib/chat';
  import Markdown from '../components/Markdown.svelte';
  import RichEditor from '../components/RichEditor.svelte';
  import { galleryPhotos } from '../lib/markdown';
  import VoiceNote from '../components/VoiceNote.svelte';
  import VoiceRecorder from '../components/VoiceRecorder.svelte';
  import PhotoGallery from '../components/PhotoGallery.svelte';
  import ReportDialog from '../components/ReportDialog.svelte';
  import Trans from '../components/Trans.svelte';

  let uploading = $state(false);

  let chats = $state.raw<ChatSummary[] | null>(null);
  let page = $state.raw<ChatPage | null>(null);
  let error = $state('');
  let errorField = $state('');
  const description = (field: string) => error && errorField === field ? 'group-error' : undefined;
  let busy = $state(false);
  const selectedId = $derived(route.params.get('g'));
  // A draft must stay with its group, even while a post is in flight.
  type Draft = { body: string; photos: string[]; files: StoredFile[]; voice: string | null };
  let drafts = $state<Record<string, Draft>>({});
  const draft = $derived(drafts[selectedId ?? '']);
  const replyBatch = 20;
  let replyLimits = $state<Record<string, number>>({});
  let replyFiles = $state<Record<string, StoredFile[]>>({});
  let replyUploads = $state<Record<string, boolean>>({});
  let replyPhotos = $state<Record<string, string[]>>({});
  let replies = $state<Record<string, string>>({});
  let edits = $state<Record<string, { id: string; body: string }>>({});
  const editing = $derived(edits[selectedId ?? '']);
  let picking = $state<string | null>(null);
  let reportDialog: ReportDialog;

  keepDraft('groups', () => {
    const composing = Object.values(drafts).some((d) => d.body || d.files.length || d.photos.length || d.voice);
    const attachments = Object.values(replyFiles).some(f => f.length) || Object.values(replyPhotos).some(p => p.length);
    if (composing || attachments || Object.keys(edits).length || Object.values(replies).some(Boolean)) {
      return { drafts, replies, replyFiles, replyPhotos, edits };
    }
  }, (fields) => {
    ({ drafts, replies, replyFiles, replyPhotos = {}, edits } = fields);
    if (selectedId) drafts[selectedId] ??= { body: '', photos: [], files: [], voice: null };
  });

  const base = (g: string) => `/chats/${encodeURIComponent(g)}`;

  const listGate = latestOnly();
  let listError = $state('');
  let pageError = $state('');
  async function loadChats() {
    const run = listGate.start();
    try {
      const list = await api.get<ChatSummary[]>('/chats');
      if (listGate.stale(run)) return;
      chats = list;
      listError = '';
      // One chat: open it straight away.
      if (!selectedId && chats.length === 1 && window.matchMedia('(min-width: 761px)').matches) go('groups', { g: chats[0].groupId });
    } catch (e) { if (!listGate.stale(run)) listError = e instanceof Error ? e.message : t('groups.couldNotLoadChats'); }
  }
  // Another chat picked before this one answered: drop it.
  const gate = latestOnly();
  /** [keepOlder]: keep the posts loaded with "Show older"; "again" asks for those anew too, after a change to one of them. */
  async function loadPage(keepOlder: boolean | 'again' = false) {
    const run = gate.start();
    if (!keepOlder) { page = null; pageError = ''; }
    if (!selectedId) return;
    try {
      const fresh = await api.get<ChatPage>(base(selectedId));
      if (gate.stale(run)) return;
      if (keepOlder === 'again' && page && page.chat.groupId === fresh.chat.groupId) {
        const end = page.posts.at(-1)?.createdAt ?? '';
        for (let from = fresh.posts.at(-1)?.createdAt; fresh.more && from && from > end; from = fresh.posts.at(-1)?.createdAt) {
          const next = await api.get<ChatPage>(`${base(selectedId)}?before=${encodeURIComponent(from)}`);
          if (gate.stale(run)) return;
          if (!next.posts.length) break;
          fresh.posts = [...fresh.posts, ...next.posts];
          fresh.more = next.more;
        }
      } else if (keepOlder && page && page.chat.groupId === fresh.chat.groupId) {
        const ids = new Set(fresh.posts.map((p) => p.id));
        const oldest = fresh.posts.at(-1)?.createdAt ?? '';
        fresh.posts = [...fresh.posts, ...page.posts.filter((p) => p.createdAt < oldest && !ids.has(p.id))];
        fresh.more = page.more;
      }
      // Keep a restored or in-progress edit visible when new replies arrive.
      if (editing) {
        for (const post of fresh.posts) {
          const index = post.comments.findIndex(c => c.id === editing?.id);
          if (index >= 0) replyLimits[post.id] = Math.max(replyLimits[post.id] ?? replyBatch, post.comments.length - index);
        }
      }
      pageError = '';
      page = fresh;
      if (chats) chats = chats.map((c) => (c.groupId === selectedId ? { ...c, unread: 0 } : c));
      refreshBell();
    } catch (e) { if (!gate.stale(run)) { pageError = e instanceof Error ? e.message : t('groups.couldNotLoadChat'); } }
  }
  const older = onceWhileBusy(async () => {
    if (!page || !selectedId) return;
    const last = page.posts.at(-1);
    if (!last) return;
    const current = page;
    try {
      const more = await api.get<ChatPage>(`${base(selectedId)}?before=${encodeURIComponent(last.createdAt)}`);
      if (page === current) page = { ...page, posts: [...page.posts, ...more.posts], more: more.more };
    } catch (e) { if (page === current) { errorField = ''; error = e instanceof Error ? e.message : t('groups.couldNotLoadChat'); } }
  });
  loadChats();
  $effect(() => {
    const id = selectedId;
    if (id) untrack(() => { drafts[id] ??= { body: '', photos: [], files: [], voice: null }; });
    error = ''; replyLimits = {}; loadPage();
  });
  // New posts from others show up while the page is open.
  onDestroy(poll(30_000, async () => {
    // A first-page poll mustn't supersede the edit's refresh of older pages.
    await Promise.all([busy ? undefined : loadPage(true), loadChats()]);
    return !pageError && !listError;
  }));

  async function act(fn: () => Promise<unknown>, sent?: () => void, field = '') {
    if (busy) return;
    busy = true; error = ''; errorField = field;
    try {
      await fn();
      // A 401 on the refresh mustn't bring back a message that was sent.
      sent?.();
      await loadPage('again');
    } catch (e) { error = e instanceof Error ? e.message : t('common.somethingWrong'); }
    finally { busy = false; }
  }
  async function post(e: SubmitEvent) {
    e.preventDefault();
    if (!selectedId || uploading || (!draft.body.trim() && !draft.photos.length && !draft.files.length && !draft.voice)) return;
    const id = selectedId;
    await act(() => api.post(`${base(id)}/posts`, draft), () => {
      drafts[id] = { body: '', photos: [], files: [], voice: null };
    }, 'post');
  }
  async function reply(p: ChatMessage) {
    const body = replies[p.id]?.trim() ?? '';
    const files = replyFiles[p.id] ?? [];
    const photos = replyPhotos[p.id] ?? [];
    if (!selectedId || replyUploads[p.id] || (!body && !files.length && !photos.length)) return;
    await act(() => api.post(`${base(selectedId)}/posts/${p.id}/comments`, { body, files, photos }), () => {
      replyFiles[p.id] = [];
      replyPhotos[p.id] = [];
      if (replies[p.id]?.trim() === body) replies[p.id] = '';
    }, 'reply-' + p.id);
  }
  async function saveEdit() {
    if (!selectedId || !editing) return;
    const group = selectedId;
    const e = editing;
    const body = e.body;
    await act(() => api.put(`${base(selectedId)}/messages/${e.id}`, { body }), () => {
      if (edits[group] === e && e.body === body) delete edits[group];
    }, 'edit-' + e.id);
  }
  async function remove(m: ChatMessage, isPost: boolean) {
    if (!selectedId) return;
    const msg = isPost ? (m.mine ? t('groups.confirmDeleteOwnPost') : t('groups.confirmDeletePost', { name: m.author.name }))
      : m.mine ? t('groups.confirmDeleteOwnComment') : t('groups.confirmDeleteComment', { name: m.author.name });
    if (!confirm(msg)) return;
    await act(() => api.del(`${base(selectedId)}/messages/${m.id}`));
  }
  async function react(m: ChatMessage, emoji: string) {
    picking = null;
    if (!selectedId) return;
    const on = !m.reactions.find((r) => r.emoji === emoji)?.mine;
    await act(() => api.put(`${base(selectedId)}/messages/${m.id}/reactions`, { emoji, on }));
  }
  const report = (m: ChatMessage, isPost: boolean) => reportDialog.open({
    kind: 'chat', id: m.id, label: t(isPost ? 'groups.reportPost' : 'groups.reportComment', { name: m.author.name }),
    person: { id: m.author.id, email: '', displayName: m.author.name },
  });
  /** "Sam", "Sam and Alex", "Sam, Alex and Jo". */
  const names = (l: string[]) => new Intl.ListFormat(intlLocale(), { type: 'conjunction' }).format(l);
  const coachNames = (c: ChatSummary) => (c.coaches ?? []).map((p) => p.name);
  const preview = (c: ChatSummary) => {
    const coaches = coachNames(c);
    const who = c.isCoach ? t('groups.youCoach') : coaches.length ? t('groups.coachedBy', { count: coaches.length, names: names(coaches) }) : '';
    const members = t('groups.memberCount', { count: c.members });
    return who ? t('groups.previewWho', { members, who }) : members;
  };
</script>

{#snippet message(m: ChatMessage, isPost: boolean)}
  <div class="head small">
    <Avatar id={m.author.id} picture={m.author.picture} name={m.author.name} /><strong>{m.author.name}</strong>{#if m.author.coach}<span class="badge">{t('groups.coach')}</span>{/if}
    <span class="muted">· {relativeTime(m.createdAt)}{m.editedAt ? t('comments.edited') : ''}</span>
  </div>
  {#if editing?.id === m.id}
    <div class="edit">
      <RichEditor compact autofocus existingPhotos={m.photos} errorId={description('edit-' + m.id)} bind:value={editing.body} rows={3} maxlength={MAX_CHAT_BODY} label={t('groups.editMessage')} />
      <div class="row"><button class="primary small-btn" disabled={busy} onclick={saveEdit}>{t('common.save')}</button><button class="small-btn" onclick={() => (delete edits[selectedId!])}>{t('common.cancel')}</button></div>
    </div>
  {:else}
    {#if m.body}<Markdown source={m.body} photos={m.photos} />{/if}
  {/if}
  {#if galleryPhotos(m.photos, m.body).length}<PhotoGallery photos={galleryPhotos(m.photos, m.body)} alt={t('groups.pictureFrom', { name: m.author.name })} size={isPost ? 140 : 80} />{/if}
  {#each m.files ?? [] as file (file.id)}<FileChip {file} />{/each}
  {#if m.voice}<VoiceNote id={m.voice} label={t('voice.from', { name: m.author.name })} />{/if}
  <div class="tools small">
    {#each m.reactions as r (r.emoji)}
      <button type="button" class="chip" class:mine={r.mine} aria-pressed={r.mine} title={r.names.join(', ')} onclick={() => react(m, r.emoji)}
        aria-label={t(r.mine ? 'reactions.whoMine' : 'reactions.who', { emoji: r.emoji, count: r.count, names: r.names.join(', ') })}>{r.emoji} {num(r.count)}</button>
    {/each}
    <span class="pick" use:reactionPicker>
      <button type="button" class="chip" aria-label={t('groups.addReaction')} aria-expanded={picking === m.id} onclick={() => (picking = picking === m.id ? null : m.id)}>+ 🙂</button>
      {#if picking === m.id}
        <span class="menu" role="group" aria-label={t('groups.reactions')}>{#each REACTIONS as e}<button type="button" aria-label={t('groups.react', { emoji: e })} onclick={(event) => {
          event.currentTarget.closest('.pick')?.querySelector('button')?.focus();
          react(m, e);
        }}>{e}</button>{/each}</span>
      {/if}
    </span>
    {#if m.mine}<button class="link" onclick={() => { if (!editing || confirm(t('common.discardDraft'))) edits[selectedId!] = { id: m.id, body: m.body }; }}>{t('common.edit')}</button>{/if}
    {#if m.mine || page?.chat.isCoach}<button class="link danger" onclick={() => remove(m, isPost)}>{t('common.delete')}</button>{/if}
    {#if !m.mine}<button class="link" onclick={() => report(m, isPost)}>{t('groups.report')}</button>{/if}
  </div>
{/snippet}

<h1>{t('groups.groups')}</h1>
<p class="muted">{t('groups.intro')}</p>
{#if listError || pageError}
  <p class="error" role="alert">{listError || pageError} <button onclick={() => { loadChats(); loadPage(true); }}>{t('common.retry')}</button></p>
{/if}
{#if error}<p class="error" id="group-error" role="alert">{error}</p>{/if}

{#if chats && !chats.length}
  <p class="muted">{#if session.me?.isStaff}<Trans key="groups.noneCoach">{#snippet link(s: string)}<a href="#/coaching?tab=groups">{s}</a>{/snippet}</Trans>{:else}{t('groups.noneMember')}{/if}</p>
{:else if chats}
  <div class="layout" class:open={!!selectedId}>
    <ul class="list card" aria-label={t('groups.groupChats')}>
      {#each chats as c (c.groupId)}
        <li><button aria-current={selectedId === c.groupId} onclick={(e) => selectConversation(e.currentTarget, () => go('groups', { g: c.groupId }))}>
          <span class="spread"><strong>{c.name}</strong>{#if c.lastAt}<span class="small muted">{relativeTime(c.lastAt)}</span>{/if}</span>
          <span class="small muted">{preview(c)}</span>
          {#if c.unread}<span class="unread" aria-label={t('groups.newCount', { count: c.unread })}>{num(c.unread)}</span>{/if}
        </button></li>
      {/each}
    </ul>
    <section class="feed">
      {#if page && draft && page.chat.groupId === selectedId}
        <div class="card top">
          <div class="spread">{#key selectedId}<h2 tabindex="-1" use:focusConversation>{page.chat.name}</h2>{/key}<button class="back" onclick={() => go('groups')}>{t('groups.allGroups')}</button></div>
          <p class="small muted">{t('groups.everyoneGroupCoachesCan')}</p>
          {#if session.me && !session.me.displayName && !page.chat.isCoach}
            <p class="banner small"><Trans key="groups.noNameHint">{#snippet link(s: string)}<a href="#/account">{s}</a>{/snippet}</Trans></p>
          {/if}
          <form class="compose" onsubmit={post}>
            {#key selectedId}<RichEditor compact errorId={description('post')} disabled={busy} bind:value={draft.body} bind:photos={draft.photos} maxPhotos={4 - draft.files.length} rows={3} maxlength={MAX_CHAT_BODY} placeholder={t('groups.shareSomethingGroup')} label={t('groups.newPost')} />{/key}
            <div class="spread">
              <span class="adds">{#key selectedId}<FileAttach bind:files={draft.files} bind:photos={draft.photos} bind:uploading disabled={busy} />{/key}
                <VoiceRecorder bind:voice={draft.voice} disabled={busy} /></span>
              <button class="primary" disabled={busy || uploading || (!draft.body.trim() && !draft.photos.length && !draft.files.length && !draft.voice)}>{t('groups.post')}</button>
            </div>
          </form>
        </div>
        {#if !page.posts.length}<p class="muted empty">{t('groups.noPostsYetSay')}</p>{/if}
        {#each page.posts as p (p.id)}
          <article class="card post">
            {@render message(p, true)}
            {#if p.comments.length}
              {@const limit = replyLimits[p.id] ?? replyBatch}
              {#if p.comments.length > limit}
                <button type="button" class="link" onclick={() => (replyLimits[p.id] = limit + replyBatch)}>{t('groups.showMoreReplies', { count: p.comments.length - limit })}</button>
              {/if}
              <ul class="comments">{#each p.comments.slice(-limit) as c (c.id)}<li>{@render message(c, false)}</li>{/each}</ul>
            {/if}
            <form class="reply" onsubmit={(e) => { e.preventDefault(); reply(p); }}>
              <input aria-describedby={description('reply-' + p.id)} bind:value={replies[p.id]} maxlength={MAX_CHAT_BODY} placeholder={t('groups.writeComment')} aria-label={t('groups.commentOn', { name: p.author.name })} />
              <FileAttach bind:files={() => replyFiles[p.id] ?? [], v => replyFiles[p.id] = v} bind:photos={() => replyPhotos[p.id] ?? [], v => replyPhotos[p.id] = v} bind:uploading={() => replyUploads[p.id] ?? false, v => replyUploads[p.id] = v} disabled={busy} />
              <button disabled={busy || replyUploads[p.id] || (!replies[p.id]?.trim() && !replyFiles[p.id]?.length && !replyPhotos[p.id]?.length)}>{t('groups.reply')}</button>
            </form>
          </article>
        {/each}
        {#if page.more}<button class="older" onclick={older}>{t('groups.showOlderPosts')}</button>{/if}
      {:else if !selectedId}
        <p class="muted pick-one">{t('groups.chooseGroup')}</p>
      {/if}
    </section>
  </div>
{/if}
<ReportDialog bind:this={reportDialog} onblocked={() => loadPage()} />

<style>
  .layout { display: grid; grid-template-columns: minmax(220px, 300px) 1fr; gap: 16px; align-items: start; }
  .list { list-style: none; margin: 0; padding: 6px; display: grid; gap: 2px; }
  .list button { position: relative; display: grid; gap: 2px; width: 100%; text-align: left; border: 0; background: none; padding: 10px; border-radius: 8px; color: var(--text-primary); font: inherit; cursor: pointer; }
  .list button:hover, .list button[aria-current="true"] { background: var(--surface-2); }
  .list button[aria-current="true"] strong { text-decoration: underline; }
  .unread { position: absolute; right: 10px; bottom: 10px; min-width: 18px; height: 18px; border-radius: 9px; background: var(--accent); color: var(--accent-ink); font-size: 0.7rem; font-weight: 700; display: grid; place-items: center; padding: 0 5px; }
  .feed { display: grid; gap: 12px; min-width: 0; }
  .top h2 { margin: 0; }
  .compose { display: grid; gap: 8px; margin-top: 8px; }
  .adds { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
  .compose .spread { align-items: flex-end; gap: 8px; }
  .post { display: grid; gap: 6px; }
  .head { display: flex; gap: 6px; align-items: baseline; flex-wrap: wrap; }
  .badge { font-size: 0.7rem; padding: 1px 6px; border-radius: 6px; background: var(--surface-2); color: var(--text-secondary); }
  .tools { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
  .chip { border: 1px solid var(--border); background: var(--surface-1); border-radius: 999px; padding: 2px 8px; font-size: 0.8rem; cursor: pointer; }
  .chip.mine { font-weight: 700; border-color: var(--accent-text); background: var(--surface-2); }
  .pick { position: relative; }
  .menu { position: absolute; z-index: 5; top: 110%; left: 0; display: flex; gap: 2px; background: var(--surface-1); border: 1px solid var(--border); border-radius: 999px; padding: 2px 4px; box-shadow: 0 4px 14px rgba(0, 0, 0, 0.15); }
  .menu button { border: 0; background: none; font-size: 1.1rem; padding: 2px 4px; cursor: pointer; }
  .link { border: 0; background: none; padding: 0; color: var(--accent-text); cursor: pointer; font: inherit; }
  .link.danger { color: var(--danger, #b3261e); }
  .comments { list-style: none; margin: 4px 0 0; padding: 0 0 0 12px; border-left: 2px solid var(--border); display: grid; gap: 10px; }
  .reply { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-top: 4px; }
  .reply input { flex: 1 1 10rem; min-width: 0; }
  .edit { display: grid; gap: 6px; }
  .row { display: flex; gap: 8px; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
  .older { justify-self: center; }
  .back { display: none; }
  @media (max-width: 760px) {
    .layout { grid-template-columns: 1fr; }
    .layout.open .list { display: none; }
    .layout:not(.open) .feed { display: none; }
    .back { display: inline-block; }
  }
</style>
