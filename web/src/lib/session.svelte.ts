// SPDX-License-Identifier: AGPL-3.0-or-later
import { api, auth } from './api';
import type { UserSettings } from './types';

export interface Me { userId: string; email: string; isAdmin: boolean }

/** App-wide state: who is signed in and their settings. */
export const session = $state<{ me: Me | null; settings: UserSettings | null; ready: boolean }>({
  me: null, settings: null, ready: false,
});

export async function loadSession() {
  if (!auth.token) { session.ready = true; return; }
  try {
    const [me, settings] = await Promise.all([api.get<Me>('/me'), api.get<UserSettings>('/settings')]);
    session.me = me;
    session.settings = settings;
  } catch {
    auth.clear();
    session.me = null;
  } finally {
    session.ready = true;
  }
}

export function signOut() {
  if (auth.token) api.post('/auth/logout').catch(() => {});
  auth.clear();
  session.me = null;
  session.settings = null;
}

export const units = () => session.settings?.units ?? 'METRIC';
export const tz = () => session.settings?.timeZone ?? 'UTC';
