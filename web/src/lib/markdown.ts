import { t } from './i18n.svelte';
// SPDX-License-Identifier: AGPL-3.0-or-later
// A small, safe Markdown subset for notes, comments, tasks and announcements: paragraphs, line breaks,
// ## headings, - and 1. lists, **bold**, *italic*, `code`, [links](https://…), \-escapes, and a video
// (YouTube, Vimeo, PeerTube) when its link is alone on a line, and a picture ![alt](photo:<id>) of the post's own
// on a line of its own (the id must also be in the post's photos, which the server checks). Text is HTML-escaped first, and only
// http(s) links are made, so a note can never inject markup or scripts.
//
// Videos are not loaded until someone presses play: nothing is fetched from the video site before
// that, so reading an announcement tells YouTube nothing.

const escape = (s: string) =>
  s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;').replace(/'/g, '&#39;');
const unescape = (s: string) =>
  s.replace(/&quot;/g, '"').replace(/&#39;/g, "'").replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&amp;/g, '&');

/** A picture of the post's own, on a line by itself: ![alt](photo:<uuid>). */
const PHOTO_LINE = /^\s*!\[([^\]\n]{0,200})\]\(photo:([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\)\s*$/;

/** The pictures shown in the text itself, in order (each once). */
export function inlinePhotoIds(src: string): string[] {
  const ids: string[] = [];
  for (const line of src.split('\n')) { const m = PHOTO_LINE.exec(line); if (m && !ids.includes(m[2])) ids.push(m[2]); }
  return ids;
}

/** The pictures to show under the text: the ones it doesn't already show. */
export const galleryPhotos = (photos: string[] | undefined, src: string | null | undefined) => {
  const inline = inlinePhotoIds(src ?? '');
  return (photos ?? []).filter((id) => !inline.includes(id));
};

/** Markdown for a picture in the text. */
export const photoMarkdown = (id: string, alt = '') => `![${alt.replace(/[\]\n\r]/g, ' ').trim().slice(0, 200)}](photo:${id})`;

export interface Video { provider: 'YouTube' | 'Vimeo' | 'PeerTube'; embed: string; url: string }

/** The player for a video link, or null if it isn't one we embed. */
export function videoFor(raw: string): Video | null {
  let u: URL;
  try { u = new URL(raw.trim()); } catch { return null; }
  if (u.protocol !== 'https:' && u.protocol !== 'http:') return null;
  const host = u.hostname.replace(/^(www|m|music)\./, '');
  const url = u.href;
  const yt = (id: string | null | undefined) => {
    if (!id || !/^[A-Za-z0-9_-]{11}$/.test(id)) return null;
    const t = u.searchParams.get('t') ?? u.searchParams.get('start');
    const secs = t ? (/^\d+$/.test(t) ? Number(t) : ((/(\d+)h/.exec(t)?.[1] ?? 0) as number) * 3600 + ((/(\d+)m/.exec(t)?.[1] ?? 0) as number) * 60 + Number(/(\d+)s/.exec(t)?.[1] ?? 0)) : 0;
    return { provider: 'YouTube' as const, embed: `https://www.youtube-nocookie.com/embed/${id}?autoplay=1&rel=0${secs ? `&start=${secs}` : ''}`, url };
  };
  if (host === 'youtube.com' || host === 'youtube-nocookie.com') {
    if (u.pathname === '/watch') return yt(u.searchParams.get('v'));
    const m = /^\/(shorts|embed|live|v)\/([^/?#]+)/.exec(u.pathname);
    return m ? yt(m[2]) : null;
  }
  if (host === 'youtu.be') return yt(u.pathname.slice(1).split('/')[0]);
  if (host === 'vimeo.com' || host === 'player.vimeo.com') {
    const m = /^\/(?:video\/)?(\d{5,12})(?:\/([0-9a-f]{6,20}))?/.exec(u.pathname);
    return m ? { provider: 'Vimeo', embed: `https://player.vimeo.com/video/${m[1]}?dnt=1&autoplay=1${m[2] ? `&h=${m[2]}` : ''}`, url } : null;
  }
  // PeerTube: https://<instance>/w/<short id> or /videos/watch/<uuid>.
  if (u.protocol === 'https:') {
    const m = /^\/(?:w|videos\/watch|videos\/embed)\/([A-Za-z0-9]{22}|[0-9a-f-]{36})$/.exec(u.pathname);
    if (m) return { provider: 'PeerTube', embed: `https://${u.host}/videos/embed/${m[1]}?autoplay=1&warningTitle=0`, url };
  }
  return null;
}

function inline(s: string): string {
  // Escaped characters and code spans first, so neither is formatted.
  const held: string[] = [];
  const hold = (html: string) => { held.push(html); return `\u0000${held.length - 1}\u0000`; };
  s = s.replace(/\\([\\*`_[\]()#\-.!])/g, (_, c) => hold(c));
  s = s.replace(/`([^`]+)`/g, (_, c) => hold(`<code>${c}</code>`));
  s = s.replace(/\[([^\]]+)\]\((https?:\/\/[^\s)]+)\)/g, (_, text, href) => hold(`<a href="${href}" target="_blank" rel="noopener noreferrer nofollow">${text}</a>`));
  // Bare links.
  s = s.replace(/(^|[\s(])(https?:\/\/[^\s<)]+[^\s<).,;:!?'"])/g, (_, pre, href) => pre + hold(`<a href="${href}" target="_blank" rel="noopener noreferrer nofollow">${href}</a>`));
  s = s.replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>');
  s = s.replace(/(^|[^*])\*([^*\s][^*]*)\*/g, '$1<em>$2</em>');
  // Held pieces may contain other held pieces (an escape inside link text).
  for (let i = 0; i < 3 && s.includes('\u0000'); i++) s = s.replace(/\u0000(\d+)\u0000/g, (_, i) => held[Number(i)]);
  return s;
}

export interface RenderOptions {
  /** For the editor: videos as non-editable chips, links without target. */
  editor?: boolean;
}

function videoHtml(v: Video, editor: boolean): string {
  const url = escape(v.url);
  if (editor) return `<div class="video-chip" contenteditable="false" data-url="${url}">▶ ${escape(t('video.chip', { provider: v.provider }))} · <span>${url}</span></div>`;
  return `<div class="video" data-embed="${escape(v.embed)}" data-provider="${v.provider}">` +
    `<button type="button" class="video-play" aria-label="${escape(t('video.play', { provider: v.provider }))}"><span class="video-icon" aria-hidden="true">▶</span>` +
    `<span>${escape(t('video.playVideo'))}</span><span class="video-note">${escape(t('video.loadsFrom', { host: v.provider === 'PeerTube' ? new URL(v.url).host : v.provider === 'YouTube' ? 'youtube-nocookie.com' : 'vimeo.com' }))}</span></button>` +
    `<a class="video-link" href="${url}" target="_blank" rel="noopener noreferrer nofollow">${escape(t('video.openOn', { host: v.provider === 'PeerTube' ? new URL(v.url).host : v.provider }))}</a></div>`;
}

export function renderMarkdown(src: string, opts: RenderOptions = {}): string {
  const out: string[] = [];
  let para: string[] = [];
  type List = { tag: 'ul' | 'ol'; items: string[] };
  let list: List | null = null;
  const flushPara = () => { if (para.length) out.push(`<p>${para.map(inline).join('<br>')}</p>`); para = []; };
  const flushList = () => { if (list) out.push(`<${list.tag}>${list.items.map((i) => `<li>${inline(i)}</li>`).join('')}</${list.tag}>`); list = null; };
  for (const line of escape(src.replace(/\r\n/g, '\n').trim()).split('\n')) {
    const ul = /^\s*[-*]\s+(.*)$/.exec(line);
    const ol = /^\s*\d+[.)]\s+(.*)$/.exec(line);
    const heading = /^#{1,4}\s+(.*)$/.exec(line);
    const video = /^\s*https?:\/\/\S+\s*$/.test(line) ? videoFor(unescape(line)) : null;
    const photo = PHOTO_LINE.exec(line);
    const item = ul ?? ol;
    if (photo) {
      flushPara(); flushList();
      // The alt text is already escaped (the whole line was); the id is a UUID.
      const alt = photo[1].trim() || escape(t('photos.picture'));
      out.push(opts.editor
        ? `<div class="photo-chip" contenteditable="false" data-photo="${photo[2]}" data-alt="${photo[1].trim()}"><img alt="${alt}"></div>`
        : `<figure class="inline-photo" data-photo="${photo[2]}"><img alt="${alt}"></figure>`);
    } else if (video || heading) {
      flushPara(); flushList();
      out.push(video ? videoHtml(video, !!opts.editor) : `<h3>${inline(heading![1])}</h3>`);
    } else if (item) {
      flushPara();
      const tag = ul ? 'ul' : 'ol';
      // (TypeScript can't see that the closures above change `list`.)
      let cur = list as List | null;
      if (cur?.tag !== tag) { flushList(); cur = list = { tag, items: [] }; }
      cur.items.push(item[1]);
    } else if (!line.trim()) {
      flushPara(); flushList();
    } else {
      flushList();
      para.push(line);
    }
  }
  flushPara(); flushList();
  const html = out.join('');
  return opts.editor ? html.replace(/ target="_blank" rel="noopener noreferrer nofollow"/g, '') : html;
}

/** Markdown with the formatting taken out, for one-line previews (notifications, lists). */
export function plainText(src: string): string {
  return src.replace(/^\s*!\[[^\]\n]*\]\(photo:[0-9a-f-]+\)\s*$/gm, '').replace(/\\([\\*`_[\]()#\-.!])/g, '$1').replace(/\[([^\]]+)\]\([^)]+\)/g, '$1').replace(/[*`]/g, '').replace(/^#{1,4}\s+/gm, '').replace(/\s+/g, ' ').trim();
}

// ---- the editor's side: its HTML back to Markdown ----

/** Escapes characters that would otherwise turn typed text into formatting. */
const md = (s: string) => s.replace(/([\\*`[\]])/g, '\\$1');

function inlineMd(node: Node): string {
  let out = '';
  for (const n of node.childNodes) {
    if (n.nodeType === Node.TEXT_NODE) { out += md((n.textContent ?? '').replace(/ /g, ' ')); continue; }
    if (!(n instanceof HTMLElement)) continue;
    const tag = n.tagName;
    const inner = inlineMd(n);
    const style = n.getAttribute('style') ?? '';
    const bold = tag === 'B' || tag === 'STRONG' || /font-weight:\s*(bold|[6-9]00)/.test(style);
    const italic = tag === 'I' || tag === 'EM' || /font-style:\s*italic/.test(style);
    if (tag === 'BR') out += '\n';
    else if (tag === 'A') {
      const href = n.getAttribute('href') ?? '';
      out += /^https?:\/\//.test(href) && inner.trim() ? (inner === md(href) ? href : `[${inner}](${href.replace(/\)/g, '%29')})`) : inner;
    } else if (tag === 'CODE') out += `\`${(n.textContent ?? '').replace(/`/g, '')}\``;
    else if (!inner.trim()) out += inner;
    else {
      // Keep surrounding spaces outside the markers, or "** bold**" wouldn't parse.
      const [, lead, core, trail] = /^(\s*)([\s\S]*?)(\s*)$/.exec(inner)!;
      const wrapped = bold && italic ? `***${core}***` : bold ? `**${core}**` : italic ? `*${core}*` : core;
      out += lead + wrapped + trail;
    }
  }
  return out;
}

const BLOCKS = new Set(['P', 'DIV', 'H1', 'H2', 'H3', 'H4', 'H5', 'H6', 'UL', 'OL', 'BLOCKQUOTE', 'PRE', 'LI', 'TABLE', 'SECTION', 'ARTICLE', 'HEADER', 'FOOTER']);

/** A picture chip back to Markdown; only a well-formed id counts (pasted HTML can't make one up into a path). */
function photoChip(n: HTMLElement): string | null {
  const id = n.dataset.photo ?? '';
  return /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(id) ? photoMarkdown(id, n.dataset.alt ?? '') : null;
}

/** The editor's (or pasted) HTML as Markdown. */
export function htmlToMarkdown(root: Node): string {
  const blocks: string[] = [];
  // Paragraph lines that would read as a list item or heading get escaped; so does a lone video link
  // in a paragraph only if it was typed as a link, not inserted as a video (it stays a player).
  const para = (t: string) => t.split('\n').map((l) => l.replace(/^(\s*)(-|#{1,4}|\d+)([.)]?\s)/, (m, sp, mark, rest) =>
    /^\d+$/.test(mark) ? (rest.startsWith('.') || rest.startsWith(')') ? `${sp}${mark}\\${rest}` : m) : `${sp}\\${mark}${rest}`)).join('\n');
  let loose: Node[] = [];
  const flushLoose = () => {
    if (!loose.length) return;
    const holder = document.createElement('div');
    for (const n of loose) holder.appendChild(n.cloneNode(true));
    const text = inlineMd(holder).replace(/^\n+|\n+$/g, '');
    if (text.trim()) blocks.push(para(text));
    loose = [];
  };
  const walk = (parent: Node) => {
    for (const n of parent.childNodes) {
      if (!(n instanceof HTMLElement) || !BLOCKS.has(n.tagName)) {
        if (n instanceof HTMLElement && n.classList.contains('video-chip')) { flushLoose(); blocks.push(n.dataset.url ?? ''); continue; }
        if (n instanceof HTMLElement && n.classList.contains('photo-chip')) { flushLoose(); const md = photoChip(n); if (md) blocks.push(md); continue; }
        loose.push(n); continue;
      }
      flushLoose();
      const tag = n.tagName;
      if (n.classList.contains('video-chip')) blocks.push(n.dataset.url ?? '');
      else if (n.classList.contains('photo-chip')) { const md = photoChip(n); if (md) blocks.push(md); }
      else if (/^H[1-6]$/.test(tag)) { const t = inlineMd(n).replace(/\n/g, ' ').trim(); if (t) blocks.push(`## ${t}`); }
      else if (tag === 'UL' || tag === 'OL') {
        const items = [...n.children].filter((c) => c.tagName === 'LI')
          .map((li, i) => `${tag === 'OL' ? `${i + 1}.` : '-'} ${inlineMd(li).replace(/\n+/g, ' ').trim()}`).filter((l) => !/^(-|\d+\.)\s*$/.test(l));
        if (items.length) blocks.push(items.join('\n'));
      } else if (tag === 'DIV' || tag === 'SECTION' || tag === 'ARTICLE' || tag === 'BLOCKQUOTE' || tag === 'HEADER' || tag === 'FOOTER' || tag === 'TABLE') {
        // Containers (and Chrome's one-div-per-line): recurse, so nested blocks stay blocks.
        if ([...n.children].some((c) => BLOCKS.has(c.tagName) || c.classList.contains('video-chip') || c.classList.contains('photo-chip'))) walk(n);
        else { const t = inlineMd(n).replace(/^\n+|\n+$/g, ''); if (t.trim()) blocks.push(para(t)); }
      } else { const t = inlineMd(n).replace(/^\n+|\n+$/g, ''); if (t.trim()) blocks.push(para(t)); }
    }
    flushLoose();
  };
  walk(root);
  return blocks.join('\n\n').trim();
}
