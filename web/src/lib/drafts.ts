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
      try {
        const entry = read();
        if (entry) fields.set(...entry);
      } catch { /* A form tearing down must never prevent sign-out. */ }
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

  function has(key: string) {
    // Timers can be delayed while a tab is asleep.
    if (held && Date.now() >= held.expires) discard();
    return unlocked && !!held?.fields.has(key);
  }

  function take<T>(key: string): T | undefined {
    if (!has(key) || !held) return;
    const value = held.fields.get(key);
    held.fields.delete(key);
    if (!held.fields.size) discard();
    return value as T | undefined;
  }

  function register(read: () => [string, unknown] | undefined) {
    forms.add(read);
    return () => { forms.delete(read); };
  }

  return { register, capture, resume, has, take, discard };
}
