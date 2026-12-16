// SPDX-License-Identifier: AGPL-3.0-or-later
// Sleep stages as Health Connect (and others) send them, turned into rows for the hypnogram and totals.
import { addDays, isoToZoned } from './format';
import { intlLocale, t } from './i18n.svelte';

export type StageKey = 'awake' | 'rem' | 'light' | 'asleep' | 'deep';

/** Top to bottom on the chart: awake at the top, deepest sleep at the bottom. */
export const STAGE_ROWS: { key: StageKey; label: string }[] = [
  ...(['awake', 'rem', 'light', 'asleep', 'deep'] as const).map((key) => ({ key, get label() { return t(`sleep.stage.${key}`); } })),
];

// Health Connect's stage numbers and names. "Out of bed" and "awake in bed" count as awake;
// "sleeping" (no stage known) is its own row.
const KEY: Record<string, StageKey> = {
  '1': 'awake', '2': 'asleep', '3': 'awake', '4': 'light', '5': 'deep', '6': 'rem', '7': 'awake',
  AWAKE: 'awake', SLEEPING: 'asleep', OUT_OF_BED: 'awake', LIGHT: 'light', DEEP: 'deep', REM: 'rem', AWAKE_IN_BED: 'awake',
};

export interface Segment { start: number; end: number; key: StageKey }
export interface SleepSummary {
  segments: Segment[];
  /** Minutes per stage, only for stages present. */
  minutes: Partial<Record<StageKey, number>>;
  totalMin: number;
  /** In bed minus awake (all of it when there are no stages). */
  asleepMin: number;
}

interface RawStage { start?: string; startTime?: string; end?: string; endTime?: string; stage: string | number }

export function summarize(start: string, end: string, payload: unknown): SleepSummary {
  const raw = ((payload as { stages?: RawStage[] } | null)?.stages ?? []);
  const segments: Segment[] = [];
  for (const st of Array.isArray(raw) ? raw : []) {
    if (!st) continue;
    const a = Date.parse(st.start ?? st.startTime ?? ''); const b = Date.parse(st.end ?? st.endTime ?? '');
    const key = KEY[String(st.stage).toUpperCase()];
    if (!key || !isFinite(a) || !isFinite(b) || b <= a) continue;
    segments.push({ start: a, end: b, key });
  }
  segments.sort((x, y) => x.start - y.start);
  const minutes: Partial<Record<StageKey, number>> = {};
  for (const s of segments) minutes[s.key] = (minutes[s.key] ?? 0) + (s.end - s.start) / 60_000;
  const totalMin = (Date.parse(end) - Date.parse(start)) / 60_000;
  return { segments, minutes, totalMin, asleepMin: Math.max(0, totalMin - (minutes.awake ?? 0)) };
}

// ---- nights, for trends ----


/** Pieces of sleep further apart than this are separate sleeps (a night and a nap); closer, one night. */
export const MAX_GAP_MIN = 90;

/**
 * Everything slept that counts for one day (the day you woke up): the main sleep plus any naps.
 * Many watches split a night into two to four pieces (closing a session when you stir); those are
 * put back together, and where pieces overlap the time is counted once. Same rules as the server's
 * SleepNights.
 */
export interface Night {
  /** yyyy-mm-dd, the day woken up on. */
  date: string;
  /** The main sleep's times, from its first piece to its last (naps don't move bedtime). */
  start: string; end: string;
  inBedMin: number; asleepMin: number;
  /** Minutes per stage over all periods; empty when nothing sent stages. */
  minutes: Partial<Record<StageKey, number>>;
  /** Each period, for opening it. */
  periods: { id: string; start: string; end: string; origin: string }[];
}

interface SleepRecordLike { id: string; startTime: string; endTime?: string | null; payload: unknown; provenance: { origin: string } }

