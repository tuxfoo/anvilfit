// SPDX-License-Identifier: AGPL-3.0-or-later
import { auth, checkSession } from './api';
import { t, tx } from './i18n.svelte';

export interface StoredFile { id: string; name: string; type: string; size: number }

// XHR exposes upload progress. Files always belong to the signed-in uploader.
export function uploadFile(file: File, progress: (percent: number) => void, signal: AbortSignal) {
  return new Promise<StoredFile>((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    const token = auth.token;
    const path = '/media/files?name=' + encodeURIComponent(file.name);
    xhr.open('POST', '/api/v1' + path);
    if (token) xhr.setRequestHeader('Authorization', 'Bearer ' + token);
    xhr.responseType = 'json';
    xhr.upload.onprogress = e => { if (e.lengthComputable) progress(Math.round(e.loaded / e.total * 100)); };
    xhr.onerror = () => reject(new Error(t('common.offline')));
    xhr.onabort = () => reject(new DOMException('Aborted', 'AbortError'));
    xhr.onload = () => {
      checkSession(xhr.status, token, path);
      if (xhr.status === 201 && xhr.response?.id) return resolve(xhr.response);
      const code = xhr.response?.code;
      const fallback = xhr.response?.error || t('files.failed');
      reject(new Error(code ? tx('server.' + code, fallback, xhr.response.params) :
        xhr.status === 413 ? t('files.large') : fallback));
    };
    const abort = () => xhr.abort();
    signal.addEventListener('abort', abort, { once: true });
    xhr.onloadend = () => signal.removeEventListener('abort', abort);
    xhr.send(file);
  });
}
