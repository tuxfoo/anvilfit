import { intlLocale } from './i18n.svelte';
// SPDX-License-Identifier: AGPL-3.0-or-later
// Small helpers shared by the hand-built SVG charts.

export const linear = (d0: number, d1: number, r0: number, r1: number) => (v: number) =>
  d1 === d0 ? (r0 + r1) / 2 : r0 + ((v - d0) / (d1 - d0)) * (r1 - r0);

/** "Nice" round tick values covering [min, max], about `count` of them. */
export function niceTicks(min: number, max: number, count = 5): number[] {
  const span = max - min || 1;
  const raw = span / count;
  const mag = 10 ** Math.floor(Math.log10(raw));
  const step = [1, 2, 2.5, 5, 10].map((m) => m * mag).find((s) => s >= raw) ?? raw;
  const out: number[] = [];
  for (let v = Math.ceil(min / step) * step; v <= max + 1e-9; v += step) out.push(Number(v.toFixed(6)));
  return out;
}

/** Offset of a time zone from UTC in ms at a given instant. */
export function tzOffsetMs(tz: string, at: number): number {
  const parts = new Intl.DateTimeFormat('en-US', {
    timeZone: tz, hourCycle: 'h23', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit',
  }).formatToParts(new Date(at));
  const get = (t: string) => Number(parts.find((p) => p.type === t)?.value);
  const asUtc = Date.UTC(get('year'), get('month') - 1, get('day'), get('hour'), get('minute'), get('second'));
  return asUtc - Math.floor(at / 1000) * 1000;
}

const HOUR = 3_600_000;
const DAY = 24 * HOUR;

/** Time ticks aligned to local (time zone) boundaries, at most one per `minPx` pixels. */
export function timeTicks(from: number, to: number, widthPx: number, tz: string, minPx = 90): { t: number; label: string; major: boolean }[] {
  const steps = [HOUR, 3 * HOUR, 6 * HOUR, 12 * HOUR, DAY, 2 * DAY, 7 * DAY, 14 * DAY, 30 * DAY];
  const maxTicks = Math.max(2, Math.floor(widthPx / minPx));
  const step = steps.find((s) => (to - from) / s <= maxTicks) ?? 30 * DAY;
  const off = tzOffsetMs(tz, from);
  const first = Math.ceil((from + off) / step) * step - off;
  const out: { t: number; label: string; major: boolean }[] = [];
  for (let t = first; t <= to; t += step) {
    const localMidnight = ((t + off) % DAY + DAY) % DAY === 0;
    const label = step >= DAY || localMidnight
      ? new Date(t).toLocaleDateString(intlLocale(), { month: 'short', day: 'numeric', timeZone: tz })
      : new Date(t).toLocaleTimeString(intlLocale(), { hour: 'numeric', minute: '2-digit', timeZone: tz });
    out.push({ t, label, major: localMidnight });
  }
  return out;
}

/** Index of the item whose key is closest to `target` (items sorted by key). */
export function nearestIndex<T>(items: T[], key: (item: T) => number, target: number): number {
  let lo = 0, hi = items.length - 1;
  if (hi < 0) return -1;
  while (lo < hi) {
    const mid = (lo + hi) >> 1;
    if (key(items[mid]) < target) lo = mid + 1; else hi = mid;
  }
  if (lo > 0 && Math.abs(key(items[lo - 1]) - target) < Math.abs(key(items[lo]) - target)) return lo - 1;
  return lo;
}

/** Bar path with 4px rounded top corners, anchored flat on the baseline. */
export function barPath(x: number, y: number, w: number, baseline: number, r = 4): string {
  const h = baseline - y;
  if (h <= 0 || w <= 0) return '';
  const rr = Math.min(r, w / 2, h);
  return `M${x},${baseline}V${y + rr}Q${x},${y} ${x + rr},${y}H${x + w - rr}Q${x + w},${y} ${x + w},${y + rr}V${baseline}Z`;
}
