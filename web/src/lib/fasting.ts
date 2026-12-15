// SPDX-License-Identifier: AGPL-3.0-or-later
// Fasting: a fast runs from its start until it's ended (the record's endTime), aiming for goalHours.

import type { SyncRecord } from './types';
import { t } from './i18n.svelte';

export interface FastPayload { goalHours: number; note?: string | null }
export const PRESETS = [12, 14, 16, 18, 20, 24, 36];

export const hoursBetween = (a: string | number, b: string | number) => (new Date(b).getTime() - new Date(a).getTime()) / 3_600_000;
/** How long a fast lasted, or has lasted so far. */
export const hoursOf = (r: SyncRecord, now = Date.now()) => ((r.endTime ? Date.parse(r.endTime) : now) - Date.parse(r.startTime)) / 3_600_000;
export const goalOf = (r: SyncRecord) => (r.payload as unknown as FastPayload).goalHours;
export const progress = (r: SyncRecord, now = Date.now()) => Math.max(0, Math.min(1, hoursOf(r, now) / goalOf(r)));
export const reached = (r: SyncRecord) => !!r.endTime && hoursOf(r) >= goalOf(r) - 1 / 60;

/** "15 h 42 min" (or "42 min", "16 h"); [short]: "15h 42m", for tight spaces. */
export function hm(hours: number, short = false): string {
  const m = Math.max(0, Math.round(hours * 60));
  const h = Math.floor(m / 60), r = m % 60;
  if (short) return h === 0 ? t('time.minutesShort', { m: r }) : r ? t('time.hoursMinutesShort', { h, m: r }) : t('time.hoursShort', { h });
  return h === 0 ? t('time.minutes', { m: r }) : r ? t('time.hoursMinutes', { h, m: r }) : t('time.hours', { h });
}

export interface FastStats { count: number; reachedCount: number; avgHours: number; longest: number }
export function fastStats(done: SyncRecord[]): FastStats | null {
  if (!done.length) return null;
  const hs = done.map((r) => hoursOf(r));
  return { count: done.length, reachedCount: done.filter(reached).length, avgHours: hs.reduce((a, b) => a + b, 0) / hs.length, longest: Math.max(...hs) };
}
