// SPDX-License-Identifier: AGPL-3.0-or-later
import { assert, test } from './testSupport';
import { looksLikeBarcode } from './barcode';

test('the website screens length and digits, leaving check digits to the server', () => {
  for (const code of ['1234-5670', '1234 5671', '001234567890', '0012345678901', '00123456789012']) {
    assert.equal(looksLikeBarcode(code), true);
  }
  for (const code of ['1234567', '123456789012345', '1234567X', '---']) assert.equal(looksLikeBarcode(code), false);
});
