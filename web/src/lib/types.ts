// SPDX-License-Identifier: AGPL-3.0-or-later
// Mirrors the server's JSON (core/.../sync, server/.../dashboard).

export interface Provenance { origin: string; hcRecordId?: string | null; clientRecordId?: string | null }

export interface SyncRecord {
  id: string; kind: string; provenance: Provenance; startTime: string; endTime?: string | null;
  payload: Record<string, unknown>; deleted: boolean; version: number; seq: number; updatedAt: string; updatedBy: string;
  /** Another app made it, and the user changed it in AnvilFit. */
  userEdited?: boolean;
}

export interface SyncChange {
  id: string; kind: string; provenance: Provenance; startTime: string; endTime?: string | null;
  payload: Record<string, unknown>; deleted?: boolean; baseVersion?: number | null;
}

export interface PushResponse {
  accepted: SyncRecord[]; rejected: { id: string; reason: string }[]; staleBase: string[]; unchanged: string[];
}

export type Sex = 'MALE' | 'FEMALE';
export type ActivityMode = { type: 'adaptive' } | { type: 'dynamic' } | { type: 'earn_back'; percent: number };
export type SafetyFloor = { type: 'standard' } | { type: 'custom'; kcal: number } | { type: 'disabled' };

export interface UserSettings {
  profile: { sex: Sex; birthDate: string; heightCm: number; measuredBmr?: number | null } | null;
  goals: { weeklyChangeKg: number; activityMode: ActivityMode; floor: SafetyFloor; kcalPerKg: number };
  activityFactor: number;
  timeZone: string;
  maxHrOverride: number | null;
  zoneMethod: 'PERCENT_MAX_HR' | 'HEART_RATE_RESERVE';
  units: 'METRIC' | 'IMPERIAL';
  goalWeightKg: number | null;
  macros: MacroSettings;
  water: WaterGoal;
  fasting?: FastingGoal;
  /** Coaches assigned to me may see my progress photos (they always see the ones they took). */
  shareProgressPhotos: boolean;
  shareRoutes?: boolean;
  routePrivacyM?: number;
  mutedMemberKinds?: string[];
  hiddenFromCoaches?: string[];
  pushOff?: string[];
  /** BCP 47 language tag; null/absent follows the browser. */
  language?: string | null;
  /** Notifications by email (to a confirmed address, if the server sends email). */
  email?: { mode: 'off' | 'instant' | 'daily'; off: string[] };
  /** What I can train with. */
  equipment?: OwnedEquipment[];
}

/** Weighted things list separate weights or a range (kg). */
export interface OwnedEquipment {
  kind: string; name?: string | null; weightsKg?: number[]; minKg?: number | null; maxKg?: number | null; stepKg?: number | null;
}

export interface FastingGoal { enabled: boolean; goalHours: number }
export interface WaterGoal { enabled: boolean; mode: 'FIXED' | 'BY_WEIGHT'; fixedMl: number; mlPerKg: number }

export interface MacroSettings {
  enabled: boolean; proteinPct: number; carbsPct: number; fatPct: number; proteinGPerKg: number | null;
  /** Daily amounts to reach / stay under, keyed by nutrient key. */
  goals: Record<string, number>; limits: Record<string, number>;
}
export interface MacroTargets {
  proteinG: number; carbsG: number; fatG: number;
  proteinBasis: 'PERCENT' | 'PER_KG' | 'PERCENT_NO_WEIGHT';
  goals: Record<string, number>; limits: Record<string, number>;
}

export type NutrientGroup = 'MACROS' | 'FATS' | 'MINERALS' | 'VITAMINS' | 'OTHER';
export interface Nutrient { key: string; label: string; unit: string; group: NutrientGroup; hcField: string | null }

export interface BreakdownStep { label: string; kcal: number; key?: string; params?: Record<string, string> }
export interface CalorieTarget { targetKcal: number; steps: BreakdownStep[]; floorApplied: string | null }
export interface TdeeEstimate { date: string; kcal: number; rawKcal: number | null; source: 'ADAPTIVE' | 'FALLBACK'; completeDaysInWindow: number }

export interface SessionSummary {
  id: string; type: string; title: string | null; start: string; end: string; durationMin: number;
  activeKcal: number | null; totalKcal: number | null; distanceM: number | null; elevationGainM: number | null;
  steps: number; avgHr: number | null; maxHr: number | null; hasRoute: boolean; origin: string; readOnly: boolean;
}

