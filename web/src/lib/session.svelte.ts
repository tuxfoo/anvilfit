// SPDX-License-Identifier: AGPL-3.0-or-later
import { drafts, clearDrafts, recovery } from './recovery.svelte';
import { restorePage } from './router.svelte';
import { disablePush } from './push';
import { setLanguage, t } from './i18n.svelte';
import { api, auth, viewAs } from './api';
import type { Nutrient, UserSettings } from './types';

export type Role = 'MEMBER' | 'COACH' | 'ADMIN';
export interface Me { picture?: string | null; userId: string; email: string; role: Role; isAdmin: boolean; isStaff: boolean; mustAcceptRules?: boolean; bookings?: boolean; displayName?: string }

/** Whether the community-rules dialog is showing (see RulesDialog). */
export const rulesPrompt = $state({ open: false });

/** App-wide state: who is signed in and their settings. */
export interface PersonRef { picture?: string | null; id: string; email: string; displayName: string }

type MemberSettings = Pick<UserSettings, 'timeZone' | 'units' | 'hiddenFromCoaches' | 'shareProgressPhotos'>
  & { fasting: { enabled: boolean } };

export const session = $state<{
  me: Me | null; settings: UserSettings | null; nutrients: Nutrient[]; ready: boolean;
  /** The assigned member a coach is looking at (read-only), or null for their own data. */
  viewing: PersonRef | null; memberSettings: MemberSettings | null;
}>({ me: null, settings: null, nutrients: [], ready: false, viewing: null, memberSettings: null });

export type WordSetting = 'hiddenFromCoaches' | 'mutedMemberKinds' | 'pushOff' | 'email.off';
export interface SettingsChange {
  set?: Partial<Omit<UserSettings, WordSetting>>;
  /** Single fields inside goals, macros, profile and so on. */
  merge?: Record<string, Record<string, unknown>>;
  add?: Partial<Record<WordSetting, string[]>>;
  remove?: Partial<Record<WordSetting, string[]>>;
}

export async function saveSettings(change: SettingsChange) {
  session.settings = await api.put<UserSettings>('/settings/changes', change);
}

/** Display preferences for the active view. Account editors always use session.settings. */
export const displaySettings = () => session.memberSettings ?? session.settings;

// Which member this tab is viewing survives a reload (this tab only, and only for the same coach).
const VIEWING_KEY = 'anvilfit.viewing';
function rememberViewing(m: PersonRef | null) {
  try {
    if (m && session.me) sessionStorage.setItem(VIEWING_KEY, JSON.stringify({ by: session.me.userId, m }));
    else sessionStorage.removeItem(VIEWING_KEY);
  } catch { /* storage off: not remembered */ }
}
function rememberedViewing(by: string): PersonRef | null {
  try {
    const v = JSON.parse(sessionStorage.getItem(VIEWING_KEY) ?? 'null');
    return v?.by === by && typeof v.m?.id === 'string' ? (v.m as PersonRef) : null;
  } catch { return null; }
}

/** Shows a member's data instead of your own (coaches, for members assigned to them). */
let viewRun = 0;
export async function viewMember(m: PersonRef) {
  const run = ++viewRun;
  let settings: MemberSettings;
  try { settings = await api.get<MemberSettings>(`/settings?member=${encodeURIComponent(m.id)}`); }
  catch (e) { if (run !== viewRun) return false; throw e; }
  if (run !== viewRun) return false;

  viewAs.memberId = m.id;
  session.memberSettings = settings;
  session.viewing = m;
  rememberViewing(m);
  return true;
}

/** Data categories a member can keep from their coaches (server: SHARE_CATEGORIES). */
export const SHARE_CATEGORIES = ['workouts', 'food', 'body', 'sleep', 'heart', 'activity', 'mood', 'fasting', 'vitals', 'mindfulness'] as const;
export const shareLabel = (c: (typeof SHARE_CATEGORIES)[number]) => t(`share.${c}`);
/** True while a coach views a member who keeps [c] from their coaches: show "not shared", not an empty list. */
export const notSharedWithMe = (c: (typeof SHARE_CATEGORIES)[number]) => !!session.viewing && !!session.memberSettings?.hiddenFromCoaches?.includes(c);