export function nights(records: SleepRecordLike[], tz: string): Night[] {
  const byDate = new Map<string, SleepRecordLike[]>();
  for (const r of records) {
    if (!r.endTime || Date.parse(r.endTime) <= Date.parse(r.startTime)) continue;
    const date = isoToZoned(r.endTime, tz).slice(0, 10);
    byDate.set(date, [...(byDate.get(date) ?? []), r]);
  }
  const out: Night[] = [];
  for (const [date, recs] of byDate) {
    // Earliest first; of copies starting together (two apps, or one written twice), the one with stages
    // first, so the overlap is counted from it rather than from a copy without them.
    const staged = (r: SleepRecordLike) => Object.values(summarize(r.startTime, r.endTime!, r.payload).minutes).some((v) => (v ?? 0) > 0);
    recs.sort((x, y) => Date.parse(x.startTime) - Date.parse(y.startTime) || Number(staged(y)) - Number(staged(x)));
    const n: Night = { date, start: '', end: '', inBedMin: 0, asleepMin: 0, minutes: {}, periods: [] };
    // Time already counted, as merged [start, end] spans.
    const covered: [number, number][] = [];
    const newShare = (a: number, b: number) => {
      let seen = 0;
      for (const [c, d] of covered) seen += Math.max(0, Math.min(b, d) - Math.max(a, c));
      return Math.max(0, 1 - seen / (b - a));
    };
    // Groups of pieces close together; the one with the most sleep is the night.
    const groups: { start: number; end: number; asleep: number }[] = [];
    for (const r of recs) {
      const a = Date.parse(r.startTime), b = Date.parse(r.endTime!);
      const share = newShare(a, b);
      const s = summarize(r.startTime, r.endTime!, r.payload);
      n.inBedMin += s.totalMin * share; n.asleepMin += s.asleepMin * share;
      for (const [k, v] of Object.entries(s.minutes)) if ((v ?? 0) * share > 0) n.minutes[k as StageKey] = (n.minutes[k as StageKey] ?? 0) + v! * share;
      n.periods.push({ id: r.id, start: r.startTime, end: r.endTime!, origin: r.provenance.origin });
      const last = covered[covered.length - 1];
      if (last && a <= last[1]) last[1] = Math.max(last[1], b); else covered.push([a, b]);
      const g = groups[groups.length - 1];
      if (g && a - g.end <= MAX_GAP_MIN * 60_000) { g.end = Math.max(g.end, b); g.asleep += s.asleepMin * share; }
      else groups.push({ start: a, end: b, asleep: s.asleepMin * share });
    }
    const main = groups.reduce((x, y) => (y.asleep > x.asleep ? y : x));
    n.start = new Date(main.start).toISOString(); n.end = new Date(main.end).toISOString();
    out.push(n);
  }
  return out.sort((a, b) => a.date.localeCompare(b.date));
}

// Keep only the most recent zone and locale. Format instants individually across DST changes.
let localClock: { tz: string; fmt: Intl.DateTimeFormat } | undefined;
let displayClock: { locale: string; fmt: Intl.DateTimeFormat } | undefined;

/**
 * Minutes after a pivot time of day (local noon by default), so a night's bedtime and waking sit in
 * one run: 23:30 and 00:30 next to each other. For averaging and charting bed and wake times; see
 * [sleepPivot] for someone who sleeps past noon.
 */
export const minutesFromNoon = (iso: string, tz: string, pivot = 720) => {
  if (localClock?.tz !== tz) {
    localClock = { tz, fmt: new Intl.DateTimeFormat('en-GB', { hourCycle: 'h23', hour: '2-digit', minute: '2-digit', timeZone: tz }) };
  }
  const parts = localClock.fmt.formatToParts(new Date(iso));
  const h = Number(parts.find(p => p.type === 'hour')?.value);
  const m = Number(parts.find(p => p.type === 'minute')?.value);
  return (((h * 60 + m - pivot) % 1440) + 1440) % 1440;
};
/** "23:40" for a minutes-after-pivot value. */
export const clockFromNoon = (min: number, pivot = 720) => {
  const t = ((Math.round(min + pivot) % 1440) + 1440) % 1440;
  const locale = intlLocale();
  if (displayClock?.locale !== locale) {
    displayClock = { locale, fmt: new Intl.DateTimeFormat(locale, { hour: 'numeric', minute: '2-digit', timeZone: 'UTC' }) };
  }
  return displayClock.fmt.format(Date.UTC(2000, 0, 1, Math.floor(t / 60), t % 60));
};
/**
 * The time of day opposite the usual middle of the night's sleep (a circular mean), rounded to the
 * hour: 15:00 for 23:00–07:00, 18:00 for 01:00–11:00. Measured from there, bedtime to waking never
 * wraps around, so averages and the chart work for late sleepers and night shifts as well.
 */
