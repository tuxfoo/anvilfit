// SPDX-License-Identifier: AGPL-3.0-or-later
import { assert, test } from './testSupport';
import { needsHomeScreen } from './device';

const iphone = 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_2 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.2 Mobile/15E148 Safari/604.1';
const ipad = 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.2 Safari/605.1.15';
const android = 'Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36';

test('iPhones and iPads need the home screen for push, other browsers and installed apps do not', () => {
  assert.equal(needsHomeScreen(iphone, 5, false), true);
  assert.equal(needsHomeScreen(ipad, 5, false), true, 'iPadOS reports a Mac with touch');
  assert.equal(needsHomeScreen(iphone, 5, true), false, 'already opened from the home screen');
  assert.equal(needsHomeScreen(ipad, 0, false), false, 'a real Mac');
  assert.equal(needsHomeScreen(android, 5, false), false);
});