export interface DaySummary {
  date: string; timeZone: string; profileComplete: boolean;
  energy: {
    bmr: number; bmrMethod: string; tdee: TdeeEstimate; target: CalorieTarget;
    intakeKcal: number; remainingKcal: number; activeKcal: number; expenditureKcal: number;
    macroTargets: MacroTargets | null;
  } | null;
  intakeKcal: number; macros: { proteinG: number; carbsG: number; fatG: number; fiberG: number; sugarG: number };
  hydrationMl: number; waterGoalMl: number | null; steps: number; restingHr: number | null;
  distanceOnFootM?: number; runM?: number; walkM?: number; rideM?: number;
  sleep: { start: string; end: string; minutes: number } | null;
  sessions: SessionSummary[];
  latestWeightKg: number | null; weightTrendKg: number | null; latestBodyFatPct: number | null;
  floors?: number; wheelchairPushes?: number; mindfulMinutes?: number; mindfulSessions?: number;
}

export interface EnergyDay {
  date: string; intakeKcal: number | null; weightKg: number | null; trendKg: number | null;
  tdeeKcal: number | null; targetKcal: number | null;
}

export interface TimelinePoint { time: string; bpm: number; sessionId: string | null; zone: number }
export interface HrBucket { start: string; min: number; avg: number; max: number }
export interface HrZone { number: number; minBpm: number; maxBpm: number }

export interface HrTimelineResponse {
  from: string; to: string; points: TimelinePoint[]; buckets: HrBucket[] | null; bucketMinutes: number | null;
  sessions: { id: string; type: string; title: string | null; start: string; end: string }[];
  sleeps: TimelineSleep[];
  stats: { restingAvg: number | null; peak: number | null; average: number | null; workoutsWithHr: number };
  elevated: { time: string; bpm: number }[];
  zones: HrZone[]; maxHr: number;
}

export interface ImportCategory { kind: string; label: string; count: number; from: string; to: string }
export interface ImportPreview { files?: number; exportedAt: string; categories: ImportCategory[]; hasSettings: boolean }
export interface ImportResult { filesImported?: number; imported: number; unchanged: number; skipped: number; rejected: number; settingsImported: boolean }

export const KINDS = {
  heartRate: 'heart_rate_series',
  stepsCadence: 'steps_cadence_series',
  cyclingCadence: 'cycling_cadence_series',
  restingHr: 'resting_heart_rate',
  steps: 'steps',
  session: 'exercise_session',
  sleep: 'sleep_session',
  body: 'body_measurement',
  nutrition: 'nutrition',
  hydration: 'hydration',
  progressPhoto: 'progress_photo',
  mood: 'mood',
  fast: 'fast',
  vital: 'vital',
  floors: 'floors',
  wheelchairPushes: 'wheelchair_pushes',
  mindfulness: 'mindfulness_session',
} as const;

export const ORIGIN_ANVILFIT = 'anvilfit';

/** A sleep period on the heart-rate timeline. */
export interface TimelineSleep { start: string; end: string; id?: string | null; origin?: string | null; avgHr?: number | null; minHr?: number | null }

export interface PeriodDay { date: string; intakeKcal?: number | null; targetKcal?: number | null; steps: number; asleepMin?: number | null; workoutMin: number; waterMl: number; restingHr?: number | null; trendKg?: number | null }
export interface PeriodWorkouts { type: string; count: number; minutes: number; distanceM: number; activeKcal: number }
/** Totals and averages for a run of days (GET /dashboard/period). */
export interface PeriodSummary {
  from: string; to: string; days: number;
  foodDays: number; avgIntakeKcal: number | null; avgTargetKcal: number | null; avgTdeeKcal: number | null;
  avgMacros: { proteinG: number; carbsG: number; fatG: number; fiberG: number; sugarG: number } | null;
  totalSteps: number; avgSteps: number | null; stepDays: number; bestStepsDay: string | null;
  distanceOnFootM: number; runM: number; walkM: number; rideM: number;
  waterDays: number; avgWaterMl: number | null;
  nights: number; avgAsleepMin: number | null;
  avgRestingHr: number | null; lowestRestingHr: number | null;
  workouts: PeriodWorkouts[]; workoutCount: number; workoutMin: number; workoutKcal: number;
  weightStartKg: number | null; weightEndKg: number | null;
  mindfulMin: number; floors: number;
  daily: PeriodDay[];
}

/** Personal records (GET /personal-records). */
export type RecordSport = 'run' | 'walk' | 'ride';
export type EffortSource = 'route' | 'distance' | 'average' | 'manual';
export interface EffortView { id: string; seconds: number; achievedAt: string; source: EffortSource }
export interface RecordView { sport: RecordSport; distanceM: number; best: EffortView; history: EffortView[] }
export interface ExcludedWorkout { workoutId: string; start: string; title: string | null }
export interface RecordsView { records: RecordView[]; excluded: ExcludedWorkout[] }
/** The distances records are kept for, per sport (as on the server). */
export const RECORD_DISTANCES: Record<RecordSport, number[]> = {
  run: [1000, 1609, 5000, 10000, 21097, 42195],
  walk: [1000, 1609, 5000, 10000, 21097],
  ride: [10000, 20000, 40000, 100000],
};
