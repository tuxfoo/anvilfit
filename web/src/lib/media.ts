// SPDX-License-Identifier: AGPL-3.0-or-later
// Photos on records. They're private, so they're fetched with the sign-in token and shown from blob URLs.
import { api, auth, forMember, withMember } from './api';
import { t } from './i18n.svelte';

export interface StoredImage { id: string; width: number; height: number; takenAt?: string | null }

export const MAX_PHOTOS = 10;
const cache = new Map<string, Promise<string>>();

/** A displayable URL for a photo (thumb = small version for lists). Cached for the page's lifetime. */
export function photoUrl(id: string, thumb = false): Promise<string> {
  const path = withMember(`/media/${encodeURIComponent(id)}${thumb ? '?size=thumb' : ''}`);
  const key = path;
  let p = cache.get(key);
  if (!p) {
    p = fetch(`/api/v1${path}`, {
      headers: auth.token ? { Authorization: `Bearer ${auth.token}` } : {},
    }).then(async (res) => {
      if (!res.ok) throw new Error(t('photos.notAvailable'));
      return URL.createObjectURL(await res.blob());
    });
    p.catch(() => cache.delete(key));
    cache.set(key, p);
  }
  return p;
}

/** Uploads a photo. The server turns it upright, shrinks it and strips its metadata (including location). */
export function uploadPhoto(file: Blob, opts: { asMember?: boolean; memberId?: string } = {}) {
  const path = opts.memberId ? `/media?member=${encodeURIComponent(opts.memberId)}` : opts.asMember ? forMember('/media') : '/media';
  return api.upload<StoredImage>(path, file);
}
