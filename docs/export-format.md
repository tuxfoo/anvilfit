# AnvilFit export format (version 1)

An account export is a ZIP file (`anvilfit-export-YYYY-MM-DD.zip`). Keep it private. It includes
unencrypted media, and comments can contain other people’s names and email addresses.

| File | Contents |
|---|---|
| `manifest.json` | `{"format": "anvilfit-export", "version": 1, "exportedAt": "<ISO-8601>", "recordCount": <n>}` |
| `settings.json` | The account's settings (profile, goals, time zone, HR zones, units). |
| `records.jsonl` | One record per line, in the sync format (`SyncRecord` in `core/.../sync/SyncModels.kt`): `id`, `kind`, `provenance` (`origin`, `hcRecordId`, `clientRecordId`), `startTime`, `endTime`, `payload`, `version`, `seq`, `updatedAt`, `updatedBy`. Payload shapes per kind are defined in `core/.../sync/Payloads.kt`. |
| `comments.jsonl` | Live comments stored for this member, including direct messages, one per line: `{id, recordId, author: {id, email, displayName} or null, mine, body (Markdown), photos, createdAt, voice, files, editedAt}`. For the record only: not imported (the coaches' accounts don't exist on another server). Optional. |
| `profile.jpg` | Optional square profile picture. Restored with settings, replacing the destination picture if present in the ZIP. |
| `photos/<media id>.jpg` | All photos stored for this account, including any awaiting cleanup. JPEG, metadata already stripped. Written after `records.jsonl`. Optional: older exports have none. |
| `personal-records.json` | Personal bests and efforts for reference. Recalculated from workouts on import. |
| `meal-plans.json` | The account's meal plans: a JSON array of `{id, plan: {name, description, days: [{meals: [{meal, items: [{name, amount, kcal, proteinG, carbsG, fatG}], note}], note}], weekdays}, createdBy, active, startDate, averageKcal, updatedAt}`. For the record; not imported. Optional. |
| `workouts.json` | The account's workouts: a JSON array of `{id, workout: {name, description, items: [{exerciseId, name, target: {sets, reps, weightKg, seconds, distanceM, restSeconds}, note}]}, equipment, updatedAt}` (weights in kg, distances in metres). For the record; not imported. Optional. |
| `programs.json` | The account's programs: a JSON array of `{id, program: {name, description, weeks: [{days: [{weekday, workoutId}], note, deload}], progression: {weightKg, everyWeeks}}, updatedAt}` (weekday: 1 = Monday; `progression` and `deload` only when set). For the record; not imported. Optional. |
| `food-favourites.jsonl` | Favourite foods, one per line in the record format above (kind `nutrition`; the payload is the food without photos, note or meal). Imported with food entries; one per barcode, or per name without one, at most 50. Optional. |
| `files/<id>.name` followed by `files/<id>.<extension>` | Sanitized UTF-8 filename and original bytes of each file uploaded by this account. Restored as private files after checking the content, size and quota. Optional. |
| `voice/<media id>.webm` | Voice notes stored in this account: in comments (`"voice": "<media id>"` in `comments.jsonl`) and group chats. Opus audio in WebM, rebuilt by the server so nothing but the audio is kept. For the record; not imported. Optional. |

Deleted records are omitted. Group chat text, bookings and sign-in details are outside this format.

On import, photo ids follow the same rule as record ids: kept when restoring into the account that owns them, otherwise a stable new id derived from (account, original id), and the records' `photos` lists are rewritten to match. Imported photos are decoded and re-encoded like any upload.

## Importing

1. `POST /api/v1/account/import/preview` with the zip as the body returns the categories in the file,
   with record counts and date ranges, plus whether settings are included. Nothing is imported.
2. `POST /api/v1/account/import?kinds=<kind,kind,...>&since=<YYYY-MM-DD>&settings=<true|false>&files=<true|false>` with
   the same ZIP imports the chosen record kinds from the start of `since` in the destination
   account’s time zone (all history if omitted). Settings replace the destination settings if
   selected. Only record photos referenced by accepted records (including unchanged ones) are imported.
   File import defaults to enabled and is independent of record dates. The preview includes a
   `files` count and the result includes `filesImported`. Repeating an import skips existing files.
   The account storage limit includes files, thumbnails and voice notes. A photo that won’t fit counts
   as rejected. The record keeps its photo ID so a repeat import can fill in the missing file.

Records keep their provenance. Health Connect data de-duplicates by
`(origin, hcRecordId)`. When the importing account already owns a record's ID (a restore), the ID is
kept. Otherwise a stable new ID is derived from the account and the original ID, so importing the same
file again uses the same IDs.

Newer export versions are refused by older servers.
