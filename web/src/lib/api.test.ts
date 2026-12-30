// SPDX-License-Identifier: AGPL-3.0-or-later
import { assert, test } from './testSupport';
import { uploadPhoto } from './media';
import { api, auth, setUnauthorizedHandler, viewAs, withMember } from './api';

test('explicit member reads do not inherit another member', () => {
  viewAs.memberId = 'current';
  try {
    assert.equal(withMember('/settings?member=next'), '/settings?member=next');
    assert.equal(withMember('/settings'), '/settings?member=current');
    assert.equal(withMember('/me'), '/me');
    assert.equal(withMember('/messages'), '/messages');
    assert.equal(withMember('/profile-pictures/id?v=photo'), '/profile-pictures/id?v=photo');
    assert.equal(withMember('/me/coaches'), '/me/coaches');
    assert.equal(withMember('/media/id?size=thumb'), '/media/id?size=thumb&member=current');
    assert.equal(withMember('/meal-plans'), '/meal-plans?member=current');
    assert.equal(withMember('/meal-plans/day?date=2026-11-01'), '/meal-plans/day?date=2026-11-01&member=current');
  } finally { viewAs.memberId = null; }
});

test('only a 401 for the active token expires the session, including downloads', async () => {
  const storage = Object.getOwnPropertyDescriptor(globalThis, 'localStorage');
  const fetch = globalThis.fetch;
  let token: string | null = 'old';
  let expired = 0;
  Object.defineProperty(globalThis, 'localStorage', { configurable: true, value: {
    getItem: () => token,
    removeItem: () => { token = null; },
  } });
  setUnauthorizedHandler(() => { expired++; });
  globalThis.fetch = async () => new Response(null, { status: 401 });
  try {
    const old = api.get('/me');
    token = 'new';
    await assert.rejects(old, { status: 401 });
    await assert.rejects(api.post('/auth/login'), { status: 401 });
    assert.equal(auth.token, 'new');
    await Promise.all([api.blob('/media/id'), api.get('/notifications')].map((request) =>
      assert.rejects(request, { status: 401 })));
    assert.equal(expired, 1);
    assert.equal(auth.token, null);
  } finally {
    setUnauthorizedHandler(() => {});
    globalThis.fetch = fetch;
    if (storage) Object.defineProperty(globalThis, 'localStorage', storage);
    else Reflect.deleteProperty(globalThis, 'localStorage');
  }
});

test('409s keep the server\'s reason; a save over a newer version offers a reload', async () => {
  const fetch = globalThis.fetch;
  const confirm = globalThis.confirm;
  const storage = Object.getOwnPropertyDescriptor(globalThis, 'localStorage');
  Object.defineProperty(globalThis, 'localStorage', { configurable: true, value: { getItem: () => null } });
  const prompts: string[] = [];
  globalThis.confirm = (msg) => { prompts.push(msg ?? ''); return false; };
  try {
    globalThis.fetch = async () => Response.json({ error: 'already imported' }, { status: 409 });
    await assert.rejects(api.post('/import/route'), { message: 'already imported' });
    globalThis.fetch = async () => Response.json({ code: 'session_full', error: 'Full' }, { status: 409 });
    await assert.rejects(api.post('/bookings'), { status: 409, code: 'session_full' });
    assert.equal(prompts.length, 0);
    globalThis.fetch = async () => Response.json({ accepted: [], rejected: [], staleBase: ['id'] });
    assert.deepEqual(await api.push([]), []);
    assert.match(prompts[0], /were saved/);
    globalThis.fetch = async () => Response.json({ accepted: [], rejected: [{ reason: 'bad payload' }] });
    await assert.rejects(api.push([]), { status: 400, message: 'bad payload' });
  } finally {
    globalThis.fetch = fetch;
    if (confirm) globalThis.confirm = confirm;
    else Reflect.deleteProperty(globalThis, 'confirm');
    if (storage) Object.defineProperty(globalThis, 'localStorage', storage);
    else Reflect.deleteProperty(globalThis, 'localStorage');
  }
});

test('photo uploads use the selected account, with explicit member taking precedence', async () => {
  const upload = api.upload;
  const paths: string[] = [];
  api.upload = async <T>(path: string) => { paths.push(path); return {} as T; };
  try {
    const file = new Blob(['photo']);
    await uploadPhoto(file);
    viewAs.memberId = 'viewed';
    await uploadPhoto(file, { asMember: true });
    await uploadPhoto(file, { asMember: true, memberId: 'thread member' });
    assert.deepEqual(paths, ['/media', '/media?member=viewed', '/media?member=thread%20member']);
  } finally {
    api.upload = upload;
    viewAs.memberId = null;
  }
});

test('another tab signing in with a replacement token requests account verification, not sign-out', () => {
  assert.equal(auth.storageChange({ key: 'anvilfit.token', newValue: 'replacement' }), 'signIn');
  assert.equal(auth.storageChange({ key: 'other', newValue: null }), undefined);
});

test('removing the token or clearing local storage in another tab signs out', () => {
  assert.equal(auth.storageChange({ key: 'anvilfit.token', newValue: null }), 'signOut');
  assert.equal(auth.storageChange({ key: null, newValue: null }), 'signOut');
});
