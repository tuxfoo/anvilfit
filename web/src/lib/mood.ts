// SPDX-License-Identifier: AGPL-3.0-or-later
// Mood check-ins: how someone feels, 1 (awful) to 5 (great), with energy, stress and symptoms.

import en from '../i18n/en.json';
import { t } from './i18n.svelte';

export interface MoodPayload { mood: number; energy?: number | null; stress?: number | null; symptoms?: string[]; note?: string | null }

const mood = (v: 1 | 2 | 3 | 4 | 5, face: string) => ({ v, face, get label() { return t(`mood.level.${v}`); } });
export const MOODS = [mood(1, '😣'), mood(2, '🙁'), mood(3, '😐'), mood(4, '🙂'), mood(5, '😄')] as const;
export const moodOf = (v: number) => MOODS.find((m) => m.v === v) ?? MOODS[2];

/** Energy and stress, 1–5, in words. */
export const levels = () => [t('mood.scale.1'), t('mood.scale.2'), t('mood.scale.3'), t('mood.scale.4'), t('mood.scale.5')];

/** Common ones to tap; people can add their own words too. */
const SYMPTOM_KEYS = ['tired', 'headache', 'sore', 'stiff', 'bloated', 'cramps', 'nauseous', 'poorSleep', 'anxious', 'lowMotivation', 'cold', 'injury'] as const;
export const symptoms = () => SYMPTOM_KEYS.map((k) => t(`mood.symptom.${k}`));

/**
 * A stored symptom as the reader should see it. Check-ins keep the words that were tapped, in the language
 * of whoever tapped them; the common ones in English are shown in the reader's language, the rest as written.
 */
export function symptomLabel(s: string): string {
  const k = SYMPTOM_KEYS.find((x) => en.mood.symptom[x].toLowerCase() === s.trim().toLowerCase());
  return k ? t(`mood.symptom.${k}`) : s.trim();
}
/** What to store for a symptom chosen in the reader's language: the common ones in English, so every reader can translate them. */
export function symptomStored(label: string): string {
  const k = SYMPTOM_KEYS.find((x) => t(`mood.symptom.${x}`).toLowerCase() === label.trim().toLowerCase());
  return k ? en.mood.symptom[k] : label.trim();
}

export interface MoodDay { date: string; avg: number; count: number; records: { id: string; startTime: string; payload: MoodPayload }[] }

/** Check-ins grouped by local day, oldest first. */
export function moodDays(records: { id: string; startTime: string; payload: unknown }[], tz: string): MoodDay[] {
  const fmt = new Intl.DateTimeFormat('en-CA', { timeZone: tz });
  const by = new Map<string, MoodDay>();
  for (const r of [...records].sort((a, b) => a.startTime.localeCompare(b.startTime))) {
    const p = r.payload as MoodPayload;
    if (!(p?.mood >= 1 && p.mood <= 5)) continue;
    const d = fmt.format(new Date(r.startTime));
    const day = by.get(d) ?? { date: d, avg: 0, count: 0, records: [] };
    day.records.push({ id: r.id, startTime: r.startTime, payload: p });
    day.count++;
    day.avg = day.records.reduce((a, x) => a + x.payload.mood, 0) / day.count;
    by.set(d, day);
  }
  return [...by.values()].sort((a, b) => a.date.localeCompare(b.date));
}

const mean = (xs: number[]) => (xs.length ? xs.reduce((a, b) => a + b, 0) / xs.length : null);

export interface MoodStats { avgMood: number | null; avgEnergy: number | null; avgStress: number | null; checkIns: number; days: number; symptoms: { name: string; count: number }[] }

export function moodStats(days: MoodDay[]): MoodStats {
  const all = days.flatMap((d) => d.records.map((r) => r.payload));
  const counts = new Map<string, { name: string; count: number }>();
  for (const p of all) for (const s of p.symptoms ?? []) {
    const name = symptomLabel(s);
    const k = name.toLowerCase();
    if (!k) continue;
    const c = counts.get(k) ?? { name, count: 0 };
    c.count++; counts.set(k, c);
  }
  return {
    // Each day weighs the same, however many times someone checked in.
    avgMood: mean(days.map((d) => d.avg)),
    avgEnergy: mean(all.flatMap((p) => (p.energy ? [p.energy] : []))),
    avgStress: mean(all.flatMap((p) => (p.stress ? [p.stress] : []))),
    checkIns: all.length, days: days.length,
    symptoms: [...counts.values()].sort((a, b) => b.count - a.count || a.name.localeCompare(b.name)),
  };
}

export interface Comparison { label: string; avg: number; days: number }

/**
 * Average daily mood in each group of days, keeping groups with at least [min] days. Null unless two
 * or more groups qualify: one group alone compares nothing.
 */
export function compare(days: MoodDay[], groupOf: (date: string) => string | null, order: string[], min = 2): Comparison[] | null {
  const groups = new Map<string, number[]>();
  for (const d of days) {
    const g = groupOf(d.date);
    if (g != null) groups.set(g, [...(groups.get(g) ?? []), d.avg]);
  }
  const out = order.flatMap((label) => {
    const xs = groups.get(label) ?? [];
    return xs.length >= min ? [{ label, avg: mean(xs)!, days: xs.length }] : [];
  });
  return out.length >= 2 ? out : null;
}

/** Hours asleep the night before (the night you woke from), as a group label. */
export function sleepGroup(asleepMin: number): string {
  const h = asleepMin / 60;
  return h < 6 ? t('mood.sleep.lt6') : h < 7 ? t('mood.sleep.6to7') : h < 8 ? t('mood.sleep.7to8') : t('mood.sleep.ge8');
}
export const sleepGroups = () => [t('mood.sleep.lt6'), t('mood.sleep.6to7'), t('mood.sleep.7to8'), t('mood.sleep.ge8')];
