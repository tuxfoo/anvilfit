// SPDX-License-Identifier: AGPL-3.0-or-later
// Vital signs from the phone (Health Connect): what each type is called and how it's shown.

import { num } from './format';
import type { SyncRecord, UserSettings } from './types';
import { t, tx } from './i18n.svelte';

type Units = UserSettings['units'];

export type VitalType = 'HRV_RMSSD' | 'BLOOD_PRESSURE' | 'BLOOD_GLUCOSE' | 'OXYGEN_SATURATION' | 'RESPIRATORY_RATE'
  | 'BODY_TEMPERATURE' | 'BASAL_BODY_TEMPERATURE' | 'SKIN_TEMPERATURE_DELTA' | 'VO2_MAX';
export interface VitalPayload { type: VitalType; value: number; value2?: number | null; details?: Record<string, string>; note?: string | null }

const MGDL_PER_MMOL = 18.016;
const isTemp = (t: VitalType) => t === 'BODY_TEMPERATURE' || t === 'BASAL_BODY_TEMPERATURE';

export interface VitalInfo { type: VitalType; label: string; about: string }
/** In the order the page shows them. */
export const VITALS: VitalInfo[] = [
  ...(['HRV_RMSSD', 'VO2_MAX', 'BLOOD_PRESSURE', 'BLOOD_GLUCOSE', 'OXYGEN_SATURATION', 'RESPIRATORY_RATE', 'BODY_TEMPERATURE', 'BASAL_BODY_TEMPERATURE', 'SKIN_TEMPERATURE_DELTA'] as const)
    .map((type) => ({
      type,
      get label() { return t(`vitals.type.${type}`); },
      get about() { return tx(`vitals.about.${type}`, ''); },
    })),
];
export const infoOf = (t: VitalType) => VITALS.find((v) => v.type === t)!;

/** Unit shown for a type, given the person's unit setting. */
export function unitOf(type: VitalType, units: Units): string {
  switch (type) {
    case 'HRV_RMSSD': return t('units.symbol.ms');
    case 'BLOOD_PRESSURE': return t('units.symbol.mmHg');
    case 'BLOOD_GLUCOSE': return units === 'IMPERIAL' ? t('units.symbol.mgdl') : t('units.symbol.mmol');
    case 'OXYGEN_SATURATION': return '%';
    case 'RESPIRATORY_RATE': return t('units.symbol.perMinute');
    case 'VO2_MAX': return t('units.symbol.vo2');
    default: return units === 'IMPERIAL' ? t('units.symbol.fahrenheit') : t('units.symbol.celsius');
  }
}

/** A stored value (SI) in the person's units. */
export function convert(t: VitalType, v: number, units: Units): number {
  if (units !== 'IMPERIAL') return v;
  if (t === 'BLOOD_GLUCOSE') return v * MGDL_PER_MMOL;
  if (isTemp(t)) return v * 9 / 5 + 32;
  if (t === 'SKIN_TEMPERATURE_DELTA') return v * 9 / 5; // a difference, not a temperature
  return v;
}

export function digits(t: VitalType, units: Units): number {
  if (t === 'BLOOD_GLUCOSE') return units === 'IMPERIAL' ? 0 : 1;
  if (isTemp(t) || t === 'SKIN_TEMPERATURE_DELTA' || t === 'RESPIRATORY_RATE' || t === 'VO2_MAX') return 1;
  return 0;
}

/** "122/79 mmHg", "5.4 mmol/L", "+0.3 °C". */
export function format(p: VitalPayload, units: Units, withUnit = true): string {
  const d = digits(p.type, units);
  const f = (v: number) => num(convert(p.type, v, units), d);
  const sign = p.type === 'SKIN_TEMPERATURE_DELTA' && p.value > 0 ? '+' : '';
  const main = p.type === 'BLOOD_PRESSURE' && p.value2 != null ? `${f(p.value)}/${f(p.value2)}` : `${sign}${f(p.value)}`;
  return withUnit ? t('units.value', { value: main, unit: unitOf(p.type, units) }) : main;
}

const detailWord = (v: string) => (v === 'GENERAL' ? '' : tx(`vitals.detail.${v}`, v.toLowerCase().replaceAll('_', ' ')));
/** "fasting · finger prick" from a reading's details. */
export const detailText = (p: VitalPayload) =>
  Object.entries(p.details ?? {}).filter(([k]) => k !== 'baseline').map(([, v]) => detailWord(v)).filter(Boolean).join(' · ');

/** Append into private buckets so a long series doesn't copy every previous reading. */
export function groupVitals(records: SyncRecord[]) {
  const groups = new Map<VitalType, SyncRecord[]>();
  for (const r of records) {
    const type = r.payload.type as VitalType;
    const list = groups.get(type);
    if (list) list.push(r);
    else groups.set(type, [r]);
  }
  for (const list of groups.values()) list.sort((a, b) => a.startTime.localeCompare(b.startTime));
  return groups;
}

export function vitalPoints(list: SyncRecord[], units: Units) {
  return list.map(r => {
    const p = r.payload as unknown as VitalPayload;
    return { t: Date.parse(r.startTime), v: convert(p.type, p.value, units),
      v2: p.value2 != null ? convert(p.type, p.value2, units) : null };
  });
}
