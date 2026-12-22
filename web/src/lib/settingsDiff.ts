// SPDX-License-Identifier: AGPL-3.0-or-later
import type { UserSettings } from './types';

// Nested settings are JSON values. Property order doesn't matter, but array order does.
function sameValue(a: unknown, b: unknown): boolean {
  if (a === b) return true;
  if (!a || !b || typeof a !== 'object' || typeof b !== 'object') return false;
  if (Array.isArray(a) || Array.isArray(b)) {
    return Array.isArray(a) && Array.isArray(b) && a.length === b.length && a.every((v, i) => sameValue(v, b[i]));
  }
  const entries = Object.entries(a);
  return entries.length === Object.keys(b).length &&
    entries.every(([key, value]) => Object.hasOwn(b, key) && sameValue(value, Reflect.get(b, key)));
}

const isFields = (v: unknown): v is Record<string, unknown> => !!v && typeof v === 'object' && !Array.isArray(v);

/** The fields of [draft] that differ; a cleared number input can be undefined, which is sent as null. */
function changed(loaded: object, draft: object): [string, unknown][] {
  return Object.entries(draft)
    .filter(([key, value]) => !sameValue(Reflect.get(loaded, key) ?? null, value ?? null))
    .map(([key, value]) => [key, value ?? null]);
}

/**
 * What a form changed, for saveSettings: whole settings in `set`, and for those made of several fields
 * (goals, macros, profile) just the changed fields in `merge`. Only fields present in the draft count.
 */
export function settingsDiff(loaded: Partial<UserSettings>, draft: Partial<UserSettings>) {
  const set: Record<string, unknown> = {}, merge: Record<string, Record<string, unknown>> = {};
  for (const [key, value] of changed(loaded, draft)) {
    const before = Reflect.get(loaded, key);
    if (isFields(before) && isFields(value)) merge[key] = Object.fromEntries(changed(before, value));
    else set[key] = value;
  }
  return { set, merge } as { set: Partial<UserSettings>; merge: Record<string, Record<string, unknown>> };
}

export type EmailEdit = { mode: NonNullable<UserSettings['email']>['mode'] } | { kind: string; on: boolean };

/** Only top-level sets support add/remove, so read the latest email exclusions before editing one. */
export async function emailChange(edit: EmailEdit, readOff: () => Promise<string[]>) {
  if ('mode' in edit) return { merge: { email: { mode: edit.mode } } };
  const off = new Set(await readOff());
  if (edit.on) off.delete(edit.kind); else off.add(edit.kind);
  return { merge: { email: { off: [...off] } } };
}
