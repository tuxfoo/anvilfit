// SPDX-License-Identifier: AGPL-3.0-or-later
import { nowZoned } from './format';

/**
 * Keeps a date or datetime-local input from going past now (in the account's time zone). The limit
 * moves with the clock: set once, a page left open would refuse the current time.
 */
export function noFuture(input: HTMLInputElement, tz: string) {
  const update = () => {
    const now = nowZoned(tz);
    input.max = input.type === 'date' ? now.slice(0, 10) : now;
  };
  update();
  const timer = setInterval(update, 10_000);
  input.addEventListener('focus', update);
  return {
    update(next: string) { tz = next; update(); },
    destroy() { clearInterval(timer); input.removeEventListener('focus', update); },
  };
}
