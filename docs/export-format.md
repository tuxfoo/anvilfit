# AnvilFit export format (version 1)

An account export is a zip file (`anvilfit-export-YYYY-MM-DD.zip`) with three entries:

| File | Contents |
|---|---|
| `manifest.json` | `{"format": "anvilfit-export", "version": 1, "exportedAt": "<ISO-8601>", "recordCount": <n>}` |
| `settings.json` | The account's settings (profile, goals, time zone, HR zones, units). |
| `records.jsonl` | One record per line, in the sync format (`SyncRecord` in `core/.../sync/SyncModels.kt`): `id`, `kind`, `provenance` (`origin`, `hcRecordId`, `clientRecordId`), `startTime`, `endTime`, `payload`, `version`, `seq`, `updatedAt`, `updatedBy`. Payload shapes per kind are defined in `core/.../sync/Payloads.kt`. |

Deleted records are not exported.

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
