-- SPDX-License-Identifier: AGPL-3.0-or-later
-- The latest version of a record as its source app (via Health Connect) sent it, kept even after the
-- user edits the record in AnvilFit, so the edit can be undone ("revert to the app's version").
-- {"startTime": ..., "endTime": ..., "payload": {...}, "deleted": false}
ALTER TABLE records ADD COLUMN source_version JSONB;

-- Records nobody has edited are still what the source sent. Edited ones before this: unknown.
UPDATE records SET source_version = jsonb_build_object(
    'startTime', to_char(start_time AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
    'endTime', CASE WHEN end_time IS NULL THEN NULL ELSE to_char(end_time AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"') END,
    'payload', payload, 'deleted', deleted)
WHERE origin <> 'anvilfit' AND origin NOT LIKE 'import:%' AND NOT user_edited;
