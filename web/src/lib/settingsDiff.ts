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

/** Only fields present in the draft are candidates. A cleared number input can be undefined. */
export function settingsDiff(loaded: Partial<UserSettings>, draft: Partial<UserSettings>): Partial<UserSettings> {
  const changes = Object.entries(draft)
    .filter(([key, value]) => !sameValue(loaded[key as keyof UserSettings] ?? null, value ?? null))
    .map(([key, value]) => [key, value ?? null]);
  return Object.fromEntries(changes);
}
