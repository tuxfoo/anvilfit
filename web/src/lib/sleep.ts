// SPDX-License-Identifier: AGPL-3.0-or-later
// Sleep stages as Health Connect (and others) send them, turned into rows for the hypnogram and totals.

export type StageKey = 'awake' | 'rem' | 'light' | 'asleep' | 'deep';

/** Top to bottom on the chart: awake at the top, deepest sleep at the bottom. */
export const STAGE_ROWS: { key: StageKey; label: string }[] = [
  { key: 'awake', label: 'Awake' }, { key: 'rem', label: 'REM' }, { key: 'light', label: 'Light' },
  { key: 'asleep', label: 'Asleep' }, { key: 'deep', label: 'Deep' },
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
  for (const st of raw) {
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
