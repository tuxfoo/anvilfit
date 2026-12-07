// SPDX-License-Identifier: AGPL-3.0-or-later
import { mount } from 'svelte';
import './app.css';
import App from './App.svelte';

import { initLanguage } from './lib/i18n.svelte';
import { sharePushText } from './lib/push';

// The service worker words push notifications; it learns the language from the page.
addEventListener('anvilfit:language', () => { sharePushText().catch(() => {}); });
initLanguage().finally(() => mount(App, { target: document.getElementById('app')! }));
