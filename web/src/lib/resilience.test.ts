// SPDX-License-Identifier: AGPL-3.0-or-later
import { test, assert } from './testSupport';
import { onceWhileBusy, poll, readWhileLive } from './resilience';

test('repeat actions are ignored until rejection or completion', async () => {
  let calls = 0;
  const run = onceWhileBusy(async () => { if (++calls === 1) throw new Error('offline'); });
  const first = run();
  await run();
  await assert.rejects(first, /offline/);
  assert.equal(calls, 1);
  await run();
  assert.equal(calls, 2);
});

type TimerContext = { mock: { timers: { enable(options: { apis: string[] }): void; tick(ms: number): void } } };

test('poll backs off, resumes on visibility and stops on teardown', async (ctx: TimerContext) => {
  ctx.mock.timers.enable({ apis: ['setTimeout'] });
  const page = Object.assign(new EventTarget(), { hidden: false });
  let calls = 0;
  const stop = poll(10, async () => ++calls > 1, page);
  const tick = async (ms: number) => {
    ctx.mock.timers.tick(ms);
    await new Promise<void>((resolve) => queueMicrotask(resolve));
  };
  await tick(10);
  await tick(19);
  assert.equal(calls, 1);
  await tick(1);
  assert.equal(calls, 2);
  page.hidden = true;
  await tick(10);
  assert.equal(calls, 2);
  page.hidden = false;
  page.dispatchEvent(new Event('visibilitychange'));
  stop();
  await tick(100);
  page.dispatchEvent(new Event('visibilitychange'));
  assert.equal(calls, 3);
});

test('cancelled reads cannot replace current data or show stale errors', async () => {
  const events: unknown[] = [];
  const record = (value: unknown) => events.push(value);
  readWhileLive(async () => 'old', record, record)();
  readWhileLive(async () => { throw new Error('old'); }, record, record)();
  readWhileLive(async () => 'new', record, record);
  readWhileLive(async () => { throw 'offline'; }, record, record);
  await Promise.resolve();
  assert.deepEqual(events, ['new', 'offline']);
});
