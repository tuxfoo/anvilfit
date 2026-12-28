// SPDX-License-Identifier: AGPL-3.0-or-later
import type { BreakdownStep, UserSettings } from './types';
import { tzOffsetMs } from './chart';
import { intlLocale, t, tx } from './i18n.svelte';

export type Units = UserSettings['units'];

export const KG_PER_LB = 0.45359237;

export const num = (v: number | null | undefined, digits = 0) =>
  v == null ? '—' : v.toLocaleString(intlLocale(), { maximumFractionDigits: digits, minimumFractionDigits: digits });

export const weight = (kg: number | null | undefined, units: Units) =>
  kg == null ? '—' : units === 'IMPERIAL' ? t('units.lb', { v: num(kg / KG_PER_LB, 1) }) : t('units.kg', { v: num(kg, 1) });

export const inputNumber = (v: number, digits = 20) =>
  v.toLocaleString(intlLocale(), { useGrouping: false, maximumFractionDigits: digits });

/** Text fields can contain local digits and a local decimal separator, unlike number inputs. */
export function normalizeNumber(text: string): string {
  const fmt = new Intl.NumberFormat(intlLocale(), { useGrouping: false });
  const decimal = fmt.formatToParts(1.1).find((p) => p.type === 'decimal')?.value ?? '.';
  const digits = Array.from(fmt.format(9_876_543_210)).reverse();
  return Array.from(text, (c) => {
    if (c === decimal) return '.';
    const i = digits.indexOf(c);
    return i < 0 ? c : String(i);
  }).join('');
}

export function elapsed(seconds: number, hours = true, digits = 0): string {
  const locale = intlLocale();
  const scale = 10 ** digits;
  const ticks = Math.round(seconds * scale);
  const minutes = Math.floor(ticks / (60 * scale));
  const h = hours ? Math.floor(minutes / 60) : 0;
  const part = (v: number, width: number, decimals = 0) => v.toLocaleString(locale, {
    useGrouping: false, minimumIntegerDigits: width, minimumFractionDigits: decimals, maximumFractionDigits: decimals,
  });
  const m = part(h ? minutes % 60 : minutes, h ? 2 : 1);
  const s = part(ticks % (60 * scale) / scale, 2, digits);
  return h ? `${part(h, 1)}:${m}:${s}` : `${m}:${s}`;
}

export const calendarDate = (day: string) =>
  new Date(`${day}T12:00:00Z`).toLocaleDateString(intlLocale(), { timeZone: 'UTC' });

export const distanceUnit = (units: Units) => t(units === 'IMPERIAL' ? 'units.symbol.mi' : 'units.symbol.km');
export const weightUnit = (units: Units) => t(units === 'IMPERIAL' ? 'units.symbol.lb' : 'units.symbol.kg');
export const toKg = (v: number, units: Units) => (units === 'IMPERIAL' ? v * KG_PER_LB : v);
export const fromKg = (kg: number, units: Units) => (units === 'IMPERIAL' ? kg / KG_PER_LB : kg);
/** The change between two weights as shown (one decimal, in the user's units), so "86.1 → 85.9" reads −0.2, not −0.3. */
export const weightChange = (startKg: number, endKg: number, units: Units) => {
  const r1 = (x: number) => Math.round(x * 10) / 10;
  return r1(r1(fromKg(endKg, units)) - r1(fromKg(startKg, units))) + 0; // + 0 turns −0 into 0
};

export const distance = (m: number | null | undefined, units: Units) =>
  m == null ? '—' : units === 'IMPERIAL' ? t('units.mi', { v: num(m / 1609.344, 2) }) : t('units.km', { v: num(m / 1000, 2) });

export const duration = (minutes: number) => {
  const total = Math.round(minutes);
  const h = Math.floor(total / 60);
  const m = total % 60;
  return h ? t('time.hoursMinutes', { h, m }) : t('time.minutes', { m });
};

export const time = (iso: string, tz: string) =>
  new Date(iso).toLocaleTimeString(intlLocale(), { hour: 'numeric', minute: '2-digit', timeZone: tz });

