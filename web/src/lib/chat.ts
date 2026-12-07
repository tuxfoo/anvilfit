// SPDX-License-Identifier: AGPL-3.0-or-later
// Group chats: a coach turns one on for a group; its coach and members post, comment and react.

/** People in a group chat: names only (no email addresses). */
export interface ChatPerson { id: string; name: string; coach: boolean }
export interface ChatReaction { emoji: string; count: number; mine: boolean; names: string[] }
export interface ChatMessage {
  id: string; author: ChatPerson; mine: boolean; body: string; photos: string[];
  createdAt: string; editedAt?: string | null; reactions: ChatReaction[]; comments: ChatMessage[];
}
export interface ChatSummary { groupId: string; name: string; coach: ChatPerson | null; isCoach: boolean; members: number; unread: number; lastAt: string | null }
export interface ChatPage { chat: ChatSummary; posts: ChatMessage[]; more: boolean }

export const REACTIONS = ['👍', '💪', '🔥', '👏', '❤️'];
export const MAX_CHAT_PHOTOS = 4;
export const MAX_CHAT_BODY = 5000;
