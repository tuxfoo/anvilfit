// SPDX-License-Identifier: AGPL-3.0-or-later
import { onMount } from 'svelte';
import { createDraftStore } from './drafts';
import type { PersonRef } from './session.svelte';

export const drafts = createDraftStore<{ hash: string; viewing: PersonRef | null }>();
export const recovery = $state({ visible: false });

export function clearDrafts() {
  drafts.discard();
  recovery.visible = false;
}

/** Read the live fields synchronously on expiry, before failed requests unwind.
 * Snapshot just the data so no component or reactive proxy stays alive. */
export function keepDraft<T>(key: string | (() => string), read: () => T | undefined, restore: (fields: T) => void) {
  const id = () => typeof key === 'string' ? key : key();
  onMount(() => {
    const unregister = drafts.register(() => {
      const fields = read();
      if (fields !== undefined) return [id(), $state.snapshot(fields)];
    });
    // Let initial effects set defaults before filling fields or opening a modal.
    let mounted = true;
    queueMicrotask(() => {
      if (!mounted) return;
      const fields = drafts.take<T>(id());
      if (fields === undefined) return;
      restore(fields);
      recovery.visible = true;
    });
    return () => { mounted = false; unregister(); };
  });
}
