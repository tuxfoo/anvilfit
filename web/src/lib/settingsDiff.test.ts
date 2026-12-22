// SPDX-License-Identifier: AGPL-3.0-or-later
import { assert, test } from './testSupport';
import { emailChange, settingsDiff } from './settingsDiff';

test('independent copies and reordered properties are unchanged', () => {
  const fasting = { enabled: true, goalHours: 16 };
  const loaded = { fasting, equipment: [{ kind: 'barbell', weightsKg: [10, 20] }] };
  assert.deepEqual(settingsDiff(loaded, { ...structuredClone(loaded), fasting: { goalHours: 16, enabled: true } }), { set: {}, merge: {} });
});

test('a nested edit sends just its own field, and omitted fields stay untouched', () => {
  const loaded = { timeZone: 'UTC', fasting: { enabled: true, goalHours: 16 }, maxHrOverride: 160 };
  assert.deepEqual(settingsDiff(loaded, { fasting: { enabled: false, goalHours: 16 }, maxHrOverride: 180 }),
    { set: { maxHrOverride: 180 }, merge: { fasting: { enabled: false } } });
  // Something that wasn't there yet is sent whole.
  assert.deepEqual(settingsDiff({}, { fasting: loaded.fasting }), { set: { fasting: loaded.fasting }, merge: {} });
});

test('explicit and undefined clears survive JSON, already empty values are untouched', () => {
  const changes = settingsDiff({ goalWeightKg: 75, maxHrOverride: 180, profile: null },
    { goalWeightKg: undefined, maxHrOverride: null, profile: undefined, language: null });
  assert.deepEqual(JSON.parse(JSON.stringify(changes)), { set: { goalWeightKg: null, maxHrOverride: null }, merge: {} });
  assert.deepEqual(settingsDiff({ goalWeightKg: null }, { goalWeightKg: 75 }), { set: { goalWeightKg: 75 }, merge: {} });
});

test('email mode changes leave exclusions untouched without reading settings', async () => {
  const change = await emailChange({ mode: 'daily' }, async () => { throw new Error('unexpected read'); });
  assert.deepEqual(change, { merge: { email: { mode: 'daily' } } });
});

test('email kind changes preserve other exclusions from the latest settings and omit mode', async () => {
  const readOff = async () => ['futureKind', 'tasks'];
  assert.deepEqual(await emailChange({ kind: 'tasks', on: true }, readOff),
    { merge: { email: { off: ['futureKind'] } } });
  assert.deepEqual(await emailChange({ kind: 'comments', on: false }, readOff),
    { merge: { email: { off: ['futureKind', 'tasks', 'comments'] } } });
});
