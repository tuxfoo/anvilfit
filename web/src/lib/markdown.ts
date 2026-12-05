// SPDX-License-Identifier: AGPL-3.0-or-later
// A small, safe Markdown subset for notes: paragraphs, line breaks, - and 1. lists, **bold**, *italic*,
// `code` and [links](https://…). Text is HTML-escaped first, and only http(s) links are made, so a
// note can never inject markup or scripts.

const escape = (s: string) =>
  s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;').replace(/'/g, '&#39;');

function inline(s: string): string {
  // Code spans first, so their content isn't formatted.
  const codes: string[] = [];
  s = s.replace(/`([^`]+)`/g, (_, c) => { codes.push(c); return `\u0000${codes.length - 1}\u0000`; });
  s = s.replace(/\[([^\]]+)\]\((https?:\/\/[^\s)]+)\)/g, '<a href="$2" target="_blank" rel="noopener noreferrer nofollow">$1</a>');
  s = s.replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>');
  s = s.replace(/(^|[^*])\*([^*\s][^*]*)\*/g, '$1<em>$2</em>');
  return s.replace(/\u0000(\d+)\u0000/g, (_, i) => `<code>${codes[Number(i)]}</code>`);
}

export function renderMarkdown(src: string): string {
  const out: string[] = [];
  let para: string[] = [];
  type List = { tag: 'ul' | 'ol'; items: string[] };
  let list: List | null = null;
  const flushPara = () => { if (para.length) out.push(`<p>${para.map(inline).join('<br>')}</p>`); para = []; };
  const flushList = () => { if (list) out.push(`<${list.tag}>${list.items.map((i) => `<li>${inline(i)}</li>`).join('')}</${list.tag}>`); list = null; };
  for (const line of escape(src.replace(/\r\n/g, '\n').trim()).split('\n')) {
    const ul = /^\s*[-*]\s+(.*)$/.exec(line);
    const ol = /^\s*\d+[.)]\s+(.*)$/.exec(line);
    const item = ul ?? ol;
    if (item) {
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
  return out.join('');
}
