// SPDX-License-Identifier: AGPL-3.0-or-later
import { assert, test } from './testSupport';
import { createDraftStore } from './drafts';

function expired() {
  const store = createDraftStore<string>();
  const leave = store.register(() => ['food', { name: 'Pear' }]);
  store.capture('alice', 'log');
  leave();
  return store;
}

test('only the same user can recover a form, once, after signing in', () => {
  const store = expired();
  assert.equal(store.take('food'), undefined);
  assert.equal(store.resume('alice'), 'log');
  assert.equal(store.take('water'), undefined);
  assert.deepEqual(store.take('food'), { name: 'Pear' });
  assert.equal(store.take('food'), undefined);
});

test('late threads only receive their own fields, even if another form failed to capture', () => {
  const store = createDraftStore<string>();
  store.register(() => ['dialog', 'record-1']);
  store.register(() => { throw new Error('detached'); });
  store.register(() => ['comment:record-1', 'reply']);
  store.register(() => undefined);
  store.capture('alice', 'today');
  assert.equal(store.has('dialog'), false);
  store.resume('alice');
  assert.equal(store.take('dialog'), 'record-1');
  assert.equal(store.has('comment:record-1'), true);
  assert.equal(store.take('comment:record-2'), undefined);
  assert.equal(store.take('comment:record-1'), 'reply');
  assert.equal(store.resume('alice'), undefined);
});

test('a different sign-in discards the draft even if the owner returns', () => {
  const store = expired();
  assert.equal(store.resume('bob'), undefined);
  assert.equal(store.resume('alice'), undefined);
  assert.equal(store.take('food'), undefined);
});

test('sign-out discards even unclaimed forms and unmounted forms stay gone', () => {
  const store = expired();
  store.resume('alice');
  store.discard();
  assert.equal(store.take('food'), undefined);
  store.capture('alice', 'log');
  assert.equal(store.resume('alice'), undefined);
});

type TimerContext = { mock: { timers: { enable(options: { apis: string[] }): void; tick(ms: number): void; setTime(ms: number): void } } };

test('drop drafts after 30 minutes, including when background timers are delayed', (t: TimerContext) => {
  t.mock.timers.enable({ apis: ['Date', 'setTimeout'] });
  const store = expired();
  t.mock.timers.tick(30 * 60_000);
  assert.equal(store.resume('alice'), undefined);
  const slow = expired();
  slow.resume('alice');
  t.mock.timers.setTime(Date.now() + 30 * 60_000);
  assert.equal(slow.take('food'), undefined);
});
