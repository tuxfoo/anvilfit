// SPDX-License-Identifier: AGPL-3.0-or-later
// The exercise library (vocabulary as in core/.../exercises/Exercises.kt).
import type { PersonRef } from './session.svelte';
import { tx } from './i18n.svelte';

export const MUSCLES = [
  'chest', 'shoulders', 'biceps', 'triceps', 'forearms', 'abs', 'obliques', 'serratus',
  'lats', 'middle_back', 'lower_back', 'traps', 'neck',
  'glutes', 'quads', 'hamstrings', 'adductors', 'abductors', 'calves',
] as const;
export const CATEGORIES = ['strength', 'cardio', 'stretching', 'plyometrics', 'powerlifting', 'olympic_weightlifting', 'strongman'] as const;
export const LEVELS = ['beginner', 'intermediate', 'expert'] as const;
export const EQUIPMENT = [
  'dumbbell', 'kettlebell', 'barbell', 'ez_bar', 'weight_plates', 'bench', 'incline_bench', 'squat_rack',
  'pull_up_bar', 'dip_bars', 'cable', 'machine', 'resistance_band', 'suspension_trainer',
  'exercise_ball', 'medicine_ball', 'foam_roller', 'mat', 'box', 'jump_rope', 'weighted_vest',
  'treadmill', 'exercise_bike', 'rowing_machine', 'elliptical', 'running_shoes', 'bicycle', 'other',
] as const;

/** Equipment that comes in weights (as in core). */
export const WEIGHTED = new Set(['dumbbell', 'kettlebell', 'barbell', 'ez_bar', 'weight_plates', 'medicine_ball', 'weighted_vest', 'other']);

export interface ExerciseSource { name: string; url?: string | null; license: string; authors: string[] }
export interface Exercise {
  name: string; aliases: string[]; category: string; primaryMuscles: string[]; secondaryMuscles: string[];
  equipment: string[]; level?: string | null; instructions: string; video?: string | null; source?: ExerciseSource | null;
}
export interface ExerciseSummary {
  id: string; name: string; category: string; primaryMuscles: string[]; equipment: string[]; level?: string | null; custom: boolean; published: boolean;
}
export interface ExercisePage { total: number; items: ExerciseSummary[] }
export interface ExerciseView {
  id: string; exercise: Exercise; custom: boolean; published: boolean; deleted?: boolean; basedOn?: string | null;
  createdBy?: PersonRef | null; updatedAt: string;
}

export const newExercise = (): Exercise => ({
  name: '', aliases: [], category: 'strength', primaryMuscles: [], secondaryMuscles: [], equipment: [], level: null, instructions: '', video: null,
});

// Labels: the words are fixed, so missing translations fall back to the word itself, tidied.
const tidy = (w: string) => w.replace(/_/g, ' ');
export const muscleLabel = (m: string) => tx(`exercises.muscle.${m}`, tidy(m));
export const equipmentLabel = (e: string) => tx(`exercises.equipment.${e}`, tidy(e));
export const categoryLabel = (c: string) => tx(`exercises.category.${c}`, tidy(c));
export const levelLabel = (l: string) => tx(`exercises.level.${l}`, tidy(l));

const LICENSE_URLS: Record<string, string> = {
  'CC-BY-SA-4.0': 'https://creativecommons.org/licenses/by-sa/4.0/',
  'CC-BY-SA-3.0': 'https://creativecommons.org/licenses/by-sa/3.0/',
  'CC0-1.0': 'https://creativecommons.org/publicdomain/zero/1.0/',
  Unlicense: 'https://unlicense.org/',
};
const LICENSE_NAMES: Record<string, string> = {
  'CC-BY-SA-4.0': 'CC BY-SA 4.0', 'CC-BY-SA-3.0': 'CC BY-SA 3.0', 'CC0-1.0': 'CC0', Unlicense: 'Unlicense',
};
export const licenseUrl = (id: string) => LICENSE_URLS[id] ?? null;
export const licenseName = (id: string) => LICENSE_NAMES[id] ?? id;
/** Public domain: no credit required (given anyway). */
export const isPublicDomain = (id: string) => id === 'Unlicense' || id === 'CC0-1.0';
/** Only https links are made into anchors. */
export const safeUrl = (u: string | null | undefined) => (u && /^https:\/\//.test(u) ? u : null);
