# Health Connect → AnvilFit mapping

How each Health Connect record type is stored in AnvilFit. Every imported record keeps:

- `origin`: the HC `metadata.dataOrigin.packageName` (e.g. `dev.tuxfoo.forge`)
- `hcRecordId`: the HC `metadata.id`. Imports are idempotent on `(origin, hcRecordId)`.
- `clientRecordId`: the HC `metadata.clientRecordId`, if set. Records AnvilFit writes back to HC use
  `anvilfit:<uuid>` so they're recognised when read back.
- `deviceType` / `deviceModel`, when present.

Records imported from HC are editable in AnvilFit (decided 2026-12-06). Health Connect only lets the app that wrote a record change it, so the edit (or deletion) is kept in AnvilFit and the record is marked `userEdited`. The phone's importer sends what it reads from HC with `fromSource = true`; the server ignores source changes to a `userEdited` record, so a re-import never undoes the edit or brings back a deleted entry. Provenance never changes: the record still says which app it came from, and the UI shows "edited". (Later: a "revert to the source app's version" action, which needs the latest source payload kept alongside.)

Edits and deletes made in HC by the origin app are picked up through HC change tokens (`getChanges`)
and relayed with `fromSource = true`; they apply unless the user has edited that record in AnvilFit.

| HC record | AnvilFit model (`core`) | Notes |
|---|---|---|
| `HeartRateRecord` (series) | `HeartRateSample` (one per sample) | Flattened. Identical timestamps from different origins are collapsed when building the timeline. |
| `RestingHeartRateRecord` | `RestingHeartRate` | One value per measurement time. |
| `HeartRateVariabilityRmssdRecord` | `HrvSample` | Phase 2. |
| `StepsRecord` (interval) | `StepsInterval` | Steps for a session = steps in intervals overlapping the session window (pro-rated by overlap). |
| `ExerciseSessionRecord` | `ExerciseSession` | Includes the exercise type, title, start and end. |
| `ExerciseRoute` (on a session) | `RoutePoint` list on the session | Needs HC's separate route consent. Never shared with gym accounts by default. |
| `ActiveCaloriesBurnedRecord` | `CaloriesInterval(kind = ACTIVE)` | Attached to the session whose window it falls in. |
| `TotalCaloriesBurnedRecord` | `CaloriesInterval(kind = TOTAL)` | Stored and shown on the session, but **not** added to daily energy (BMR already covers resting energy). |
| `DistanceRecord` | `DistanceInterval` | Summed per session. |
| `ElevationGainedRecord` | `ElevationInterval` | Summed per session. |
| `SleepSessionRecord` | `SleepSession` (+ stages) | |
| `WeightRecord` | `BodyMeasurement(type = WEIGHT)` | Becomes an automated check-in. |
| `BodyFatRecord` | `BodyMeasurement(type = BODY_FAT_PCT)` | Automated check-in. |
| `LeanBodyMassRecord` | `BodyMeasurement(type = LEAN_MASS)` | Used by Katch-McArdle BMR. |
| `BoneMassRecord` | `BodyMeasurement(type = BONE_MASS)` | |
| `BodyWaterMassRecord` | `BodyMeasurement(type = BODY_WATER_MASS)` | |
| `BasalMetabolicRateRecord` | `BodyMeasurement(type = BMR)` | Shown, not used as "measured BMR" unless the user opts in. |
| `NutritionRecord` | `NutritionEntry` | Name, `mealType` (BREAKFAST/LUNCH/DINNER/SNACK/UNKNOWN), energy, and every HC nutrient (macros, fats, minerals, vitamins, caffeine). The field list, units and HC property names are in `core/.../model/Nutrients.kt` (`NutrientCatalog`), also served at `GET /api/v1/meta/nutrients`. Unknown values go in `other`. From Chompass today. AnvilFit-only fields (not written to HC): `servings`, `servingSize`, `note` (Markdown), `timeUnknown`, `photos`. |
| `HydrationRecord` | `HydrationEntry` | Also writable back to HC (opt-in). |

## Import file formats (not HC)

GPX, KML, KMZ, TCX, FIT and GeoJSON imports create an `ExerciseSession` with `origin = "import:<format>"`.
They are editable, because AnvilFit owns them.
