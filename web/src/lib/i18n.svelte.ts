// SPDX-License-Identifier: AGPL-3.0-or-later
// The website's text, in the reader's language. English (src/i18n/en.json) is built in and is the
// fallback for anything a translation lacks; other languages are files next to it, loaded when chosen.
// See docs/translating.md.
//
//   t('nav.today')                          → "Today"
//   t('groups.members', { count: 3 })       → "3 members" (plural forms chosen by Intl.PluralRules)
//   t('chat.wrote', { name: 'Sam' })        → "Sam wrote in a group chat"
//
// Keys are checked by TypeScript (svelte-check): a key missing from en.json is a type error.
import en from '../i18n/en.json';

type Plural = { other: string; zero?: string; one?: string; two?: string; few?: string; many?: string };
type PluralForm = keyof Plural;
/** A plural is an object whose keys are all plural forms (so a section may still have a key called "other"). */
type IsPlural<V> = V extends Plural ? (Exclude<keyof V, PluralForm> extends never ? true : false) : false;
type Leaves<T, P extends string = ''> = {
  [K in keyof T & string]: T[K] extends string ? `${P}${K}` : IsPlural<T[K]> extends true ? `${P}${K}` : Leaves<T[K], `${P}${K}.`>;
}[keyof T & string];

/** Every message key in the English file. */
export type MessageKey = Leaves<typeof en>;
export type Values = Record<string, string | number>;
type Messages = { [k: string]: string | Plural | Messages };

/** A test language for translators and developers: English, accented and bracketed, so text that isn't translated yet stands out. */
export const PSEUDO = 'en-XA';

const files = import.meta.glob<{ default: Messages }>('../i18n/*.json');
/** Languages with a translation file (English first). */
export const LANGUAGES: string[] = [
  'en',
  ...Object.keys(files).map((p) => p.replace(/^.*\/(.+)\.json$/, '$1')).filter((l) => l !== 'en').sort(),
  ...(import.meta.env.DEV ? [PSEUDO] : []),
];

const STORE = 'anvilfit.language';

export const i18n = $state<{ locale: string; messages: Messages; chosen: string | null }>({
  locale: 'en', messages: en as Messages, chosen: null,
});

/** The locale for Intl formatting (numbers, dates): the pseudo language formats as English. */
export const intlLocale = () => (i18n.locale === PSEUDO ? 'en' : i18n.locale);

/** The best of [LANGUAGES] for a list of wanted tags ("pt-BR" falls back to "pt", then English). */
export function bestLanguage(wanted: readonly string[]): string {
  for (const w of wanted) {
    if (LANGUAGES.includes(w)) return w;
    const base = w.split('-')[0];
    if (LANGUAGES.includes(base)) return base;
  }
  return 'en';
}

/**
 * Switches language. [tag]: a language from [LANGUAGES], or null to follow the browser. Remembered on
 * this browser (so the sign-in page is right too); the account setting is saved by the caller.
 */
export async function setLanguage(tag: string | null): Promise<void> {
  const locale = tag && LANGUAGES.includes(tag) ? tag : bestLanguage(navigator.languages ?? [navigator.language]);
  let messages: Messages = en as Messages;
  if (locale === PSEUDO) messages = pseudo(en as Messages);
  else if (locale !== 'en') {
    const load = files[`../i18n/${locale}.json`];
    messages = load ? (await load()).default : (en as Messages);
  }
  i18n.locale = locale; i18n.messages = messages; i18n.chosen = tag;
  try { if (tag) localStorage.setItem(STORE, tag); else localStorage.removeItem(STORE); } catch { /* private mode */ }
  document.documentElement.lang = intlLocale();
  dispatchEvent(new Event('anvilfit:language'));
}

/** Starts in the language chosen on this browser before, or the browser's own. */
export function initLanguage(): Promise<void> {
  let saved: string | null = null;
  try { saved = localStorage.getItem(STORE); } catch { /* private mode */ }
  return setLanguage(saved);
}

const FORMS = ['zero', 'one', 'two', 'few', 'many', 'other'];
const isPlural = (v: unknown): v is Plural =>
  !!v && typeof v === 'object' && typeof (v as Plural).other === 'string' && Object.keys(v).every((k) => FORMS.includes(k));