export function sleepPivot(list: Night[], tz: string): number {
  if (!list.length) return 720;
  const mid = clockMean(list.map((n) => minutesFromNoon(n.start, tz, 0) + (Date.parse(n.end) - Date.parse(n.start)) / 120000));
  if (mid == null) return 720;
  return Math.round(((mid + 720) % 1440) / 60) * 60 % 1440;
}

export interface SleepStats { /** What avgBed and avgWake are measured from (minutes of the day); see [sleepPivot]. */ pivot: number; nights: number; avgAsleepMin: number; avgBed: number | null; avgWake: number | null; bedSpreadMin: number | null; stagedNights: number; avgStage: Partial<Record<StageKey, number>> }

/** The average of clock times (minutes of the day) on a 24-hour circle, so 23:00 and 01:00 average to midnight. */
export function clockMean(mins: number[]): number | null {
  let x = 0, y = 0;
  for (const m of mins) { const a = (m / 1440) * 2 * Math.PI; x += Math.cos(a); y += Math.sin(a); }
  if (!mins.length || Math.hypot(x, y) < 1e-6 * mins.length) return null;
  return ((Math.atan2(y, x) / (2 * Math.PI)) * 1440 + 1440) % 1440;
}
/** The shortest way round the clock from [b] to [a], in minutes (-720 to 720). */
const clockDiff = (a: number, b: number) => ((((a - b) % 1440) + 2160) % 1440) - 720;

export function sleepStats(list: Night[], tz: string): SleepStats | null {
  if (!list.length) return null;
  const mean = (xs: number[]) => xs.reduce((a, b) => a + b, 0) / xs.length;
  const pivot = sleepPivot(list, tz);
  // Averaged round the clock (minutes of the day), then given after the pivot like the chart.
  const beds = list.map((n) => minutesFromNoon(n.start, tz, 0));
  const bedMean = clockMean(beds);
  const wakeMean = clockMean(list.map((n) => minutesFromNoon(n.end, tz, 0)));
  const fromPivot = (m: number | null) => (m == null ? null : (((m - pivot) % 1440) + 1440) % 1440);
  const staged = list.filter((n) => Object.keys(n.minutes).length);
  const avgStage: Partial<Record<StageKey, number>> = {};
  for (const r of STAGE_ROWS) { const v = staged.map((n) => n.minutes[r.key] ?? 0); if (v.some((x) => x > 0)) avgStage[r.key] = mean(v); }
  return {
    pivot, nights: list.length, avgAsleepMin: mean(list.map((n) => n.asleepMin)), avgBed: fromPivot(bedMean), avgWake: fromPivot(wakeMean),
    bedSpreadMin: list.length > 1 && bedMean != null ? Math.sqrt(mean(beds.map((b) => clockDiff(b, bedMean) ** 2))) : null,
    stagedNights: staged.length, avgStage,
  };
}

/**
 * A night's sleep score, 0–100, from parts anyone can check:
 * - duration (50): full marks for 7–9 h asleep, nothing at 4 h or less, a little off past 9 h;
 * - regularity (20): bedtime within 30 min of the usual one (the median of the 7 nights before),
 *   nothing at 2 h or more off; needs 3 earlier nights;
 * - deep and REM (20): their share of time asleep, full marks at 40 %, nothing at 15 % or less;
 * - awake (10): time awake in bed, full marks at 5 % or less, nothing at 20 %.
 * Parts the device didn't send (stages) or that can't be worked out yet are left out and the rest
 * scaled to 100, so a watch without stages still gets a fair score.
 */
