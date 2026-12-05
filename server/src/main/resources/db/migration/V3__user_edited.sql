-- SPDX-License-Identifier: AGPL-3.0-or-later
-- Records from other apps that the user changed or deleted in AnvilFit. Later changes relayed from
-- the source app no longer overwrite them.
ALTER TABLE records ADD COLUMN user_edited BOOLEAN NOT NULL DEFAULT FALSE;