const lookup = (m: Messages, key: string): string | Plural | undefined => {
  let at: string | Plural | Messages | undefined = m;
  for (const part of key.split('.')) {
    if (at == null || typeof at === 'string') return undefined;
    at = (at as Messages)[part];
  }
  return at as string | Plural | undefined;
};

const plurals = new Map<string, Intl.PluralRules>();
function pick(p: Plural, count: number): string {
  const loc = intlLocale();
  let rules = plurals.get(loc);
  if (!rules) { rules = new Intl.PluralRules(loc); plurals.set(loc, rules); }
  if (count === 0 && p.zero != null) return p.zero;
  return p[rules.select(count) as keyof Plural] ?? p.other;
}

/** Fills {name} placeholders; numbers are formatted for the language. */
function fill(text: string, values?: Values): string {
  if (!values) return text;
  return text.replace(/\{(\w+)\}/g, (all, name: string) => {
    const v = values[name];
    if (v == null) return all;
    return typeof v === 'number' ? v.toLocaleString(intlLocale()) : v;
  });
}

/** The message for [key] in the current language (English if it's missing there, the key if it's missing everywhere). */
export function t(key: MessageKey, values?: Values): string {
  const found = lookup(i18n.messages, key) ?? lookup(en as Messages, key);
  if (found == null) {
    if (import.meta.env.DEV) console.warn(`missing message: ${key}`);
    return key;
  }
  const text = typeof found === 'string' ? found : pick(found, Number(values?.count ?? 0));
  return fill(text, values);
}

/**
 * For keys made at run time from data (a nutrient's key, an exercise type): the message if there is one,
 * otherwise [fallback] (usually the server's English name).
 */
export function tx(key: string, fallback: string, values?: Values): string {
  const found = lookup(i18n.messages, key) ?? lookup(en as Messages, key);
  if (found == null || (typeof found !== 'string' && !isPlural(found))) return fallback;
  return fill(typeof found === 'string' ? found : pick(found, Number(values?.count ?? 0)), values);
}

/**
 * A message with tags, split for rendering: "Read the <link>rules</link>." → text, then a "link" part.
 * Used by <Trans> so translators can move links and emphasis around within a sentence.
 */
export function parts(key: MessageKey, values?: Values): { text: string; tag?: string }[] {
  const out: { text: string; tag?: string }[] = [];
  const re = /<(\w+)>(.*?)<\/\1>/g;
  const s = t(key, values);
  let last = 0;
  for (let m = re.exec(s); m; m = re.exec(s)) {
    if (m.index > last) out.push({ text: s.slice(last, m.index) });
    out.push({ text: m[2], tag: m[1] });
    last = m.index + m[0].length;
  }
  if (last < s.length) out.push({ text: s.slice(last) });
  return out;
}

/** The language's own name for itself ("Deutsch", "English"). */
export function languageName(tag: string): string {
  if (tag === PSEUDO) return 'Pseudo (for translators)';
  try { return new Intl.DisplayNames([tag], { type: 'language' }).of(tag) ?? tag; } catch { return tag; }
}

const ACCENTS: Record<string, string> = {
  a: 'á', e: 'é', i: 'í', o: 'ö', u: 'ü', c: 'ç', n: 'ñ', y: 'ý', A: 'Å', E: 'É', I: 'Í', O: 'Ö', U: 'Ü', C: 'Ç', N: 'Ñ',
};
/** English made visibly different but readable, keeping {placeholders} and <tags> intact, and ~30% longer. */
function pseudoText(s: string): string {
  const accented = s.replace(/(\{\w+\}|<\/?\w+>)|([A-Za-z])/g, (all, keep: string | undefined, ch: string | undefined) => keep ?? ACCENTS[ch!] ?? ch!);
  return `[${accented}${'·'.repeat(Math.ceil(s.length * 0.3))}]`;
}
function pseudo(m: Messages): Messages {
  const out: Messages = {};
  for (const [k, v] of Object.entries(m)) {
    out[k] = typeof v === 'string' ? pseudoText(v)
      : isPlural(v) ? Object.fromEntries(Object.entries(v).map(([f, x]) => [f, pseudoText(x as string)])) as Plural
      : pseudo(v as Messages);
  }
  return out;
}