export interface ScorePart { key: 'duration' | 'regularity' | 'restorative' | 'awake'; label: string; points: number; max: number; detail: string }
export interface SleepScore { score: number; parts: ScorePart[]; missing: string[] }

const clamp01 = (x: number) => Math.min(1, Math.max(0, x));
const ramp = (v: number, zeroAt: number, fullAt: number) => clamp01((v - zeroAt) / (fullAt - zeroAt));
export const scoreLabel = (s: number) => t(s >= 85 ? 'sleep.rating.great' : s >= 70 ? 'sleep.rating.good' : s >= 50 ? 'sleep.rating.fair' : 'sleep.rating.poor');

/** [earlierBeds]: bedtimes of the nights before, in minutes after [pivot] (see [sleepPivot]). */
export function sleepScore(n: Night, earlierBeds: number[], tz: string, pivot = 720): SleepScore {
  const parts: ScorePart[] = [];
  const missing: string[] = [];
  const h = n.asleepMin / 60;
  const roundedMin = Math.round(n.asleepMin);
  const dur = h > 9 ? Math.max(0.7, 1 - (h - 9) * 0.15) : ramp(h, 4, 7);
  parts.push({ key: 'duration', label: t('sleep.part.duration'), points: 50 * dur, max: 50, detail: t('sleep.detail.duration', { h: Math.floor(roundedMin / 60), m: roundedMin % 60 }) });

  if (earlierBeds.length >= 3) {
    const sorted = [...earlierBeds].sort((a, b) => a - b);
    const usual = sorted[Math.floor(sorted.length / 2)];
    const bed = minutesFromNoon(n.start, tz, pivot);
    const off = Math.abs(bed - usual);
    parts.push({ key: 'regularity', label: t('sleep.part.regularity'), points: 20 * ramp(-off, -120, -30), max: 20,
      detail: off <= 5 ? t('sleep.detail.usualBed') : t(bed > usual ? 'sleep.detail.later' : 'sleep.detail.earlier', { min: Math.round(off), usual: clockFromNoon(usual, pivot) }) });
  } else missing.push(t('sleep.missing.regularity'));

  const deepRem = (n.minutes.deep ?? 0) + (n.minutes.rem ?? 0);
  if (n.minutes.deep != null || n.minutes.rem != null) {
    const share = n.asleepMin ? deepRem / n.asleepMin : 0;
    parts.push({ key: 'restorative', label: t('sleep.part.restorative'), points: 20 * ramp(share, 0.15, 0.4), max: 20, detail: t('sleep.detail.restorative', { pct: Math.round(share * 100) }) });
  } else missing.push(t('sleep.missing.restorative'));

  if (Object.keys(n.minutes).length) {
    const share = n.inBedMin ? (n.minutes.awake ?? 0) / n.inBedMin : 0;
    parts.push({ key: 'awake', label: t('sleep.part.awake'), points: 10 * ramp(-share, -0.2, -0.05), max: 10, detail: t('sleep.detail.awake', { min: Math.round(n.minutes.awake ?? 0), pct: Math.round(share * 100) }) });
  } else missing.push(t('sleep.missing.awake'));

  const max = parts.reduce((a, p) => a + p.max, 0);
  return { score: Math.round((parts.reduce((a, p) => a + p.points, 0) / max) * 100), parts, missing };
}

/** Scores for each night, each judged against the nights before it in [all] (oldest first). */
export function scoreNights(all: Night[], tz: string): Map<string, SleepScore> {
  const out = new Map<string, SleepScore>();
  const pivot = sleepPivot(all, tz);
  const beds = all.map(n => minutesFromNoon(n.start, tz, pivot));
  let first = 0;
  all.forEach((n, i) => {
    const week = addDays(n.date, -7);
    while (first < i && all[first].date < week) first++;
    out.set(n.date, sleepScore(n, beds.slice(first, i), tz, pivot));
  });
  return out;
}
