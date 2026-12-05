# Health Connect → AnvilFit mapping

How each Health Connect record type is stored in AnvilFit. Every imported record keeps:

- `origin`: the HC `metadata.dataOrigin.packageName` (e.g. `dev.tuxfoo.forge`)
- `hcRecordId`: the HC `metadata.id`. Imports are idempotent on `(origin, hcRecordId)`.
- `clientRecordId`: the HC `metadata.clientRecordId`, if set. Records AnvilFit writes back to HC use
  `anvilfit:<uuid>` so they're recognised when read back.
- `deviceType` / `deviceModel`, when present.

Records imported from HC are **read-only** in AnvilFit, because the origin app owns them. Edits and
deletes made in HC are picked up through HC change tokens (`getChanges`).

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
| `NutritionRecord` | `NutritionEntry` | Name, `mealType` (BREAKFAST/LUNCH/DINNER/SNACK/UNKNOWN), energy, protein, total carbohydrate, total fat, dietary fibre, sugar, saturated/trans/mono/polyunsaturated fat, cholesterol, sodium, potassium, calcium, iron, vitamin A (µg), vitamin C, caffeine. Any other HC nutrient goes in `other` keyed by its HC field name, in grams (energy fields in kcal). From Chompass today. |
| `HydrationRecord` | `HydrationEntry` | Also writable back to HC (opt-in). |

## Import file formats (not HC)

GPX, KML, KMZ, TCX, FIT and GeoJSON imports create an `ExerciseSession` with `origin = "import:<format>"`.
They are editable, because AnvilFit owns them.
