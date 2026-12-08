// SPDX-License-Identifier: AGPL-3.0-or-later
// Photos on records. They're private, so they're fetched with the sign-in token and shown from blob URLs.
import { api, auth, forMember, withMember } from './api';
import { t } from './i18n.svelte';

export interface StoredImage { id: string; width: number; height: number; takenAt?: string | null }
export interface StoredVoice { id: string; durationMs: number }

export const MAX_PHOTOS = 10;
const cache = new Map<string, Promise<string>>();

/** A displayable URL for a photo (thumb = small version for lists). Cached for the page's lifetime. */
export function photoUrl(id: string, thumb = false, memberId?: string): Promise<string> {
  return mediaUrl(`/media/${encodeURIComponent(id)}${thumb ? '?size=thumb' : ''}`, memberId, t('photos.notAvailable'));
}

/** A playable URL for a voice note. */
export function voiceUrl(id: string, memberId?: string): Promise<string> {
  return mediaUrl(`/media/${encodeURIComponent(id)}`, memberId, t('voice.notAvailable'));
}

/** [memberId]: whose account it's in, when that isn't the member being viewed (a coach's messages with a member). */
function mediaUrl(base: string, memberId: string | undefined, missing: string): Promise<string> {
  const path = memberId ? `${base}${base.includes('?') ? '&' : '?'}member=${encodeURIComponent(memberId)}` : withMember(base);
  let p = cache.get(path);
  if (!p) {
    p = fetch(`/api/v1${path}`, {
      headers: auth.token ? { Authorization: `Bearer ${auth.token}` } : {},
    }).then(async (res) => {
      if (!res.ok) throw new Error(missing);
      return URL.createObjectURL(await res.blob());
    });
    p.catch(() => cache.delete(path));
    cache.set(path, p);
  }
  return p;
}

/** Uploads a photo. The server turns it upright, shrinks it and strips its metadata (including location). */
export function uploadPhoto(file: Blob, opts: { asMember?: boolean; memberId?: string } = {}) {
  const path = opts.memberId ? `/media?member=${encodeURIComponent(opts.memberId)}` : opts.asMember ? forMember('/media') : '/media';
  return api.upload<StoredImage>(path, file);
}

/** Longest recording in seconds (the server takes up to 3 minutes; this leaves room for the encoder's lead-in). */
export const MAX_VOICE_SECONDS = 178;

/** What this browser can record that the server takes (Opus in WebM or Ogg), or null. */
export function voiceRecordingType(): string | null {
  if (typeof MediaRecorder === 'undefined' || !navigator.mediaDevices?.getUserMedia) return null;
  return ['audio/webm;codecs=opus', 'audio/ogg;codecs=opus'].find((m) => MediaRecorder.isTypeSupported(m)) ?? null;
}

/** Uploads a voice note. The server checks it, rebuilds the file and keeps only the audio. */
export function uploadVoice(file: Blob, opts: { asMember?: boolean; memberId?: string } = {}) {
  const path = opts.memberId ? `/media/voice?member=${encodeURIComponent(opts.memberId)}` : opts.asMember ? forMember('/media/voice') : '/media/voice';
  return api.upload<StoredVoice>(path, file);
}
