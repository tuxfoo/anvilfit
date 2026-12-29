// SPDX-License-Identifier: AGPL-3.0-or-later
import { auth } from './api';
import { t, tx } from './i18n.svelte';

export interface StoredFile { id: string; name: string; type: string; size: number }

// XHR exposes upload progress. Files always belong to the signed-in uploader.
export function uploadFile(file: File, progress: (percent: number) => void, signal: AbortSignal) {
  return new Promise<StoredFile>((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    xhr.open('POST', '/api/v1/media/files?name=' + encodeURIComponent(file.name));
    xhr.setRequestHeader('Authorization', 'Bearer ' + auth.token);
    xhr.responseType = 'json';
    xhr.upload.onprogress = e => { if (e.lengthComputable) progress(Math.round(e.loaded / e.total * 100)); };
    xhr.onerror = () => reject(new Error(t('common.offline')));
    xhr.onabort = () => reject(new DOMException('Aborted', 'AbortError'));
    xhr.onload = () => {
      if (xhr.status === 201 && xhr.response?.id) return resolve(xhr.response);
      const code = xhr.response?.code ?? (xhr.status === 413 ? 'file_too_large' : '');
      const fallback = xhr.response?.error || t('files.failed');
      reject(new Error(code && xhr.response?.code ? tx('server.' + code, fallback, xhr.response.params) :
        xhr.status === 413 ? t('files.large') : fallback));
    };
    signal.addEventListener('abort', () => xhr.abort(), { once: true });
    xhr.send(file);
  });
}
