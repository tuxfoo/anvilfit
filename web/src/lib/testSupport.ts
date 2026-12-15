// SPDX-License-Identifier: AGPL-3.0-or-later
import type { SyncRecord } from './types';

// The browser project does not depend on @types/node.
// @ts-ignore Node built-in
export { test } from 'node:test';
// @ts-ignore Node built-in
export { default as assert } from 'node:assert/strict';

export function record(kind: string, startTime: string, payload: SyncRecord['payload'], endTime?: string): SyncRecord {
  return { id: startTime, kind, startTime, endTime, payload, provenance: { origin: 'test' },
    deleted: false, version: 1, seq: 1, updatedAt: startTime, updatedBy: 'test' };
}