export const dateTime = (iso: string, tz: string) =>
  new Date(iso).toLocaleString(intlLocale(), { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit', timeZone: tz });

export const longDate = (isoDate: string) =>
  new Date(`${isoDate}T12:00:00Z`).toLocaleDateString(intlLocale(), { weekday: 'long', month: 'long', day: 'numeric', timeZone: 'UTC' });

/** Today's date (YYYY-MM-DD) in a time zone. */
export const todayIn = (tz: string) => new Intl.DateTimeFormat('en-CA', { timeZone: tz }).format(new Date());

export const addDays = (isoDate: string, days: number) => {
  const d = new Date(`${isoDate}T12:00:00Z`);
  d.setUTCDate(d.getUTCDate() + days);
  return d.toISOString().slice(0, 10);
};

/**
 * <input type="datetime-local"> values are wall-clock times in the ACCOUNT's time zone (not the
 * browser's), so the dashboard agrees with itself when the browser is somewhere else.
 */
export function zonedToIso(local: string, tz: string): string {
  const [d, t = '00:00'] = local.split('T');
  const [y, mo, da] = d.split('-').map(Number);
  const [h, mi] = t.split(':').map(Number);
  const wall = Date.UTC(y, mo - 1, da, h, mi);
  // Two passes settle the offset across DST transitions.
  let at = wall - tzOffsetMs(tz, wall);
  at = wall - tzOffsetMs(tz, at);
  return new Date(at).toISOString();
}

/** An instant as a datetime-local value in the account's time zone. */
export const isoToZoned = (iso: string | number | Date, tz: string) => {
  const at = new Date(iso).getTime();
  return new Date(at + tzOffsetMs(tz, at)).toISOString().slice(0, 16);
};

export const nowZoned = (tz: string) => isoToZoned(Date.now(), tz);

const EXERCISES = ['RUNNING', 'WALKING', 'HIKING', 'BIKING', 'STRENGTH_TRAINING', 'HIIT', 'YOGA', 'PILATES', 'GROUP_FITNESS', 'SWIMMING', 'ROWING', 'ELLIPTICAL', 'OTHER'] as const;
export const exerciseLabel = (type: string) =>
  (EXERCISES as readonly string[]).includes(type) ? t(`exercise.${type as (typeof EXERCISES)[number]}`) : type;

/**
 * A workout's own title worth showing beside its type, or '' (same rule as core's WorkoutTitle):
 * apps that name each workout after its start ("20261206-1054") only repeat the time shown next to it.
 */
export function workoutTitle(title: string | null | undefined, type?: string): string {
  const s = (title ?? '').trim();
  if (!s) return '';
  if (/^[\d\s\-_:./T,]+$/.test(s) && (s.match(/\d/g)?.length ?? 0) >= 6) return '';
  if (type && s.toLowerCase() === exerciseLabel(type).trim().toLowerCase()) return '';
  return s;
}

/** Common Health Connect apps by package (prefix), for showing where an entry came from. */
const APPS: [string, string][] = [
  ['de.dennisguse.opentracks', 'OpenTracks'], ['nodomain.freeyourgadget.gadgetbridge', 'Gadgetbridge'],
  ['com.google.android.apps.fitness', 'Google Fit'], ['com.google.android.apps.healthdata', 'Health Connect'],
  ['com.sec.android.app.shealth', 'Samsung Health'], ['com.samsung.android.wear.shealth', 'Samsung Health'], ['com.fitbit.FitbitMobile', 'Fitbit'],
  ['com.garmin.android.apps.connectmobile', 'Garmin Connect'], ['com.ouraring.oura', 'Oura'], ['com.withings.wiscale2', 'Withings'],
  ['com.strava', 'Strava'], ['fi.polar.polarflow', 'Polar Flow'], ['com.huawei.health', 'Huawei Health'], ['com.mi.health', 'Mi Fitness'],
  ['com.xiaomi.wearable', 'Mi Fitness'], ['com.zepp', 'Zepp'], ['com.myfitnesspal.android', 'MyFitnessPal'], ['com.whoop.android', 'WHOOP'],
  ['com.suunto', 'Suunto'], ['com.coros', 'COROS'], ['com.urbandroid.sleep', 'Sleep as Android'], ['com.health.openscale', 'openScale'],
  // The demo server's made-up apps (FakeDataGenerator).
  ['example.fake.runner', 'Demo run tracker'], ['example.fake.watch', 'Demo watch'], ['example.fake.scale', 'Demo scale'], ['example.fake.food', 'Demo food diary'], ['example.fake.drinks', 'Demo water tracker'], ['example.fake.classes', 'Demo gym classes'], ['example.fake.phone', 'Demo phone'],
];
/** Friendly name for a data origin (HC package name); an unknown app keeps its package name. */
export const originLabel = (origin: string) =>
  origin === 'app.anvilfit.android' || origin.startsWith('app.anvilfit.android.') ? t('origin.phone')
    : origin === 'anvilfit' ? 'AnvilFit' : origin.startsWith('import:') ? t('origin.file', { type: origin.slice(7).toUpperCase() })
    : APPS.find(([p]) => origin === p || origin.startsWith(`${p}.`))?.[1] ?? origin;

/** "just now", "5 min ago", "3 h ago", "yesterday", or a date. */
export function relativeTime(iso: string): string {
  const s = (Date.now() - Date.parse(iso)) / 1000;
  if (s < 60) return t('time.justNow');
  if (s < 3600) return t('time.minutesAgo', { n: Math.floor(s / 60) });
  if (s < 86_400) return t('time.hoursAgo', { n: Math.floor(s / 3600) });
  if (s < 2 * 86_400) return t('time.yesterday');
  return new Date(iso).toLocaleDateString(intlLocale(), { day: 'numeric', month: 'short' });
}

/** A calorie-target step in the reader's language (the server's English when it has no id). */
/** [estimated]: the TDEE is still the activity-level guess, not yet learned from food and weigh-ins. */
export function stepLabel(s: BreakdownStep, estimated = false): string {
  const p = s.params ?? {};
  const values: Record<string, string> = { ...p };
  if (s.key === 'goal') values.change = new Intl.NumberFormat(intlLocale(), { signDisplay: 'always', minimumFractionDigits: 2, maximumFractionDigits: 2 }).format(Number(p.kg));
  if (s.key === 'floor') values.floor = tx(`energy.floorKind.${p.floor}`, p.floor ?? '');
  if (s.key === 'sedentary') values.factor = new Intl.NumberFormat(intlLocale()).format(Number(p.factor));
  if (s.key === 'adaptive_tdee' && estimated) return tx('energy.step.estimated_tdee', 'Estimated TDEE (activity level)', values);
  return s.key ? tx(`energy.step.${s.key}`, s.label, values) : s.label;
}
