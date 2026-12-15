// SPDX-License-Identifier: AGPL-3.0-or-later

/** Ignore repeat clicks until the action settles, including when it fails. */
export function onceWhileBusy<A extends unknown[]>(action: (...args: A) => Promise<void>) {
  let busy = false;
  return async (...args: A) => {
    if (busy) return;
    busy = true;
    try { await action(...args); }
    finally { busy = false; }
  };
}

/** Poll only while visible. A slow response never overlaps the next tick. */
export function poll(ms: number, refresh: () => Promise<boolean>, page: EventTarget & { hidden: boolean } = document) {
  let delay = ms;
  let stopped = false;
  let timer: ReturnType<typeof setTimeout> | undefined;
  const run = onceWhileBusy(async () => {
    clearTimeout(timer);
    if (stopped || page.hidden) return;
    let ok = false;
    try { ok = await refresh(); } catch { /* Back off on a rejected refresh too. */ }
    delay = ok ? ms : Math.min(delay * 2, ms * 8);
    if (!stopped && !page.hidden) timer = setTimeout(run, delay);
  });
  page.addEventListener('visibilitychange', run);
  timer = setTimeout(run, ms);
  return () => {
    stopped = true;
    clearTimeout(timer);
    page.removeEventListener('visibilitychange', run);
  };
}

/** Return an effect cleanup that drops late results and errors when the input changes. */
export function readWhileLive<T>(read: () => Promise<T>, apply: (value: T) => void, fail: (error: unknown) => void) {
  let live = true;
  async function load() {
    try {
      const value = await read();
      if (live) apply(value);
    } catch (error) { if (live) fail(error); }
  }
  void load();
  return () => { live = false; };
}
