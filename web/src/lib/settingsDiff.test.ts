// SPDX-License-Identifier: AGPL-3.0-or-later
import { assert, test } from './testSupport';
import { settingsDiff } from './settingsDiff';

test('independent copies and reordered properties are unchanged', () => {
  const fasting = { enabled: true, goalHours: 16 };
  const loaded = { fasting, equipment: [{ kind: 'barbell', weightsKg: [10, 20] }] };
  assert.deepEqual(settingsDiff(loaded, { ...structuredClone(loaded), fasting: { goalHours: 16, enabled: true } }), {});
});

test('a nested edit replaces just its top-level field and omitted fields stay untouched', () => {
  const loaded = { timeZone: 'UTC', fasting: { enabled: true, goalHours: 16 }, maxHrOverride: 160 };
  const fasting = { ...loaded.fasting, enabled: false };
  assert.deepEqual(settingsDiff(loaded, { fasting, maxHrOverride: 180 }), { fasting, maxHrOverride: 180 });
  assert.deepEqual(settingsDiff({ fasting }, { fasting: loaded.fasting }), { fasting: loaded.fasting });
});

test('explicit and undefined clears survive JSON, already empty values are untouched', () => {
  const changes = settingsDiff({ goalWeightKg: 75, maxHrOverride: 180, profile: null },
    { goalWeightKg: undefined, maxHrOverride: null, profile: undefined, language: null });
  assert.deepEqual(JSON.parse(JSON.stringify(changes)), { goalWeightKg: null, maxHrOverride: null });
  assert.deepEqual(settingsDiff({ goalWeightKg: null }, { goalWeightKg: 75 }), { goalWeightKg: 75 });
});
