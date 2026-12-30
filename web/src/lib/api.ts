// SPDX-License-Identifier: AGPL-3.0-or-later
import type { PushResponse, SyncChange, SyncRecord } from './types';
import { t, tx } from './i18n.svelte';

const TOKEN_KEY = 'anvilfit.token';

export class ApiError extends Error {
  /** code: the server's stable reason, e.g. 'two_factor_required'. */
  code?: string;
  status: number;
  constructor(status: number, message: string, code?: string) {
    super(message);
    this.status = status;
    this.code = code;
  }
}

export const auth = {
  storageChange(event: Pick<StorageEvent, 'key' | 'newValue'>) {
    if (event.key !== TOKEN_KEY && event.key !== null) return;
    return event.key === null || event.newValue === null ? 'signOut' : 'signIn';
  },
  get token(): string | null { return localStorage.getItem(TOKEN_KEY); },
  set(token: string) { localStorage.setItem(TOKEN_KEY, token); },
  clear() { localStorage.removeItem(TOKEN_KEY); },
};

/**
 * A coach viewing an assigned member: reads carry `member=<id>`, writes are refused here (the
 * server would write to the coach's own account). Set via session.svelte.ts.
 */
export const viewAs: { memberId: string | null } = { memberId: null };
const OWN_ONLY = ['/profile-pictures', '/comments/inbox', '/version', '/me', '/messages', '/meta', '/branding', '/coach', '/admin', '/auth', '/sync', '/account', '/push', '/exercises', '/workouts', '/programs'];

/** fetch, but a request that never reached the server (offline, server down) says so in words. */
async function reach(url: string, init: RequestInit): Promise<Response> {
  try {
    return await fetch(url, init);
  } catch (e) {
    if (e instanceof DOMException && e.name === 'AbortError') throw e;
    throw new ApiError(0, t('common.offline'), 'offline');
  }
}

/** Adds `member=` to a read path while viewing a member. */
export function withMember(path: string): string {
  if (!viewAs.memberId || /[?&]member=/.test(path)) return path;
  const [pathname] = path.split('?', 1);
  if (OWN_ONLY.some((p) => pathname === p || pathname.startsWith(p + '/'))) return path;
  return `${path}${path.includes('?') ? '&' : '?'}member=${encodeURIComponent(viewAs.memberId)}`;
}

/** The path with `member=` when a coach is entering data for the member being viewed. */
export function forMember(path: string): string {
  if (!viewAs.memberId) return path;
  return `${path}${path.includes('?') ? '&' : '?'}member=${encodeURIComponent(viewAs.memberId)}`;
}

/** Called when the server rejects the token, so the app can return to the sign-in screen. */
let onUnauthorized: () => void = () => {};
export function setUnauthorizedHandler(fn: () => void) { onUnauthorized = fn; }
/** Called when the server refuses a write because the community rules haven't been agreed to. */
let onRulesNeeded: () => void = () => {};
export function setRulesNeededHandler(fn: () => void) { onRulesNeeded = fn; }

export function checkSession(status: number, token: string | null, path: string) {
  // Only the token this request used is gone: a late answer to an older request mustn't sign out a newer sign-in.
  if (status === 401 && token && auth.token === token && !path.startsWith('/auth/')) {
    auth.clear();
    onUnauthorized();
  }
}

