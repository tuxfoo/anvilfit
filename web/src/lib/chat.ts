// SPDX-License-Identifier: AGPL-3.0-or-later
// Group chats: one of a group's coaches turns its chat on; its coaches and members post, comment and react.

/** People in a group chat: names only (no email addresses). */
export interface ChatPerson { picture?: string | null; id: string; name: string; coach: boolean }
export interface ChatReaction { emoji: string; count: number; mine: boolean; names: string[] }
export interface ChatMessage {
  id: string; author: ChatPerson; mine: boolean; body: string; photos: string[]; files?: import('./attachments').StoredFile[];
  createdAt: string; editedAt?: string | null; reactions: ChatReaction[]; comments: ChatMessage[];
  /** A voice note (media id). */
  voice?: string | null;
}
export interface ChatSummary { groupId: string; name: string; isCoach: boolean; members: number; unread: number; lastAt: string | null; coaches?: ChatPerson[] }
export interface ChatPage { chat: ChatSummary; posts: ChatMessage[]; more: boolean }

export const REACTIONS = ['👍', '💪', '🔥', '👏', '❤️'];
export const MAX_CHAT_PHOTOS = 4;
export const MAX_CHAT_BODY = 5000;
