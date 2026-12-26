// SPDX-License-Identifier: AGPL-3.0-or-later
// Checks the translation files in src/i18n against English (en.json), before every build:
//   errors (fail):  a key English doesn't have, different {placeholders} or <tags>, a plural without "other",
//                   a key given twice in one object (JSON keeps the last silently), or a file that isn't valid JSON;
//   warnings:       keys not translated yet (English shows instead), English keys nothing uses.
// Keys used in the code are checked by TypeScript (svelte-check): see src/lib/i18n.svelte.ts.
import { readFileSync, readdirSync, statSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..', 'src');
const dir = join(root, 'i18n');
const PLURAL = ['zero', 'one', 'two', 'few', 'many', 'other'];
const isPlural = (v) => v && typeof v === 'object' && typeof v.other === 'string' && Object.keys(v).every((k) => PLURAL.includes(k));

/** key → string, or key → { form: string } for plurals. */
function flatten(obj, prefix = '', out = new Map()) {
  for (const [k, v] of Object.entries(obj)) {
    const key = prefix + k;
    if (typeof v === 'string' || isPlural(v)) out.set(key, v);
    else if (v && typeof v === 'object') flatten(v, key + '.', out);
    else out.set(key, v);
  }
  return out;
}
const marks = (s) => [...new Set([...s.matchAll(/\{(\w+)\}|<\/?(\w+)>/g)].map((m) => m[0]))].sort().join(' ');
const texts = (v) => (typeof v === 'string' ? [v] : Object.values(v));

let errors = 0;
const err = (msg) => { errors++; console.error(`i18n error: ${msg}`); };
const warn = (msg) => console.warn(`i18n: ${msg}`);

/** Keys repeated within one object: JSON.parse keeps the last one and says nothing. */
function duplicateKeys(text) {
  const found = [], stack = [];
  for (let i = 0; i < text.length; i++) {
    const c = text[i];
    if (c === '{') stack.push(new Set());
    else if (c === '}') stack.pop();
    else if (c === '"') {
      let j = i + 1;
      while (j < text.length && text[j] !== '"') j += text[j] === '\\' ? 2 : 1;
      const str = text.slice(i + 1, j);
      i = j;
      let k = j + 1;
      while (/\s/.test(text[k] ?? '')) k++;
      const keys = stack.at(-1);
      if (text[k] === ':' && keys) { if (keys.has(str)) found.push(str); keys.add(str); }
    }
  }
  return found;
}

function load(file) {
  try {
    const text = readFileSync(join(dir, file), 'utf8');
    for (const k of duplicateKeys(text)) err(`${file}: "${k}" is given twice in the same object`);
    return flatten(JSON.parse(text));
  }
  catch (e) { err(`${file}: ${e.message}`); return new Map(); }
}

const en = load('en.json');
for (const [key, v] of en) {
  if (typeof v !== 'string' && !isPlural(v)) err(`en.json: ${key} must be text or a plural ({ "one": …, "other": … })`);
}

for (const file of readdirSync(dir).filter((f) => f.endsWith('.json') && f !== 'en.json').sort()) {
  const tr = load(file);
  const missing = [];
  for (const [key, v] of tr) {
    const base = en.get(key);
    if (base === undefined) { err(`${file}: "${key}" isn't in en.json (renamed or removed?)`); continue; }
    if (typeof v !== 'string' && !isPlural(v)) { err(`${file}: "${key}" must be text or a plural`); continue; }
    if (isPlural(base) !== isPlural(v) && typeof base === 'string') { err(`${file}: "${key}" is plain text in English`); continue; }
    const want = marks(texts(base).join(' '));
    for (const s of texts(v)) {
      // Each form may leave out {count} ("one" often says "a"), but nothing else may differ.
      const got = marks(s);
      const extra = got.split(' ').filter((m) => m && !want.split(' ').includes(m));
      if (extra.length) err(`${file}: "${key}" has ${extra.join(', ')}, which English doesn't`);
      const lost = want.split(' ').filter((m) => m && m !== '{count}' && !got.split(' ').includes(m));
      if (lost.length) err(`${file}: "${key}" is missing ${lost.join(', ')}`);
    }
  }
  for (const key of en.keys()) if (!tr.has(key)) missing.push(key);
  const done = en.size - missing.length;
  console.log(`i18n: ${file.replace('.json', '')}: ${done} of ${en.size} translated (${Math.round((100 * done) / en.size)}%)`);
}

// English keys nothing refers to: a quoted key anywhere in the code, or a `prefix.${…}` / `prefix.start${…}` template.
function walk(d, out = []) {
  for (const f of readdirSync(d)) {
    const p = join(d, f);
    if (statSync(p).isDirectory()) { if (f !== 'i18n') walk(p, out); }
    else if (/\.(ts|svelte)$/.test(f)) out.push(readFileSync(p, 'utf8'));
  }
  return out;
}
const code = walk(root).join('\n');
const quoted = new Set([...code.matchAll(/['"`]([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)['"`]/g)].map((m) => m[1]));
const prefixes = [...code.matchAll(/`([a-zA-Z0-9_]+\.[a-zA-Z0-9_.]*)\$\{/g)].map((m) => m[1]);
const unused = [...en.keys()].filter((k) => !quoted.has(k) && !prefixes.some((p) => k.startsWith(p)));
if (unused.length) warn(`English keys nothing uses (${unused.length}): ${unused.join(', ')}`);

if (errors) { console.error(`i18n: ${errors} error(s)`); process.exit(1); }