/** How the server marks entries a coach made: `coach:<their user id>`. */
export const myCoachTag = () => `coach:${session.me?.userId ?? ''}`;

/** "Entered by …" for a record's enteredBy, from the viewer's point of view. */
export function enteredByLabel(enteredBy: string | undefined, coaches: PersonRef[] = []): string | null {
  if (!enteredBy?.startsWith('coach:')) return null;
  if (enteredBy === myCoachTag()) return t('entered.byYou');
  const c = coaches.find((x) => `coach:${x.id}` === enteredBy);
  return c ? t('entered.byCoach', { name: c.displayName || c.email }) : t('entered.byACoach');
}

export function stopViewing() {
  resetViewing();
}

function resetViewing() {
  ++viewRun;
  rememberViewing(null);
  viewAs.memberId = null;
  session.viewing = null;
  session.memberSettings = null;
}

export const sessionIssue = $state({ error: '', expired: false });

function suspendSession() {
  if (session.me && session.ready && !signingOut) {
    // Public routes can contain a password reset or invitation token.
    const hash = /^#\/?(reset|verify-email|join)\b/.test(location.hash) ? '#/today' : location.hash;
    drafts.capture(session.me.userId, { hash, viewing: $state.snapshot(session.viewing) });
  }
  recovery.visible = false;
  recovery.dialog = '';
  resetViewing();
  session.me = null;
  session.settings = null;
  rulesPrompt.open = false;
  sessionIssue.error = '';
}

export function expireSession() {
  suspendSession();
  sessionIssue.expired = true;
  disablePush().catch(() => {});
}

window.addEventListener('storage', (event) => {
  if (event.storageArea !== localStorage) return;
  const change = auth.storageChange(event);
  if (change === 'signOut') {
    clearDrafts();
    location.reload();
  } else if (change === 'signIn' && event.newValue === auth.token) {
    // Lock live fields before the new token can be used with the previous account's UI.
    // An already expired tab keeps its original snapshot and deadline. Only /me can unlock it.
    suspendSession();
    session.ready = false;
    void loadSession();
  }
});

export async function loadSession() {
  const token = auth.token;
  if ((sessionIssue.error || sessionIssue.expired) && !session.me) session.ready = false;
  sessionIssue.error = '';
  if (!token) { session.ready = true; return; }
  try {
    const [me, settings, nutrients] = await Promise.all([
      api.get<Me>('/me'), api.get<UserSettings>('/settings'), api.get<Nutrient[]>('/meta/nutrients'),
    ]);
    if (auth.token !== token) return;
    const pending = drafts.resume(me.userId);
    sessionIssue.expired = false;
    session.me = me;
    rulesPrompt.open = !!me.mustAcceptRules;
    session.settings = settings;
    // The account's language wins over this browser's (and is remembered here for the sign-in page).
    if (settings.language) await setLanguage(settings.language).catch(() => { /* Keep the current language. */ });
    if (auth.token !== token) return;
    session.nutrients = nutrients;
    // Back to the member this tab was viewing, unless that's no longer allowed.
    const was = pending ? pending.viewing : rememberedViewing(me.userId);
    if (was) await viewMember(was).catch(() => rememberViewing(null));
    if (pending && auth.token === token) {
      // Never put a member's check-in into the coach's own form.
      if (pending.viewing?.id === session.viewing?.id) restorePage(pending.hash);
    }
  } catch (e) {
    if (token === auth.token) sessionIssue.error = e instanceof Error ? e.message : t('common.somethingWrong');
  } finally {
    session.ready = true;
  }
}

let signingOut = false;
export async function signOut() {
  if (signingOut) return;
  signingOut = true;
  clearDrafts();
  sessionIssue.expired = false;
  try { await doSignOut(); } finally { signingOut = false; }
}
async function doSignOut() {
  resetViewing();
  // This device shouldn't keep getting the account's notifications once signed out.
  await Promise.race([disablePush().catch(() => {}), new Promise((r) => setTimeout(r, 1500))]);
  if (auth.token) api.post('/auth/logout').catch(() => {});
  auth.clear();
  session.me = null;
  session.settings = null;
}

export const units = () => displaySettings()?.units ?? 'METRIC';
export const tz = () => displaySettings()?.timeZone ?? 'UTC';
