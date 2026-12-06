// SPDX-License-Identifier: AGPL-3.0-or-later
// Mood check-ins: how someone feels, 1 (awful) to 5 (great), with energy, stress and symptoms.

export interface MoodPayload { mood: number; energy?: number | null; stress?: number | null; symptoms?: string[]; note?: string | null }

export const MOODS = [
  { v: 1, face: '😣', label: 'Awful' }, { v: 2, face: '🙁', label: 'Bad' }, { v: 3, face: '😐', label: 'Okay' },
  { v: 4, face: '🙂', label: 'Good' }, { v: 5, face: '😄', label: 'Great' },
] as const;
export const moodOf = (v: number) => MOODS.find((m) => m.v === v) ?? MOODS[2];

export const LEVELS = ['Very low', 'Low', 'Medium', 'High', 'Very high'];

/** Common ones to tap; people can add their own words too. */
export const SYMPTOMS = ['Tired', 'Headache', 'Sore muscles', 'Stiff joints', 'Bloated', 'Cramps', 'Nauseous', 'Poor sleep', 'Anxious', 'Low motivation', 'Cold or flu', 'Injury pain'];
