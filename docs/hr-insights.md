# Heart-rate feedback

The Heart rate page shows short, plain-language comments on the user's own heart rate
(`GET /api/v1/hr/insights`, `core/.../hr/HrInsights.kt`). It is wellness guidance, not medical advice:
the page says so, and readings far outside normal ranges suggest talking to a doctor.

## Inputs

- **Resting HR per day** for the last 28 days (resting heart rate records, averaged per local day).
  "This week" is the average of the last 7 days that have a value (at least 3 needed).
- **Age and sex** from Settings (birth date, sex). Without them, only the number is shown with a
  prompt to fill them in.
- **Zone time** in workouts of the last 7 days, using the user's zones (Settings).
- **Max HR** the zones use (the user's, or estimated from age: 208 − 0.7 × age).
- **Peak reading** of the last 28 days, and **raised readings outside workouts** in the last 7 days
  (the ⚠ markers on the chart).

## Rules

| Insight | When | Level |
|---|---|---|
| Resting HR above 100 | 7-day resting average > 100 bpm | Check with a doctor |
| Very low resting HR | < 40 bpm and fewer than 3 workouts this week | Check with a doctor |
| Resting HR band | otherwise, with age and sex: band from the table below | Good (athlete, excellent, good), Info (above average, average), Keep an eye on (below average, poor) |
| Resting HR is up | 7-day average ≥ 5 bpm above the 21 days before (≥ 7 days of baseline) | Keep an eye on |
| Resting HR is down | ≥ 3 bpm below that baseline | Good |
| Weekly activity | moderate (zones 2–3) + 2 × vigorous (zones 4–5) minutes ≥ 150 | Good; otherwise Info with the minutes left |
| Mostly hard | ≥ 3 workouts, ≥ 60 min, over half in zones 4–5 | Keep an eye on |
| Good easy base | ≥ 60 min, ≥ 60 % in zones 1–2 | Good |
| Zones may be too low | peak reading > max HR + 3 | Info (suggests updating max HR) |
| Raised HR outside workouts | ≥ 3 markers this week | Info |

The 150-minute figure is the widely published adult guideline (150–300 min moderate or 75–150 min
vigorous activity a week). "Mostly easy" training follows common endurance-coaching advice.

## Resting HR bands

Upper bound of each band in bpm (above "below average" is "poor"). This is the widely circulated
general-population resting heart-rate chart by age and sex; it describes how common a value is, not
whether it's healthy for a particular person.

**Men**

| Age | Athlete | Excellent | Good | Above avg | Average | Below avg |
|---|---|---|---|---|---|---|
| 18–25 | 55 | 61 | 65 | 69 | 73 | 81 |
| 26–35 | 54 | 61 | 65 | 70 | 74 | 81 |
| 36–45 | 56 | 62 | 66 | 70 | 75 | 82 |
| 46–55 | 57 | 63 | 67 | 71 | 76 | 83 |
| 56–65 | 56 | 61 | 67 | 71 | 75 | 81 |
| 65+ | 55 | 61 | 65 | 69 | 73 | 79 |

**Women**

| Age | Athlete | Excellent | Good | Above avg | Average | Below avg |
|---|---|---|---|---|---|---|
| 18–25 | 60 | 65 | 69 | 73 | 78 | 84 |
| 26–35 | 59 | 64 | 68 | 72 | 76 | 82 |
| 36–45 | 59 | 64 | 69 | 73 | 78 | 84 |
| 46–55 | 60 | 65 | 69 | 73 | 77 | 83 |
| 56–65 | 59 | 64 | 68 | 73 | 77 | 83 |
| 65+ | 59 | 64 | 68 | 72 | 76 | 84 |

## Not yet

Sleep heart rate trends, HRV, recovery after workouts (HR drop in the first minute), and feedback
for coaches across their members.
