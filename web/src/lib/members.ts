// SPDX-License-Identifier: AGPL-3.0-or-later
import type { PersonRef } from './session.svelte';

export type Member = PersonRef & { notify?: boolean };

/** Normalize names and email once per roster, then reuse them on each keystroke. */
export function memberSearch(members: Member[]) {
  const names = members.map(m => `${m.displayName} ${m.email}`.toLowerCase());
  return (query: string, onlyNotified: boolean) => {
    const q = query.trim().toLowerCase();
    if (!q && !onlyNotified) return members;
    return members.filter((m, i) => (!onlyNotified || m.notify !== false) && names[i].includes(q));
  };
}
