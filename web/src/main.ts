// SPDX-License-Identifier: AGPL-3.0-or-later
import { mount } from 'svelte';
import './app.css';
import App from './App.svelte';

import { initLanguage, t } from './lib/i18n.svelte';
import { sharePushText } from './lib/push';

// The service worker words push notifications; it learns the language from the page.
addEventListener('anvilfit:language', () => { sharePushText().catch(() => {}); });
initLanguage().catch(() => { /* English is bundled. */ })
  .then(() => mount(App, { target: document.getElementById('app')! }))
  .catch(() => {
    const app = document.getElementById('app')!;
    const reload = document.createElement('button');
    reload.textContent = t('common.reload');
    reload.onclick = () => location.reload();
    app.replaceChildren(t('common.updated'), reload);
  });
