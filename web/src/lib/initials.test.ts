import { assert, test } from './testSupport';
import { initials } from './initials';

test('initials: first letter of the first two words', () => {
  assert.equal(initials('sam jones'), 'SJ');
  assert.equal(initials('  Sam  '), 'S');
  assert.equal(initials('Ann Bea Cole'), 'AB');
});

test('initials: punctuation and emoji are skipped', () => {
  assert.equal(initials('Sam (demo coach)'), 'SD');
  assert.equal(initials('(Sam)'), 'S');
  assert.equal(initials('“Jo” O\'Neil'), 'JO');
  assert.equal(initials('🏋 Sam'), 'S');
  assert.equal(initials('— ()'), '?');
  assert.equal(initials(''), '?');
});

test('initials: non-Latin letters', () => {
  assert.equal(initials('élodie zoë'), 'ÉZ');
});
