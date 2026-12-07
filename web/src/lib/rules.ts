// SPDX-License-Identifier: AGPL-3.0-or-later
import { api } from './api';

/** The server's community rules (markdown), agreed to before writing to other people. */
export interface CommunityRules { text: string; isDefault: boolean; changedAt: string | null }

export const loadRules = () => api.get<CommunityRules>('/community-rules');
export const acceptRules = () => api.post('/account/rules', {});
