// SPDX-License-Identifier: AGPL-3.0-or-later
// Comment threads on workouts and food, between a member and their coaches.
import type { PersonRef } from './session.svelte';
import type { SyncRecord } from './types';

export interface Comment {
  id: string; recordId: string; author: PersonRef | null; mine: boolean;
  body: string; photos: string[]; files?: import('./attachments').StoredFile[]; createdAt: string; editedAt?: string | null;
  /** A voice note (media id). */
  voice?: string | null;
}
export interface ThreadCount { total: number; unread: number }
export interface InboxThread {
  member: PersonRef; recordId: string; kind: string; startTime: string; title: string | null; unread: number; latest: Comment;
}

export const MAX_COMMENT_PHOTOS = 4;
export const COMMENTABLE = ['exercise_session', 'nutrition', 'sleep_session', 'mood', 'fast'];
export const commentable = (r: SyncRecord) => COMMENTABLE.includes(r.kind);
