// SPDX-License-Identifier: AGPL-3.0-or-later
import { api } from './api';
import { t } from './i18n.svelte';

/** The server's community rules (markdown), agreed to before writing to other people. */
export interface CommunityRules { text: string; isDefault: boolean; changedAt: string | null }

/** The server's rules; its default text is shown in the reader's language (the same words in English). */
export const loadRules = () => api.get<CommunityRules>('/community-rules')
  .then((r) => (r.isDefault ? { ...r, text: t('rules.defaultText') } : r));
export const acceptRules = () => api.post('/account/rules', {});
