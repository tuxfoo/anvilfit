<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- A small rich-text editor: bold, italic, headings, lists, links, videos and (with [photos]) pictures in the text.
     What it saves is Markdown (lib/markdown.ts), so the same text shows the same everywhere and can't carry
     scripts. Pasted formatting is kept only as far as that Markdown goes. A picture pasted, dropped or chosen is
     uploaded like any other and added to [photos]; taking it out of the text takes it out of [photos] too. -->
<script lang="ts">
  import { focusOnOpen } from '../lib/focus';
  import { intlLocale, t } from '../lib/i18n.svelte';
  import { onMount } from 'svelte';
  import { htmlToMarkdown, inlinePhotoIds, photoMarkdown, renderMarkdown, videoFor, webUrl } from '../lib/markdown';
  import { loadInlinePhotos } from '../lib/inlinePhotos';
  import { photoUrl, uploadPhoto } from '../lib/media';
  import { ApiError, viewAs } from '../lib/api';

  let { value = $bindable(''), label, placeholder = '', maxlength = 10000, rows = 6, required = false, errorId,
    photos = $bindable(), existingPhotos, maxPhotos = 4, memberId, asMember = false, compact = false, autofocus = false, disabled = false }: {
    value?: string; label: string; placeholder?: string; maxlength?: number; rows?: number; required?: boolean; errorId?: string;
    /** The post's pictures; given, pictures can go in the text too. */
    photos?: string[]; existingPhotos?: string[]; maxPhotos?: number; memberId?: string; asMember?: boolean;
    /** For messages and comments: a shorter toolbar (no headings or video). */
    compact?: boolean; autofocus?: boolean; disabled?: boolean;
  } = $props();
  let pictureInput = $state<HTMLInputElement>();
  let uploading = $state(0);
  let pictureError = $state('');
  /** Pictures in the text when it was last read, so one taken out can leave [photos] too. */
  let inText = $state.raw<string[]>([]);

  let box: HTMLDivElement;
  let saved: Range | null = null;
  let tool = $state<'link' | 'video' | null>(null);
  let toolUrl = $state('');
  const uid = $props.id();
  let toolError = $state('');
  let active = $state({ bold: false, italic: false, ul: false, ol: false, h: false });
  /** The Markdown the box last produced: when value changes to something else, the box is reloaded. */
  let last = '';

  let revision = 0;
  function load(md: string) {
    revision++;
    saved = null;
    box.innerHTML = renderMarkdown(md, { editor: true });
    last = md;
    inText = inlinePhotoIds(md);
  }
  $effect(() => {
    void inText; // Rebind after a reload or a change to the set of chips.
    return loadInlinePhotos(box, photos ?? existingPhotos, (id) => photoUrl(id, true, memberId));
  });
  onMount(() => { load(value); if (autofocus) box.focus(); });
  $effect(() => { if (value !== last && box) load(value); });

  function sync() {
    last = htmlToMarkdown(box, true);
    value = last;
    const now = inlinePhotoIds(last);
    if (now.length !== inText.length || now.some((id, i) => id !== inText[i])) {
      const removed = inText.filter((id) => !now.includes(id));
      if (photos && removed.length) photos = photos.filter((id) => !removed.includes(id));
      inText = now;
    }
    refresh();
  }

  async function addPictures(files: File[]) {
    const images = files.filter((f) => f.type.startsWith('image/'));
    if (!images.length || !photos || disabled) return;
    // An upload batch belongs to the draft and account that started it.
    const target = () => memberId || (asMember ? viewAs.memberId : undefined);
    const account = target();
    if (account === null) return;
    const draft = revision;
    const current = () => box?.isConnected && revision === draft && target() === account;
    pictureError = '';
    const room = maxPhotos - photos.length - uploading;
    if (images.length > room) pictureError = t('editor.tooManyPictures', { count: maxPhotos });
    for (const file of images.slice(0, Math.max(0, room))) {
      uploading++;
      try {
        if (!current()) return;
        const stored = await uploadPhoto(file, { asMember, memberId });
        if (!current()) return;
        if (photos.length >= maxPhotos) {
          pictureError = t('editor.tooManyPictures', { count: maxPhotos });
          return;
        }
        // Only an upload can add an attachment. Text can never grant access.
        photos = [...photos, stored.id];
        restore();
        document.execCommand('insertHTML', false, `${renderMarkdown(photoMarkdown(stored.id), { editor: true })}<p><br></p>`);
        keep(); sync();
      } catch (e) {
        if (!current()) return;
        pictureError = e instanceof ApiError && e.code === 'storage_full' ? t('editor.storageFull') : e instanceof Error ? e.message : t('editor.pictureFailed');
      } finally { uploading--; }
    }
  }
  function onDrop(e: DragEvent) {
    e.preventDefault();
    if (!e.dataTransfer || disabled) return;
    const at = document.caretRangeFromPoint?.(e.clientX, e.clientY);
    if (at && box.contains(at.startContainer)) saved = at;
    restore();
    insertTransfer(e.dataTransfer);
  }
  function refresh() {
    try {
      const block = String(document.queryCommandValue('formatBlock')).toLowerCase();
      active = {
        bold: document.queryCommandState('bold'), italic: document.queryCommandState('italic'),
        ul: document.queryCommandState('insertUnorderedList'), ol: document.queryCommandState('insertOrderedList'),
        h: /^h[1-6]$/.test(block),
      };
    } catch { /* not focused */ }
  }

  function keep() {
    const sel = getSelection();
    if (sel?.rangeCount && box.contains(sel.anchorNode)) saved = sel.getRangeAt(0).cloneRange();
  }
  function restore() {
    box.focus();
    if (saved) { const sel = getSelection()!; sel.removeAllRanges(); sel.addRange(saved); }
  }
  function cmd(name: string, arg?: string) {
    restore();
    document.execCommand(name, false, arg);
    keep(); sync();
  }
  const heading = () => cmd('formatBlock', active.h ? '<p>' : '<h3>');

  function openTool(t: 'link' | 'video') {
    keep();
    tool = tool === t ? null : t; toolUrl = ''; toolError = '';
  }
  function applyTool() {
    const url = toolUrl.trim();
    if (tool === 'link') {
      if (!webUrl(url)) { toolError = t('editor.linkError'); return; }
      restore();
      const sel = getSelection();
      if (sel && !sel.isCollapsed) document.execCommand('createLink', false, url);
      else document.execCommand('insertHTML', false, renderMarkdown(url, { editor: true }).replace(/^<p>|<\/p>$/g, ''));
    } else if (tool === 'video') {
      const v = videoFor(url);
      if (!v) { toolError = t('editor.pasteVideo'); return; }
      insertVideo(url);
    }
    tool = null; keep(); sync();
  }
  function insertVideo(url: string) {
    restore();
    document.execCommand('insertHTML', false, `${renderMarkdown(url, { editor: true })}<p><br></p>`);
  }

  function onPaste(e: ClipboardEvent) {
    e.preventDefault();
    if (e.clipboardData && !disabled) insertTransfer(e.clipboardData);
  }

  function insertTransfer(data: DataTransfer) {
    const pasted = [...data.files].filter((f) => f.type.startsWith('image/'));
    if (pasted.length && photos) { keep(); void addPictures(pasted); return; }
    const text = data.getData('text/plain');
    if (videoFor(text) && !text.trim().includes('\n')) { insertVideo(text.trim()); sync(); return; }
    const html = data.getData('text/html');
    if (html) {
      // Keep every imported node in inert template contents. Only our renderer
      // writes HTML to the editor, and clipboard classes never confer chip status.
      const template = document.createElement('template');
      template.innerHTML = html;
      const md = htmlToMarkdown(template.content);
      if (md) document.execCommand('insertHTML', false, renderMarkdown(md, { editor: true }));
    } else if (text) document.execCommand('insertText', false, text);
    sync();
  }
  function onKey(e: KeyboardEvent) {
    if (!(e.ctrlKey || e.metaKey)) return;
    const k = e.key.toLowerCase();
    if (k === 'b' || k === 'i') { e.preventDefault(); cmd(k === 'b' ? 'bold' : 'italic'); }
    else if (k === 'k') { e.preventDefault(); openTool('link'); }
  }
  function onFocus() {
    try { document.execCommand('defaultParagraphSeparator', false, 'p'); } catch { /* older browsers */ }
  }
  const over = $derived(value.length > maxlength);
