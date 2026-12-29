// SPDX-License-Identifier: AGPL-3.0-or-later
import { assert, test } from './testSupport';
import { loadInlinePhotos } from './inlinePhotos';

function picture(id: string) {
  const img = { src: '', removeAttribute() { this.src = ''; } };
  const item = { dataset: { photo: id }, querySelector: () => img, classList: { remove() {} } };
  const root = { querySelectorAll: () => [item], contains: (child: unknown) => child === img } as unknown as HTMLElement;
  return { root, img };
}

test('inline pictures require attachment metadata, including in editors without attachments', () => {
  const { root } = picture('route');
  for (const photos of [undefined, [], ['map']]) {
    loadInlinePhotos(root, photos, () => { throw Error('Unexpected photo request'); })();
  }
});

test('blob URLs are revoked both before and after the photo request settles', async () => {
  const revoke = URL.revokeObjectURL;
  const revoked: string[] = [];
  URL.revokeObjectURL = (url) => { revoked.push(url); };
  try {
    const { root, img } = picture('route');
    const old = loadInlinePhotos(root, ['route'], async () => 'blob:old');
    old();
    await Promise.resolve();
    assert.equal(img.src, '');
    assert.deepEqual(revoked, ['blob:old']);
    const current = loadInlinePhotos(root, ['route'], async () => 'blob:current');
    await Promise.resolve();
    assert.equal(img.src, 'blob:current');
    current();
    assert.equal(img.src, '');
    assert.deepEqual(revoked, ['blob:old', 'blob:current']);
  } finally { URL.revokeObjectURL = revoke; }
});
