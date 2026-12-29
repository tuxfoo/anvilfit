// SPDX-License-Identifier: AGPL-3.0-or-later
const lifetime = 30 * 60_000;
const slot = 'anvilfit.drafts.v1';

/** One tab, one verified account. Only registered, explicitly selected fields
 * enter the cache. A registration keeps its original key through teardown. */
export function createDraftStore<Context>(storage?: Pick<Storage, 'getItem' | 'setItem' | 'removeItem'>) {
  const forms = new Set<() => void>();
  const fields = new Map<string, unknown>();
  let owner = '';
  let locked = true;
  let generation = 0;
  let expires = 0;
  let context: Context | undefined;
  let timer: ReturnType<typeof setTimeout> | undefined;

  function erase() {
    try { storage?.removeItem(slot); } catch { /* private browsing */ }
  }

  function discard() {
    clearTimeout(timer);
    generation++;
    forms.clear();
    fields.clear();
    owner = '';
    locked = true;
    expires = 0;
    context = undefined;
    erase();
  }

  function snapshot() {
    for (const save of forms) save();
  }

  // Keep live drafts in memory. Flush on reload and on session expiry only.
  function flush() {
    if (!owner) return true;
    if (!locked) { expireStale(); snapshot(); }
    erase();
    if (!fields.size) return true;
    try {
      storage?.setItem(slot, JSON.stringify({ owner, expires: locked ? expires : Date.now() + lifetime, context, fields: [...fields] }));
      return !!storage;
    } catch { return false; }
  }

  function capture(account: string, at: Context) {
    if (owner && owner !== account) return discard();
    owner = account;
    snapshot();
    locked = true;
    generation++;
    forms.clear();
    if (!fields.size) return discard();
    context = at;
    expires = Date.now() + lifetime;
    clearTimeout(timer);
    timer = setTimeout(discard, lifetime);
    flush();
  }

  function resume(account: string) {
    if (!owner) {
      try {
        const raw = storage?.getItem(slot);
        if (raw) {
          const saved = JSON.parse(raw);
          if (saved.owner === account && saved.expires > Date.now()) {
            for (const [key, value] of saved.fields) fields.set(key, value);
            context = saved.context;
            expires = saved.expires;
          }
        }
      } catch { discard(); }
    }
    erase();
    if ((owner && owner !== account) || (expires && Date.now() >= expires)) discard();
    owner = account;
    locked = false;
    clearTimeout(timer);
    const pending = context;
    context = undefined;
    return pending;
  }

  function expireStale() {
    if (expires && Date.now() >= expires) {
      fields.clear();
      expires = 0;
    }
  }

  function has(key: string) {
    expireStale();
    return !locked && fields.has(key);
  }

  function take<T>(key: string): T | undefined {
    if (!has(key)) return;
    const value = fields.get(key);
    fields.delete(key);
    return value as T;
  }

  function register(read: () => [string, unknown] | undefined) {
    const epoch = generation;
    const save = () => {
      try {
        expireStale();
        const entry = read();
        if (entry) {
          const [key, value] = entry;
          if (value === undefined) fields.delete(key);
          else fields.set(key, value);
        }
      } catch { /* A detached form must not prevent sign-out. */ }
    };
    forms.add(save);
    return () => {
      if (epoch === generation && !locked) save();
      forms.delete(save);
    };
  }

  return { register, capture, resume, has, take, discard, flush };
}
