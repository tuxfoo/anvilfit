// SPDX-License-Identifier: AGPL-3.0-or-later
import { onDestroy } from 'svelte';

/**
 * For a load that can be started again before the last one answers (another day picked, a refresh):
 * `const run = gate.start()` at the top, then after each await `if (gate.stale(run)) return;`, so only
 * the newest load writes its results, and none does once the component is gone. Call in a component.
 */
export function latestOnly() {
  let current = 0;
  onDestroy(() => { current = -1; });
  return {
    start: () => (current < 0 ? -2 : ++current),
    stale: (run: number) => run !== current,
  };
}