async function response(method: string, path: string, body?: unknown, raw?: BodyInit, signal?: AbortSignal): Promise<Response> {
  const headers: Record<string, string> = {};
  const token = auth.token;
  if (token) headers.Authorization = `Bearer ${token}`;
  // Writes for a member are explicit (`member=` in the path: check-ins and progress photos only).
  if (viewAs.memberId && method !== 'GET' && !path.startsWith('/auth') && !/[?&]member=/.test(path)) {
    throw new ApiError(403, t('viewing.readOnly'));
  }
  if (method === 'GET') path = withMember(path);
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  const res = await reach(`/api/v1${path}`, {
    // Also bypass older, long-lived cached member photos after sharing is revoked.
    cache: /[?&]member=/.test(path) ? 'no-store' : 'default',
    signal: method === 'GET' && !path.startsWith('/account/export') ? AbortSignal.timeout?.(45_000) : signal,
    method,
    headers,
    body: raw ?? (body !== undefined ? JSON.stringify(body) : undefined),
  });
  checkSession(res.status, token, path);
  if (!res.ok) {
    let msg = res.statusText || t('common.somethingWrong');
    let code: string | undefined;
    let params: Record<string, string> | undefined;
    try { const body = await res.json(); msg = body.error ?? msg; code = body.code ?? undefined; params = body.params ?? undefined; } catch { /* not JSON */ }
    if (code === 'rules_not_accepted' && token && token === auth.token) onRulesNeeded();
    // Messages with a code are shown in the reader's language (src/i18n "server"); others as the server wrote them.
    if (code) msg = tx(`server.${code}`, msg, params);
    // A proxy in front with the server down (restarting, being updated) answers 502-504 in HTML.
    else if (res.status >= 502 && res.status <= 504) msg = t('common.offline');
    throw new ApiError(res.status, msg || t('common.somethingWrong'), code);
  }
  return res;
}

async function request<T>(method: string, path: string, body?: unknown, raw?: BodyInit, signal?: AbortSignal): Promise<T> {
  const res = await response(method, path, body, raw, signal);
  if (res.status === 204) return undefined as T;
  try { return await res.json() as T; }
  catch { throw new ApiError(res.status, t('common.somethingWrong')); }
}

export const api = {
  blob: async (path: string) => (await response('GET', path)).blob(),
  get: <T>(path: string) => request<T>('GET', path),
  post: <T>(path: string, body?: unknown) => request<T>('POST', path, body),
  put: <T>(path: string, body: unknown) => request<T>('PUT', path, body),
  upload: <T>(path: string, file: Blob, signal?: AbortSignal) => request<T>('POST', path, undefined, file, signal),
  putFile: <T>(path: string, file: Blob) => request<T>('PUT', path, undefined, file),
  del: <T>(path: string) => request<T>('DELETE', path),

  /** Pushes changes through the same two-way sync the phone uses. Throws if any change was rejected. */
  /** With `asMember`, a coach's entry into the viewed member's account (check-ins, progress photos). */
  async push(changes: SyncChange[], opts: { asMember?: boolean } = {}): Promise<SyncRecord[]> {
    const res = await request<PushResponse>('POST', opts.asMember ? forMember('/sync/changes') : '/sync/changes', { changes });
    if (res.rejected.length) {
      const reasons = res.rejected.map((r) => r.reason).filter(Boolean).join('; ');
      throw new ApiError(400, reasons || t('common.couldNotSave'));
    }
    // Applied, but over a newer version than this page had (edited elsewhere meanwhile): offer the latest.
    if (res.staleBase?.length && confirm(t('common.stale') + ' ' + t('common.discard'))) location.reload();
    return res.accepted;
  },

  /** Marks a record deleted (a tombstone that syncs to every device). */
  async remove(r: SyncRecord, opts: { asMember?: boolean } = {}): Promise<void> {
    await api.push([{ id: r.id, kind: r.kind, provenance: r.provenance, startTime: r.startTime, endTime: r.endTime, payload: r.payload, deleted: true, baseVersion: r.version }], opts);
  },

  async download(path: string, fallbackName: string): Promise<void> {
    const res = await response('GET', path);
    const name = /filename="?([^";]+)"?/.exec(res.headers.get('Content-Disposition') ?? '')?.[1] ?? fallbackName;
    const blob = await res.blob().catch(() => { throw new ApiError(0, t('common.downloadFailed')); });
    // Blob URLs do not inherit the server's attachment or nosniff headers.
    const url = URL.createObjectURL(path.startsWith('/media/files/') ? blob.slice(0, blob.size, 'application/octet-stream') : blob);
    const a = Object.assign(document.createElement('a'), { href: url, download: name });
    a.click();
    URL.revokeObjectURL(url);
  },
};

export const newId = () => crypto.randomUUID();
