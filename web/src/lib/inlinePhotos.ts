// SPDX-License-Identifier: AGPL-3.0-or-later
import { t } from './i18n.svelte';

/** One render owns its blob URLs. Only attachment metadata grants permission to load. */
export function loadInlinePhotos(root: HTMLElement, photos: readonly string[] | undefined, load: (id: string) => Promise<string>) {
  const urls = new Map<HTMLImageElement, string>();
  let live = true;
  for (const item of root.querySelectorAll<HTMLElement>('figure.inline-photo[data-photo], .photo-chip[data-photo]')) {
    const id = item.dataset.photo;
    const img = item.querySelector('img');
    if (!img) continue;
    img.removeAttribute('src');
    if (!id || !photos?.includes(id)) continue;
    const alt = img.alt;
    item.classList.remove('missing');
    load(id).then((url) => {
      if (!live || !root.contains(img)) { URL.revokeObjectURL(url); return; }
      urls.set(img, url);
      img.src = url;
    }, () => {
      if (!live) return;
      item.classList.add('missing');
      img.alt = alt || t('photos.notAvailable');
    });
  }
  return () => {
    live = false;
    for (const [img, url] of urls) {
      img.removeAttribute('src');
      URL.revokeObjectURL(url);
    }
  };
}
