// SPDX-License-Identifier: AGPL-3.0-or-later
// Vital signs from the phone (Health Connect): what each type is called and how it's shown.

import type { UserSettings } from './types';

type Units = UserSettings['units'];

export type VitalType = 'HRV_RMSSD' | 'BLOOD_PRESSURE' | 'BLOOD_GLUCOSE' | 'OXYGEN_SATURATION' | 'RESPIRATORY_RATE'
  | 'BODY_TEMPERATURE' | 'BASAL_BODY_TEMPERATURE' | 'SKIN_TEMPERATURE_DELTA' | 'VO2_MAX';
export interface VitalPayload { type: VitalType; value: number; value2?: number | null; details?: Record<string, string>; note?: string | null }

const MGDL_PER_MMOL = 18.016;
const isTemp = (t: VitalType) => t === 'BODY_TEMPERATURE' || t === 'BASAL_BODY_TEMPERATURE';

export interface VitalInfo { type: VitalType; label: string; about: string }
/** In the order the page shows them. */
export const VITALS: VitalInfo[] = [
  { type: 'HRV_RMSSD', label: 'Heart-rate variability', about: 'RMSSD, usually measured at night or on waking. It varies a lot from person to person: compare with your own usual level.' },
  { type: 'VO2_MAX', label: 'VO₂ max', about: 'Aerobic fitness: the most oxygen your body can use, per kilogram. Watches estimate it from runs and heart rate.' },
  { type: 'BLOOD_PRESSURE', label: 'Blood pressure', about: 'Systolic over diastolic.' },
  { type: 'BLOOD_GLUCOSE', label: 'Blood glucose', about: 'From a meter or a continuous monitor.' },
  { type: 'OXYGEN_SATURATION', label: 'Blood oxygen', about: 'SpO₂, often measured overnight by a watch.' },
  { type: 'RESPIRATORY_RATE', label: 'Breathing rate', about: 'Breaths a minute, usually while asleep.' },
  { type: 'BODY_TEMPERATURE', label: 'Body temperature', about: '' },
  { type: 'BASAL_BODY_TEMPERATURE', label: 'Basal body temperature', about: 'Taken on waking, before getting up.' },
  { type: 'SKIN_TEMPERATURE_DELTA', label: 'Skin temperature', about: 'Change from your usual (baseline) skin temperature, from a watch or ring.' },
];
export const infoOf = (t: VitalType) => VITALS.find((v) => v.type === t)!;

/** Unit shown for a type, given the person's unit setting. */
export function unitOf(t: VitalType, units: Units): string {
  switch (t) {
    case 'HRV_RMSSD': return 'ms';
    case 'BLOOD_PRESSURE': return 'mmHg';
    case 'BLOOD_GLUCOSE': return units === 'IMPERIAL' ? 'mg/dL' : 'mmol/L';
    case 'OXYGEN_SATURATION': return '%';
    case 'RESPIRATORY_RATE': return '/min';
    case 'VO2_MAX': return 'mL/kg/min';
    default: return units === 'IMPERIAL' ? '°F' : '°C';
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
  const f = (v: number) => convert(p.type, v, units).toFixed(d);
  const sign = p.type === 'SKIN_TEMPERATURE_DELTA' && p.value > 0 ? '+' : '';
  const main = p.type === 'BLOOD_PRESSURE' && p.value2 != null ? `${f(p.value)}/${f(p.value2)}` : `${sign}${f(p.value)}`;
  return withUnit ? `${main} ${unitOf(p.type, units)}` : main;
}

const DETAIL_WORDS: Record<string, string> = {
  FASTING: 'fasting', BEFORE_MEAL: 'before a meal', AFTER_MEAL: 'after a meal', GENERAL: '',
  SITTING: 'sitting', STANDING: 'standing', LYING: 'lying down', RECLINING: 'reclining',
  LEFT_UPPER_ARM: 'left arm', RIGHT_UPPER_ARM: 'right arm', LEFT_WRIST: 'left wrist', RIGHT_WRIST: 'right wrist',
  CAPILLARY_BLOOD: 'finger prick', INTERSTITIAL_FLUID: 'sensor', ARMPIT: 'armpit', MOUTH: 'mouth', EAR: 'ear', FOREHEAD: 'forehead', WRIST: 'wrist', FINGER: 'finger',
  HEART_RATE_RATIO: 'estimated from heart rate', METABOLIC_CART: 'lab test', COOPER_TEST: 'Cooper test',
  MULTISTAGE_FITNESS_TEST: 'beep test', ROCKPORT_FITNESS_TEST: 'Rockport walk test',
};
/** "fasting · finger prick" from a reading's details. */
export const detailText = (p: VitalPayload) =>
  Object.entries(p.details ?? {}).filter(([k]) => k !== 'baseline').map(([, v]) => DETAIL_WORDS[v] ?? v.toLowerCase().replaceAll('_', ' ')).filter(Boolean).join(' · ');
