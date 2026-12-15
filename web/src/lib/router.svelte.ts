// SPDX-License-Identifier: AGPL-3.0-or-later
// Minimal hash router: #/page?key=value

export type Page = 'today' | 'records' | 'heart' | 'energy' | 'log' | 'checkins' | 'settings' | 'account' | 'admin' | 'members' | 'messages' | 'groups' | 'coaching' | 'sleep' | 'mood' | 'vitals' | 'goals' | 'meal-plans' | 'exercises' | 'workouts' | 'schedule' | 'join' | 'reset' | 'verify-email';
const PAGES: Page[] = ['today', 'records', 'heart', 'energy', 'log', 'checkins', 'settings', 'account', 'admin', 'members', 'messages', 'groups', 'coaching', 'sleep', 'mood', 'vitals', 'goals', 'meal-plans', 'exercises', 'workouts', 'schedule', 'join', 'reset', 'verify-email'];

function parse() {
  const [path, query = ''] = location.hash.replace(/^#\/?/, '').split('?');
  const page = (PAGES as string[]).includes(path) ? (path as Page) : 'today';
  return { page, params: new URLSearchParams(query) };
}

export const route = $state(parse());

window.addEventListener('hashchange', () => Object.assign(route, parse()));

export function go(page: Page, params: Record<string, string> = {}) {
  const q = new URLSearchParams(params).toString();
  location.hash = `#/${page}${q ? `?${q}` : ''}`;
}

/** Re-read the original page before mounting forms. Notification links may
 * already have removed their one-shot "open" parameter with replaceState. */
export function restorePage(hash: string) {
  if (location.hash !== hash) history.replaceState(null, '', location.pathname + location.search + hash);
  Object.assign(route, parse());
}
