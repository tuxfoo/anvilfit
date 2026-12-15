// SPDX-License-Identifier: AGPL-3.0-or-later
import { onMount } from 'svelte';
import { api, viewAs } from './api';
import type { SyncRecord } from './types';
import { showDialog } from './dialog';
import { createDraftStore } from './drafts';
import type { PersonRef } from './session.svelte';

export const commentKey = (id: string, member = '') => `comment:${member}:${id}`;

export const drafts = createDraftStore<{ hash: string; viewing: PersonRef | null }>();
export const recovery = $state({ visible: false, dialog: '' });

export function clearDrafts() {
  drafts.discard();
  recovery.dialog = '';
  recovery.visible = false;
}

/** Read the live fields synchronously on expiry, before failed requests unwind.
 * Snapshot just the data so no component or reactive proxy stays alive. */
export function keepDraft<T>(key: string | (() => string), read: () => T | undefined, restore: (fields: T) => void, notify = true) {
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
      if (notify) recovery.visible = true;
    });
    return () => { mounted = false; unregister(); };
  });
}

// Default times and amounts alone don't mean someone started an entry.
export function trackForm<T>(key: string, read: () => T, restore: (fields: T) => void) {
  let changed = false;
  keepDraft(key, () => changed ? read() : undefined, (fields) => {
    changed = true;
    restore(fields);
  });
  return {
    input() { changed = true; },
    saved() { changed = false; },
  };
}

/** Closed native dialogs stay mounted. Only reopen the one that was on screen. */
export function keepDialog<T extends { record: SyncRecord | null }>(
  key: string, element: () => HTMLDialogElement, read: () => T,
  restore: (fields: T) => void, openRecord: (record: SyncRecord) => void,
) {
  function notice(dialog: HTMLDialogElement) {
    recovery.dialog = key;
    dialog.addEventListener('close', () => {
      recovery.dialog = '';
      recovery.visible = false;
    }, { once: true });
  }

  if (viewAs.memberId) {
    // Coaches can only comment. Re-read the record in case sharing has changed.
    keepDraft(key, () => element().open ? read().record?.id : undefined, (id) => {
      const dialog = element();
      api.get<SyncRecord>(`/records/${encodeURIComponent(id)}`).then((record) => {
        if (!dialog.isConnected || dialog.open || record.id !== id) return;
        notice(dialog);
        openRecord(record);
      }).catch(() => { /* The member may no longer share this entry. */ });
    }, false);
    return;
  }

  keepDraft(key, () => element().open ? read() : undefined, (fields) => {
    restore(fields);
    notice(element());
    showDialog(element());
  });
}
