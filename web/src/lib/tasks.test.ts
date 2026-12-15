// SPDX-License-Identifier: AGPL-3.0-or-later
import { assert, test } from './testSupport';
import { parseResult, resultInput, type Measure } from './tasks';

test('task results parse decimal commas, elapsed time and imperial inputs', () => {
  const time: Measure = { kind: 'time', better: 'lower' };
  assert.equal(parseResult(time, '1:02:03,5', 'METRIC'), 3723.5);
  assert.equal(parseResult(time, '1::2', 'METRIC'), null);
  const distance: Measure = { kind: 'distance', better: 'higher' };
  assert.equal(parseResult(distance, '1', 'IMPERIAL'), 1609.344);
  assert.equal(resultInput(distance, 1609.344, 'IMPERIAL'), '1');
  assert.equal(parseResult(distance, '-1', 'METRIC'), null);
  assert.equal(parseResult({ kind: 'weight', better: 'higher' }, '100', 'IMPERIAL'), 45.359237);
});
