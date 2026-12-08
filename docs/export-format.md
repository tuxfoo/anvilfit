# AnvilFit export format (version 1)

An account export is a zip file (`anvilfit-export-YYYY-MM-DD.zip`) with three entries:

| File | Contents |
|---|---|
| `manifest.json` | `{"format": "anvilfit-export", "version": 1, "exportedAt": "<ISO-8601>", "recordCount": <n>}` |
| `settings.json` | The account's settings (profile, goals, time zone, HR zones, units). |
| `records.jsonl` | One record per line, in the sync format (`SyncRecord` in `core/.../sync/SyncModels.kt`): `id`, `kind`, `provenance` (`origin`, `hcRecordId`, `clientRecordId`), `startTime`, `endTime`, `payload`, `version`, `seq`, `updatedAt`, `updatedBy`. Payload shapes per kind are defined in `core/.../sync/Payloads.kt`. |
| `comments.jsonl` | Comment threads on this account's workouts and food, one per line: `{id, recordId, author: {id, email, displayName} or null, mine, body (Markdown), photos, createdAt, editedAt}`. For the record only: not imported (the coaches' accounts don't exist on another server). Optional. |
| `photos/<media id>.jpg` | Photos the records and comments refer to (payload `"photos": ["<media id>", …]`). JPEG, metadata already stripped. Written after `records.jsonl`. Optional: older exports have none. |
| `meal-plans.json` | The account's meal plans: a JSON array of `{id, plan: {name, description, days: [{meals: [{meal, items: [{name, amount, kcal, proteinG, carbsG, fatG}], note}], note}], weekdays}, createdBy, active, startDate, averageKcal, updatedAt}`. For the record; not imported. Optional. |
| `workouts.json` | The account's workouts: a JSON array of `{id, workout: {name, description, items: [{exerciseId, name, target: {sets, reps, weightKg, seconds, distanceM, restSeconds}, note}]}, equipment, updatedAt}` (weights in kg, distances in metres). For the record; not imported. Optional. |
| `programs.json` | The account's programs: a JSON array of `{id, program: {name, description, weeks: [{days: [{weekday, workoutId}], note, deload}], progression: {weightKg, everyWeeks}}, updatedAt}` (weekday: 1 = Monday; `progression` and `deload` only when set). For the record; not imported. Optional. |
| `food-favourites.jsonl` | Favourite foods, one per line in the record format above (kind `nutrition`; the payload is the food without photos, note or meal). Imported with food entries; one per barcode, or per name without one, at most 50. Optional. |
| `voice/<media id>.webm` | Voice notes stored in this account: in comments (`"voice": "<media id>"` in `comments.jsonl`) and group chats. Opus audio in WebM, rebuilt by the server so nothing but the audio is kept. For the record; not imported. Optional. |

Deleted records are not exported.

On import, photo ids follow the same rule as record ids: kept when restoring into the account that owns them, otherwise a stable new id derived from (account, original id), and the records' `photos` lists are rewritten to match. Imported photos are decoded and re-encoded like any upload.

## Importing

1. `POST /api/v1/account/import/preview` with the zip as the body returns the categories in the file,
   with record counts and date ranges, plus whether settings are included. Nothing is imported.
2. `POST /api/v1/account/import?kinds=<kind,kind,...>&since=<YYYY-MM-DD>&settings=<true|false>` with
   the same zip imports the chosen categories from `since` onwards (all history if omitted).

Records keep their provenance, so Health Connect data stays read-only and de-duplicates by
`(origin, hcRecordId)`. When the importing account already owns a record's ID (a restore), the ID is
kept. Otherwise a stable new ID is derived from the account and the original ID, so importing the same
file again changes nothing.

Newer export versions are refused by older servers.
