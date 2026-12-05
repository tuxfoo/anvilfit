// SPDX-License-Identifier: AGPL-3.0-or-later
import { api, auth } from './api';
import type { Nutrient, UserSettings } from './types';

export type Role = 'MEMBER' | 'COACH' | 'ADMIN';
export interface Me { userId: string; email: string; role: Role; isAdmin: boolean; isStaff: boolean }

/** App-wide state: who is signed in and their settings. */
export const session = $state<{ me: Me | null; settings: UserSettings | null; nutrients: Nutrient[]; ready: boolean }>({
  me: null, settings: null, nutrients: [], ready: false,
});

export async function loadSession() {
  if (!auth.token) { session.ready = true; return; }
  try {
    const [me, settings, nutrients] = await Promise.all([
      api.get<Me>('/me'), api.get<UserSettings>('/settings'), api.get<Nutrient[]>('/meta/nutrients'),
    ]);
    session.me = me;
    session.settings = settings;
    session.nutrients = nutrients;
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
