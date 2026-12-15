// SPDX-License-Identifier: AGPL-3.0-or-later
import { assert, test } from './testSupport';
import { convert, detailText, format } from './vitals';

test('pressure and glucose use the precision of the displayed units (VitalsTest)', () => {
  assert.equal(format({ type: 'BLOOD_PRESSURE', value: 122, value2: 79.4 }, 'METRIC'), '122/79 mmHg');
  const glucose = { type: 'BLOOD_GLUCOSE', value: 5.4 } as const;
  assert.equal(format(glucose, 'METRIC'), '5.4 mmol/L');
  assert.equal(format(glucose, 'IMPERIAL'), '97 mg/dL');
  assert.equal(convert('BLOOD_GLUCOSE', 1, 'IMPERIAL'), 18.016);
  assert.equal(format({ type: 'HRV_RMSSD', value: 40 }, 'IMPERIAL'), '40 ms');
});

test('only absolute temperatures take the Fahrenheit offset', () => {
  assert.equal(format({ type: 'BODY_TEMPERATURE', value: 37 }, 'IMPERIAL', false), '98.6');
  assert.equal(convert('BASAL_BODY_TEMPERATURE', 0, 'IMPERIAL'), 32);
  const delta = { type: 'SKIN_TEMPERATURE_DELTA', value: 0.3, details: { baseline: '33.1', location: 'GENERAL' } } as const;
  assert.equal(format(delta, 'IMPERIAL'), '+0.5 °F');
  assert.equal(format({ ...delta, value: -0.3 }, 'METRIC'), '-0.3 °C');
  assert.equal(detailText(delta), '');
});