</script>

<div class="editor" class:over class:compact class:disabled>
  <div class="bar" role="group" aria-label={t('editor.toolbar', { label })}>
    <button type="button" class:on={active.bold} aria-pressed={active.bold} aria-label={t('editor.boldCtrlB')} title={t('editor.boldCtrlB')} onmousedown={(e) => e.preventDefault()} onclick={() => cmd('bold')}><b>{t('editor.boldIcon')}</b></button>
    <button type="button" class:on={active.italic} aria-pressed={active.italic} aria-label={t('editor.italicCtrlI')} title={t('editor.italicCtrlI')} onmousedown={(e) => e.preventDefault()} onclick={() => cmd('italic')}><i>{t('editor.italicIcon')}</i></button>
{#if !compact}
    <button type="button" class:on={active.h} aria-pressed={active.h} aria-label={t('editor.heading')} title={t('editor.heading')} onmousedown={(e) => e.preventDefault()} onclick={heading}>{t('editor.headingIcon')}</button>
{/if}
    <span class="sep" aria-hidden="true"></span>
    <button type="button" class:on={active.ul} aria-pressed={active.ul} title={t('editor.bulletedList')} aria-label={t('editor.bulletedList')} onmousedown={(e) => e.preventDefault()} onclick={() => cmd('insertUnorderedList')}>{t('editor.nbspList')}</button>
    <button type="button" class:on={active.ol} aria-pressed={active.ol} title={t('editor.numberedList')} aria-label={t('editor.numberedList')} onmousedown={(e) => e.preventDefault()} onclick={() => cmd('insertOrderedList')}>{t('editor.n1NbspList')}</button>
    <span class="sep" aria-hidden="true"></span>
    <button type="button" class:on={tool === 'link'} aria-expanded={tool === 'link'} title={t('editor.linkCtrlK')} onmousedown={(e) => e.preventDefault()} onclick={() => openTool('link')}>{t('editor.link')}</button>
{#if !compact}
    <button type="button" class:on={tool === 'video'} aria-expanded={tool === 'video'} title={t('editor.videoFromYoutubeVimeo')} onmousedown={(e) => e.preventDefault()} onclick={() => openTool('video')}>{t('editor.nbspVideo')}</button>
{/if}
    {#if photos}
      <button type="button" title={t('editor.pictureHint')} disabled={photos.length >= maxPhotos} onmousedown={(e) => e.preventDefault()} onclick={() => { keep(); pictureInput?.click(); }}>{t('editor.picture')}</button>
      <input bind:this={pictureInput} type="file" accept="image/*" multiple hidden tabindex="-1" aria-hidden="true"
        onchange={(e) => { const input = e.currentTarget; void addPictures([...(input.files ?? [])]); input.value = ''; }} />
    {/if}
  </div>
  {#if uploading || pictureError}
    <p class="tool small" role="status">{#if uploading}{t('editor.uploadingPicture')}{/if}{#if pictureError}<span class="error" role="alert">{pictureError}</span>{/if}</p>
  {/if}
  {#if tool}
    <div class="tool">
      <input type="url" bind:value={toolUrl} aria-invalid={!!toolError} aria-describedby={toolError ? uid : undefined} use:focusOnOpen aria-label={tool === 'link' ? t('editor.linkAddress') : t('editor.videoLink')}
        placeholder={tool === 'link' ? 'https://…' : 'https://www.youtube.com/watch?v=…'} onkeydown={(e) => { if (e.key === 'Escape') { e.preventDefault(); tool = null; restore(); } else if (e.key === 'Enter') { e.preventDefault(); applyTool(); } }} />
      <button type="button" class="primary small-btn" onclick={applyTool}>{tool === 'link' ? t('editor.addLink') : t('editor.addVideo')}</button>
      <button type="button" class="small-btn" onclick={() => { tool = null; restore(); }}>{t('common.cancel')}</button>
      {#if toolError}<span class="small error" id={uid} role="alert">{toolError}</span>
      {:else if tool === 'video'}<span class="small muted">{t('editor.membersSeePlayButton')}</span>{/if}
    </div>
  {/if}
  <div bind:this={box} class="box md" contenteditable={disabled ? "false" : "true"} aria-disabled={disabled || undefined} role="textbox" aria-multiline="true" aria-required={required} aria-invalid={over || !!errorId} aria-describedby={errorId ?? uid + "-count"} aria-label={label} tabindex="0"
    data-placeholder={placeholder} style:min-height={`${rows * 1.5}em`}
    oninput={sync} onkeyup={() => { keep(); refresh(); }} onmouseup={() => { keep(); refresh(); }} onblur={keep} onfocus={onFocus} onpaste={onPaste} ondrop={onDrop} onkeydown={onKey}></div>
  <div class="foot small muted"><span id={uid + "-count"} class:error={over}>{#if over}<span role="alert">{t('common.overLimit')} </span>{/if}{value.length.toLocaleString(intlLocale())} / {maxlength.toLocaleString(intlLocale())}</span></div>
</div>

<style>
  .editor { border: 1px solid var(--border); border-radius: 8px; background: var(--surface-1); overflow: hidden; }
  .editor:focus-within { border-color: var(--accent-text); }
  .editor.over { border-color: var(--danger); }
  .bar { display: flex; flex-wrap: wrap; gap: 2px; padding: 4px; border-bottom: 1px solid var(--border); background: var(--surface-2); }
  .bar button { border: 1px solid transparent; background: none; padding: 3px 9px; font-size: 0.85rem; border-radius: 6px; color: var(--text-primary); min-width: max(32px, var(--target)); }
  .bar button:focus-visible, .box:focus-visible { outline: 2px solid var(--focus); outline-offset: -3px; }
  .bar button:hover { background: var(--surface-1); }
  .bar button.on { background: var(--surface-1); border-color: var(--accent-text); text-decoration: underline; }
  .sep { width: 1px; background: var(--border); margin: 3px 4px; }
  .tool { display: flex; flex-wrap: wrap; gap: 6px; align-items: center; padding: 6px; border-bottom: 1px solid var(--border); }
  .tool input { flex: 1; min-width: 200px; }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
  .box { padding: 8px 10px; overflow-y: auto; max-height: 60vh; line-height: 1.5; }
  .box:empty::before { content: attr(data-placeholder); color: var(--text-secondary); pointer-events: none; }
  .box :global(p) { margin: 0.3em 0; }
  .box :global(h3) { font-size: 1.05rem; margin: 0.6em 0 0.2em; }
  .box :global(ul), .box :global(ol) { margin: 0.3em 0; padding-left: 1.4em; }
  .box :global(.video-chip) { display: block; margin: 6px 0; padding: 10px 12px; border-radius: 8px; background: #111; color: #fff; font-size: 0.85rem; user-select: none; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .box :global(.video-chip span) { opacity: 0.7; }
  .box :global(.photo-chip) { display: block; margin: 6px 0; user-select: none; }
  .box :global(.photo-chip img) { display: block; max-width: min(100%, 320px); max-height: 240px; border-radius: 8px; background: var(--surface-2); min-height: 48px; min-width: 48px; }
  .foot { display: flex; justify-content: flex-end; padding: 2px 8px 4px; }
  .compact .bar { padding: 2px; }
  .compact .box { max-height: 40vh; }
  .disabled { opacity: 0.7; }
</style>
