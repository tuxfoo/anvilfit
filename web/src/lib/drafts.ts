// SPDX-License-Identifier: AGPL-3.0-or-later
const lifetime = 30 * 60_000;

/** Only mounted forms supply snapshots. The tab holds them while signed out, then
 * hands each one back once, as its page, dialog or thread mounts. */
export function createDraftStore<Context>() {
  const forms = new Set<() => [string, unknown] | undefined>();
  let held: { owner: string; context: Context; expires: number; fields: Map<string, unknown> } | undefined;
  let unlocked = false;
  let timer: ReturnType<typeof setTimeout> | undefined;

  function discard() {
    clearTimeout(timer);
    held = undefined;
    unlocked = false;
  }

  function capture(owner: string, context: Context) {
    discard();
    const fields = new Map<string, unknown>();
    for (const read of forms) {
      const entry = read();
      if (entry) fields.set(...entry);
    }
    if (!fields.size) return;
    held = { owner, context, fields, expires: Date.now() + lifetime };
    timer = setTimeout(discard, lifetime);
  }

  function resume(owner: string) {
    if (!held || held.owner !== owner || Date.now() >= held.expires) {
      discard();
      return;
    }
    unlocked = true;
    return held.context;
  }

  function take<T>(key: string): T | undefined {
    if (!unlocked || !held) return;
    // Timers can be delayed while a tab is asleep.
    if (Date.now() >= held.expires) { discard(); return; }
    const value = held.fields.get(key);
    held.fields.delete(key);
    if (!held.fields.size) discard();
    return value as T | undefined;
  }

  function register(read: () => [string, unknown] | undefined) {
    forms.add(read);
    return () => { forms.delete(read); };
  }

  return { register, capture, resume, take, discard, has: (key: string) => unlocked && !!held?.fields.has(key) };
}
