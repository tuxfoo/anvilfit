
# AnvilFit (formerly the "Librefitness" working title)

Goal:  Create a privacy first fitness and health app simular to SparkyFitness but with a less restrictive license - it should allow commercial use and respect the user's freedom and privacy.

* Easy to self-host (docker) but also scalable (IaC/terraform deployment)
* Nutrition, strength, sleep, fasting, cycle & meds in one place
* Full history & custom date-range reports
* Family sharing with granular permissions
* CSV import & free data export
* Meal plans
* Secure

* Have some of the same features as Everfit as long as they do not conflict with our goals(Everfit is what my Gym sometimes uses but I was less than impressed with it.)
* Gym Portal - Setup admins, coaches, and users.

Mobile App(Just Android for now):
* The Android app should have no google play dependencies and work on a de-googled phone such as GrapheneOS
* Should be able to connect to multiple portals - For example; the user might be self-hosting but then their Gym sends them an invite - we should give the user the option of sharing data to multiple portals but the user should be able to control what data is shared with each one.
* Read data from Health Connect
* Keep an iPhone app possible (Apple HealthKit). We won't build one now (no iPhone to test on), but nothing in the server, sync protocol or data model may assume Android. See §4 "iOS readiness".

---

# Planning (draft 1, 2026-12-05)

## 0. Ground rules: licensing and clean-room

- **SparkyFitness is not open source.** Its license is non-commercial only, and derivative works inherit that restriction. **No Sparky code, SQL migrations, UI assets or translations may be copied, ported or "adapted".** Use Sparky only as a *user* would: its public docs and its behaviour as a reference for which features we need. Formulas from published science (Mifflin-St Jeor, Katch-McArdle, energy balance) belong to nobody, but we write our own implementations and cite the papers, not Sparky.
  - Keep a `docs/clean-room.md` that records where each feature's design came from (papers, HC docs, our own notes).
  - Don't let AI agents read Sparky source while they write AnvilFit code. Docs only.
- **wger is AGPL-3.0.** We can reuse its code only if our component is also AGPL. Its exercise database is CC-BY-SA, so we can import it with attribution whatever license we choose.
- **License: AGPL-3.0 (decided 2026-12-05).** The options that were considered, all of which allow commercial use:
  - **AGPL-3.0 (recommended for the server):** commercial use is allowed, but a gym or SaaS that modifies it must share its changes. This fits "respect the user's freedom", and it lets us borrow from wger and OpenVitals (both AGPL).
  - **Apache-2.0:** the most permissive option. Anyone, including Everfit-style vendors, can ship closed forks.
  - A middle path: AGPL server plus Apache-2.0 mobile app and API client/SDK, so others can build integrations freely.

## 1. My data flow today (the primary use case to replace)

| Source app | Device / input | Writes to Health Connect |
|---|---|---|
| ScaleLauncher | Smart scale | Weight, BodyFat, LeanBodyMass, BoneMass, BodyWaterMass, BMR |
| Chompass | Food logging | Nutrition (and Hydration?) |
| Gravel | Pebble Time 2 (all day) | HeartRate, Steps, RestingHeartRate, Sleep |
| Iron | Daily runs, walks, hikes (GPS) | ExerciseSession (+route), HeartRate, ActiveCalories, Distance, Elevation. Steps writing is **disabled** |
| Forge | Group fitness classes | ExerciseSession, HeartRate, ActiveCalories, TotalCalories |

SparkyFitness then reads Health Connect and provides the dashboard and the **calorie goal**. I use Sparky's goal rather than Chompass's.

### How sources combine
- **Heart rate is one continuous timeline.** Gravel's all-day stream is the baseline. Workout sessions (Iron, Forge) and sleep sessions are **overlays on that timeline**, not separate HR series. If two apps happen to write a sample at the same timestamp, keep one. Zone colouring applies inside workout windows. (See §2a for the view.)
- **Steps for an exercise** are taken from the day's step records that fall inside the session's time window (Gravel today). Iron doesn't write steps.
- **Steps from several apps are not added together** (Dec 2026). Health Connect hands over every app's step records, and the phone, Gadgetbridge and Gravel can all count the same walk: on a real export, adding them up gave a median 1.8× (up to 2.7×) the best single app on days with more than one source. Each app's steps are spread over hour slices and each hour takes the highest app; that lands at about 1.04× the best single app, the extra being hours one app missed (watch off the wrist) that the other caught. Distance works the same way, and **Walked & ran** on Today uses distance records plus walks' and runs' own distance, leaving out rides, swims and rows.
- **A night can come in pieces** (Dec 2026). Some watches close a sleep session when you stir and open a new one: on a real export nights came as a median of 2 sessions (up to 4) with gaps of about half an hour, sometimes overlapping. Pieces up to 90 minutes apart are one night; overlapping time counts once (`SleepNights` on the server and phone, the same rule in the web's Sleep page). Showing only the longest piece had shown about 60 % of the night.
- **Calories:** each session carries its own active and total calories, and sessions don't overlap. The only rule needed is at the *day* level: daily energy = BMR + the sessions' **active** calories. A session's *total* calories already include resting energy for its duration, so we don't add session totals on top of BMR.
- Every ingested record keeps `data_origin` (the HC package name), the HC record id and `client_record_id`. That lets re-imports be idempotent and lets us show which app a number came from.

## 2. Calorie goal engine (parity with what I use Sparky for)

This is the feature that keeps me on Sparky, so it needs to be as good or better from day one. Our own implementation:

- **BMR:** Mifflin-St Jeor by default. Use Katch-McArdle when a recent lean-mass reading exists (ScaleLauncher provides it). Use measured BMR if the user enters one.
- **Adaptive TDEE:** estimate expenditure from logged intake plus the *trend* in weight, not raw daily weights. Smooth weight with an EWMA or Kalman filter to absorb water swings. Assume ~7,700 kcal per kg of tissue (configurable). Use rolling windows of 14 to 28 days. Before there's enough data, fall back to BMR × activity factor. Move gradually (cap the daily change) so the target doesn't jump around.
  - Only use days marked "complete" (the food log was finished) so partial logging doesn't pull TDEE down. Offer a "complete day" toggle, and later infer it automatically.
- **Goal modes:** maintain, lose or gain at a weekly rate (kg/week or % of body weight per week), and recomposition.
- **Activity handling modes:** Adaptive (activity already sits in the TDEE, so don't add it back), Dynamic (add active calories back), Percentage earn-back (e.g. 50% to absorb device over-estimates), and Device projection (project today's TotalCalories to midnight).
  - Active calories come from the sessions as described in §1.
- **Safety floor:** never below max(estimated RMR, a configurable clinical minimum) unless the user explicitly disables it. Show why a target was clamped.
- **Calorie cycling / weekly plans:** higher on training days, lower on rest days, with the weekly total kept the same.
- **Explainability:** every target shows its breakdown (BMR → TDEE → goal adjustment → floor → cycling). That transparency is what makes the number trustworthy.
- The engine is a **pure, deterministic library** (inputs: weight series, intake series, activity series, settings → output: targets plus a breakdown) with extensive unit tests and golden fixtures. It runs on both the server and the phone (see §4).
- *Later:* publish the goal somewhere Chompass can read it. Health Connect has no "goal" record type, so this needs a small API or an intent. Low priority.

## 2a. Heart rate analytics (Phase 1)

What Sparky's HR view does well, built our own way:
- **Timeline** with ranges 24H / 3D / 7D / All. Full detail for short ranges, downsampled (min/avg/max per bucket) for long ones.
- **Stat cards:** resting HR (period average), peak HR, average HR, and the number of recorded workouts with HR.
- **Overlays:** sleep sessions as shaded bands with start and end times. Workout sessions as bands labelled with type (Running, Strength, Yoga...), with the HR line coloured by zone inside them.
- **Resting HR baseline** drawn as a dashed line.
- **"Elevated outside exercise" markers:** HR spikes that don't fall inside any workout window.
- **Zones:** 5 zones as % of max HR. Max HR comes from age by default, and the user can override it, or use HR reserve (Karvonen) zones with resting HR.
- Tap a workout band to open that session (HR, zones, calories, distance, elevation, route map). **Sleep bands too:** clicking a sleep session in the chart opens it (stages, duration, HR during sleep). *(Requested 2026-12-06. Done (web): click a workout or sleep band; the same items are also buttons in "Workouts/Sleep in this period". Stages show when the source sent them.)*
- **Heart-rate feedback:** plain-language comments on the user's own numbers, taking age (and sex, if given) into account. For example: "Your resting HR of 48 is in the athletic range for your age", "Resting HR has risen 6 bpm over two weeks: often a sign of poor sleep, illness or overtraining", "Most of this week's training was in zone 2". Shown on the Heart rate page. Wellness guidance, not medical advice: it says so and suggests seeing a doctor for readings far outside normal ranges. Rules are written by us from public reference ranges and documented. *(Requested 2026-12-06. Done (web + API): resting HR band by age and sex, resting trend, weekly minutes, hard/easy balance, max HR check, raised HR outside workouts; rules in docs/hr-insights.md.)*
- **Open workouts from everywhere:** a workout or sleep session opens its detail view wherever it's listed (Today, "Workouts in this period" on Heart rate, the chart, Log, a coach's member view), not only from Log. *(Requested 2026-12-06. Done (web): Today, Heart rate list and chart, Log, notifications; `GET /records/{id}`.)*

## 3. Feature scope (from the goals above, grouped)

**Dedicated apps first, built-in basics for everyone else.** Apps made for one job will always do it better than one app that tries to do everything: Iron and Forge work with my watch and the way I train, and Chompass has things like working out a meal's macros from a photo. AnvilFit doesn't try to replace them. It brings their data together through Health Connect, and that stays the main path. But many members won't use other fitness apps, so AnvilFit also has standard, solid built-in versions of the everyday tasks (logging food with a barcode scan, water, weight, workouts by hand) that work fully on their own. Entries from a dedicated app and entries made in AnvilFit are treated the same, each labelled with where it came from.

**Personal tracking**
- Dashboard: today (calories in, out and target, macros, steps, HR, resting HR, sleep, sessions) plus trend charts.
- Nutrition: **decided: I keep logging in Chompass** (it's better at food than AnvilFit will be, e.g. macros from a meal photo) and AnvilFit ingests HC Nutrition. Built-in food logging, barcode scanning included, is for members who don't use a food app.
  - **Food log by meal:** entries are grouped into Breakfast, Lunch, Dinner and Snacks using HC's `mealType`. Entries without one are grouped by time of day (`MealType.forTime`). Each entry shows kcal, protein, carbs, fat, fibre and sugar; each meal and the day show totals, and the day compares against the calorie target (and macro targets once added).
  - **Food entry details:** photos (up to 10 per entry), a Markdown note (safe subset, rendered in the diary), servings with serving size, and an optional clock time: "Clear" logs the entry for the day and meal only (`timeUnknown`; stored at the meal's typical time). "Now" sets today's date and time.
  - **Photos (any record):** `POST /api/v1/media` decodes and re-encodes the upload (turned upright from EXIF orientation, max 2048 px, 320 px thumbnail, all metadata including GPS dropped). Records list them in `payload.photos`. Only the owner can read them (`GET /api/v1/media/{id}`). Photos no live record uses are deleted after 24 hours. Included in account export/import. Encrypted at rest (AES-256-GCM, key file outside the database: `ANVILFIT_MEDIA_KEY_FILE`, created on first start; photos stored before encryption was turned on are encrypted at startup). Per-account quota: see Admin (`photoQuotaMb`). Coaches see photos on entries the member shares with them (progress photos only with consent).
  - Entries keep every nutrient HC provides (one catalog in `core`: macros, fats, 14 minerals, 14 vitamins, caffeine, plus alcohol and water content entered by hand). The entry form has them all, grouped, plus servings that scale every amount (with a per-serving line). The day summary's "Show all nutrients" lists the full catalog.
  - **Goals and limits for any nutrient** (Settings): a daily goal to reach (e.g. calcium 1,000 mg) or a limit to stay under (e.g. sodium 2,300 mg). Each gets a tile with progress in the day summary and a row in the 14-day trends.
  - Every entry is editable (amounts, meal, time, note) and deletable, including ones from other apps. See "Came from another app via HC" in §4 for how those edits survive later syncs.
  - Water in food isn't counted as drinking water.
  - **14-day nutrition trends** on the Calories & weight page: one small chart per nutrient with the current goal or limit.
  - **Barcode scan for food entry** (done Dec 2026 on the website and Android, recent foods included): scan a packaged food's barcode, look it up on Open Food Facts and, if it's there, offer it as a food entry with everything filled in. Not found → the normal entry form, with the barcode kept so the next scan finds the user's own entry.
    - **Scanning:** Android uses the camera with ZXing (zxing-cpp or ZXing core), no ML Kit or Play Services, and works offline (the lookup waits until there's a connection). The website uses the browser's `BarcodeDetector` where it exists, with a ZXing WebAssembly fallback (Firefox, Safari), and always allows typing the number in. EAN-13, EAN-8, UPC-A and UPC-E.
    - **Lookup:** through the user's own server (`GET /api/v1/food/barcode/{code}`), not from the phone or browser straight to Open Food Facts. The server caches results (shared across members, so a gym's common products are looked up once) and is the only thing that talks to OFF. The admin can turn it off or point it at a self-hosted OFF mirror. Requests carry a generic AnvilFit User-Agent and no account details; OFF only sees the barcode.
    - **What's filled in:** product name and brand; energy, protein, carbs, sugar, fat, saturated fat, fibre and salt/sodium, plus any vitamins and minerals OFF has, mapped onto the nutrient catalog in `core`. OFF gives values per 100 g/ml and per serving: the user picks a serving (OFF's serving size, grams, or number of servings) and every amount scales. Everything stays editable before saving. Optional extras shown, not stored as nutrients: Nutri-Score, NOVA group, allergens.
    - **Front photo (optional, per entry):** OFF's front-of-pack image can be attached to the entry. It's downloaded by the server, re-encoded through the normal photo pipeline (`/media`, encrypted, counts toward the quota) and credited (OFF images are CC BY-SA; the data is ODbL), so the entry never hot-links OFF.
    - **Built (Android):** "Add food" on each account card: name, meal, calories and macros by hand, a recent food, or "Scan barcode" (CameraX preview + ZXing core 3.5.4, EAN/UPC with check digit; camera permission asked on first scan) or typing the number. Lookups go through the account's server; the product card offers 1 serving or by weight (grams), and every nutrient scales (`FoodProduct.entryFor` in `core`, shared with a future iPhone app). Saved through the outbox like water, so it works offline (the lookup itself needs a connection). Frames are decoded on the phone and never stored. *Not yet:* package photo on Android; tested on the emulator (typed barcode, camera opens) and with generated barcode frames in unit tests, not yet with a real phone's camera.
    - **Recent foods** (done, web and Android): the Add food dialog shows the member's 8 latest distinct foods from the last 90 days (one per barcode, or per name without one; `GET /api/v1/food/recent`); a tap fills everything but the photos. *Not yet:* favourites.
    - **Built (web):** "Scan barcode" in the Add food dialog: live camera (HTTPS/localhost), a photo of the barcode (zxing-wasm, served by the server itself; the CSP allows `'wasm-unsafe-eval'` for it, not `'unsafe-eval'`), or typing the number. The member's own latest entry with that barcode wins ("Filled in from your entry on …", with "Use these values" to take OFF's instead); then OFF via the server (found answers cached 30 days, not-found 1 day, failures not cached; 60 lookups per member per 10 min). The user picks 1 serving or 100 g/ml; "Add package photo" stores the front image as the member's own photo with the CC BY-SA credit kept on the entry (`photoCredits`). Entries carry `barcode` (normalised: UPC-A → EAN-13, check digit verified) and `brand`. Admin switch "Barcode lookups"; `ANVILFIT_FOOD_DB_URL` points it at a mirror.
    - *Later, opt-in:* contribute missing products back to OFF (needs an OFF account; never automatic).
- **Water goal:** a fixed daily amount or ml per kg of trend weight (falls back to the fixed amount until there's a weigh-in). Today shows progress with +/− buttons; "−" takes the step amount off the latest drink.
  - **Macro targets** (done): protein/carbs/fat goals as grams or % of the calorie target, with protein optionally in g/kg of trend weight (`MacroGoal`), shown on Today, in the food diary and in the nutrition trends. Barcode lookup is built (see "Barcode scan for food entry" above); the rest of a native food diary (USDA search, recipes, meal plans) is deferred.
- **GPS exercises and routes:**
  - Routes are read from Health Connect (`ExerciseRoute` on exercise sessions, from whichever app recorded them). This needs HC's separate route-read consent.
  - **Route/activity import** (web and app): **GPX, KML, KMZ, TCX, FIT**, plus GeoJSON. Import creates an exercise session with its route, and any HR, cadence, elevation, distance and timing data the file contains (TCX and FIT carry HR; GPX may, via extensions). Multiple files can be imported at once, for retroactive history. If an imported activity overlaps an existing session in time, the user chooses to merge, keep both, or skip.
    - *Done (web):* single-file import on the Log page (`POST /api/v1/import/route`): parsers in `core/.../routes` (DOM XML with entities disabled; FIT read from the public protocol description: record and session messages). Device totals (distance, calories) win over computed ones; climb uses a 3 m dead band; stored routes are thinned to 5,000 points. Files without times (plain KML/GeoJSON) take a start and duration, with times spread by distance. The same file can't be imported twice while its workout exists. Heart rate in the file becomes a heart-rate series record. Checked against a real FIT/GPX/TCX recording of one run: all three agree. Several files at once, with a line per file saying what happened. Optional merging: a file that overlaps an existing workout by at least half of the shorter one (e.g. the same run from a watch app without GPS) adds its route to it. The workout's own numbers win, and the file only fills in missing distance, climb and calories. Its heart rate is added only if there's none for that time. A workout that already has a route is refused, not overwritten, and the merged file can't be imported again. GPX export of any workout with a route (`GET /records/{id}/gpx`, heart rate as a Garmin TrackPointExtension); coaches get only routes they may see, trimmed. Cadence from FIT (cadence + fractional cadence), GPX (`cad`) and TCX (`Cadence`, `RunCadence`) is stored as Health Connect-style records: `steps_cadence_series` for running, walking and hiking, `cycling_cadence_series` (rpm) for rides. FIT gives foot cadence in strides, so it's doubled; for GPX/TCX, values too low to be steps for the sport are doubled too. Placeholder values (250+) and series that never change are dropped (one real TCX export fills every point with 250). The workout view prefers recorded cadence over cadence worked out from per-minute steps, and shows the average.
    - *Done (web):* workout charts: time in each heart-rate zone (each reading counts until the next; gaps over 2 minutes count as 2 minutes), stacked heart rate, pace/speed, elevation and cadence charts with a shared crosshair, and km/mile splits (`GET /api/v1/dashboard/workout`). Charts draw at most 600 points; stats use every sample.
    - *Done (web):* workout dialog with stats, pace/speed and the route on a map (hand-built: tiles plus an SVG line, drag and zoom). Tile URL, attribution and max zoom are admin settings (`map` in instance settings, `GET /api/v1/meta/map`); maps can be turned off, leaving just the route's shape.
  - Export any route as GPX.
  - Maps use **OpenStreetMap** (MapLibre on Android and web). Never Google Maps.
  - **Default: OSM's own tile servers** (`https://tile.openstreetmap.org/{z}/{x}/{y}.png`).
  - **Configurable:** the server admin can set a different tile source (an XYZ raster URL template or a MapLibre vector style URL, plus optional API key and attribution text). The portal hands this to the web app and the Android app. The app also has a local override in its settings.
  - **Follow OSM's tile usage policy** when using the default:
    - Send an identifying User-Agent (app name, version and project URL; never the user's details) and a Referer on the web.
    - Show "© OpenStreetMap contributors" attribution on every map.
    - Honour HTTP cache headers and keep an on-device tile cache.
    - No bulk or prefetch downloading, and no offline area downloads against OSM's servers. Offline maps are available only with an alternative source that allows them.
  - Admin docs say that busy deployments (e.g. a large gym SaaS) should switch to a hosted provider or their own tile server.
- Strength: exercises (import the wger DB, CC-BY-SA), workouts, programs, history and PRs.
- **Check-in (body measurements):**
  - Log weight, body fat %, and tape measurements (neck, chest, waist, hips, arms, forearms, thighs, calves) plus custom measurements, with units the user chooses.
  - **Retroactive:** any check-in can be entered for a past date and time, from the web or the app, and edited later.
  - **Automated check-ins from HC:** scale readings (weight, body fat, lean mass, bone mass, body water, BMR, e.g. from ScaleLauncher) become check-in entries automatically, including historical ones from the HC history import. They can be deleted in AnvilFit (kept deleted on re-import) and a manual measurement can be added to the same day.
  - Trend charts per measurement. Weight feeds the adaptive TDEE trend.
  - **Coach-entered check-ins:** a coach can add check-ins for a member, including retroactive ones (e.g. measurements taken at the gym). See "Coach entries" under the gym portal.
- **Progress photos:**
  - *Done (web):* front/side/back slots per date on the Check-ins page, date from the photo's EXIF capture time (read before metadata is stripped), gallery by date, side-by-side compare by pose. `progress_photo` records (one photo each). Coaches assigned to a member can take them on the member's behalf (and do check-ins): saved to the member's account, owned by the member, marked `enteredBy: coach:<id>`; a coach changes or deletes only their own entries. Members choose whether coaches see the rest (`shareProgressPhotos`, Account page). Encrypted at rest like all photos.
  - Three standard poses, **front, side and back**, per check-in date. Extra or custom photos are optional.
  - **Retroactive:** upload old photos and assign them to past dates. The date is suggested from the photo's EXIF capture date (read before metadata is stripped), and the user can change it.
  - Taking a new photo in the app shows a translucent "ghost" of the previous photo for the same pose, to help line it up.
  - Compare any two dates side by side or with a slider, and view a timeline per pose.
  - **Coach-taken photos:** a coach can take or upload progress photos for a member, including retroactive ones. See "Coach entries" under the gym portal.
  - Stored encrypted. EXIF and GPS metadata are stripped on upload. **Never shared by default:** each account's share settings has a separate opt-in for progress photos.
- Sleep, fasting, cycle tracking, medications/supplements, mood, water.
  - *Sleep status (Dec 2026):* sleep can be added by hand on the Log page (went to bed / woke up; counts for the day you woke up; warns about overlapping nights) and edited or deleted, from other apps too. Stages (awake, REM, light, deep, plus HC's generic "sleeping") are kept from Health Connect (`Payloads.Sleep`, validated) and shown as a hypnogram with time asleep and minutes per stage. Today's empty sleep tile links to adding it. Trends are on the Sleep page (see below). *Not yet:* adding sleep in the app, a sleep score.
- Reports: any date range, export to CSV and JSON, printable/PDF.
- Import: CSV (generic, with column mapping), a SparkyFitness export (to migrate my own history), Health Connect history backfill.
- Export: everything, free, one click, documented format. Account deletion truly deletes.
  - *Status (Dec 2026):* Account → Delete account (password and typing DELETE), the app's "also delete my account on the server" when removing an account, and admins can delete other accounts. Everything goes: records, photos, check-ins, settings, tasks, devices, notifications, plus the comments, messages and group posts the person wrote on other people's pages. The last admin can't be deleted. Password change signs out the other devices.
  - *Admin tools (Dec 2026):* disable/enable accounts (signs out everywhere, keeps the data; only the right password shows "disabled"), one-time password reset links (24 h, hash stored, the newest only; no email needed), the accounts table searched, filtered by role and status and paged on the server, and coach assignments in bulk: tick many members (searched, paged) or assign a whole group, remove many at once. There is always an enabled admin.
- **Account export and import** (web and app, no phone needed):
  - **Export:** one file (`.anvilfit.zip`) holding all of an account's records, settings, check-ins and (later) photos, in a documented, versioned JSON format.
  - **Import:** upload an export into any AnvilFit account (the same server or another). The import first shows a summary of what's in the file (categories, date range, record counts), then asks:
    - **What to import:** a checkbox per category (heart rate, workouts, steps, sleep, body measurements, nutrition, water, settings...).
    - **How far back:** all history, or from a chosen date (with quick options such as last 30 days or last year).
  - Re-importing the same file is safe: records keep their IDs and HC provenance, so nothing is duplicated.

**Family sharing**
- Granular per-category permissions (view or manage) for diary, body, health telemetry, meds, reports and libraries, with an optional expiry date. Cycle data and medications are never shared unless explicitly granted.
  - *Status (Dec 2026):* members choose, per category, what their coaches see: workouts, food and water, check-ins, sleep, heart rate, daily activity (Account → Who can see your data). Hidden kinds disappear from a coach's view everywhere: records, day view, charts and totals, insights, comments, and the bell. Whatever a coach entered for the member stays visible to that coach. Family sharing and expiry dates are still to do.

**Gym portal (Everfit-like, minus the parts I disliked)**
- Org model: organisation → admins → coaches → members. Invites by link or email.
- Coaches: assign programs and workouts, view the data members choose to share, comments and check-ins, habit tasks.
- **Exercise session sharing:** sessions are synced from Health Connect (Iron, Forge, anything else) to the member's own dashboard on the portal. The member decides whether to share them with their coach, either as a standing setting (e.g. "share all sessions" or "share by activity type") or per session. The coach then sees shared sessions (HR, zones, calories, distance, elevation, duration) on that member's page. There's no class scheduling or check-in system, and no manual linking of sessions to classes. GPS routes still follow the route privacy rule below.
  - **Comments on shared sessions:** once a session is shared, the member and the coach can both comment on it in a thread on the session, and either can attach photos. Examples: a coach giving form feedback, or a member's post-run photo.
    - Comment photos are stored encrypted like other attachments. Image metadata (EXIF, including GPS location) is stripped on upload.
    - New comments trigger a notification (UnifiedPush or polling).
    - If the member stops sharing the session, the coach loses access to it and its thread. The member keeps the thread, along with anyone else they still share it with.
    - Members and coaches can edit and delete their own comments.
    - *Done (web + API):* threads on workouts and food (`/comments`), Markdown body (safe subset), up to 4 photos (owned by the member, encrypted, cleaned up with the comment), edit own, delete own; the member can also delete any comment on their own entries. Coaches comment with `?member=` while assigned; unassigning ends access. Unread counts per thread (badges in Log). Included in account export (`comments.jsonl`), not imported. *Not yet:* per-entry sharing (today an assigned coach sees all the member's workouts and food).
- **Nutrition sharing and comments:** the member can share food and meal entries with their coach, in the same ways as sessions (a standing setting, e.g. "share all food", or per meal). Once shared, the member and the coach can both comment on a meal or food entry in a thread and attach images, e.g. a photo of the plate or a coach's suggested swap. Same rules as session comments: stored encrypted with image metadata stripped, notifications on new comments, access removed when unshared, own comments editable. Food logged in another app (e.g. Chompass, via HC) can still be shared and commented on; the comment thread is AnvilFit's.
- **Coach entries:** coaches can add **check-ins** (measurements) and **progress photos** for a member, for today or a past date, from the gym portal's web or the app.
  - Only with the member's permission: a separate inbound option in that gym account's share settings ("Coach may add check-ins" / "Coach may add progress photos").
  - Entries are marked "added by <coach>". The member is notified and can edit or delete them.
  - They sync to the member's app like any other change from that account.
  - Coach-taken photos follow the same privacy rules as the member's own: encrypted, metadata stripped. The coach and the gym can see only photos the member has shared with that account, or that the coach added.
- **Notifications bell** (requested 2026-12-06), in the web app header and later in the phone app:
  - *Members* are told when a coach adds progress photos or a check-in for them, comments on or reacts to one of their entries, or gives them a task.
  - *Coaches* are told when a member they coach adds a workout, food, photos or a check-in, comments on something, or completes a task. Coaches can turn kinds off (e.g. food) so busy coaches aren't flooded; repeated events are grouped ("Sam logged 4 foods today").
  - Unread count on the bell, a list that opens the item, "mark all read". Only for data the coach may see.
  - Reactions: a quick reaction (👍 💪 🔥) on an entry or comment, as a lighter alternative to commenting.
  - *Done (web + API):* `notifications` table with grouping while unread (`group_key`, e.g. per member, kind and day); comments (everyone on the thread but the author), coach entries (to the member), members' new workouts, food, check-ins and shared progress photos from the last 2 days (to their coaches; old history imports and steps/HR don't notify). Listing re-checks coach access. Bell with unread count (polled every minute and on focus), opens the entry (switching to the member's view for coaches), "mark all read"; opening a thread clears its comment notifications. Read items pruned after 60 days. Reactions (👍 💪 🔥 👏 ❤️) on workouts, food, task days and comments, with a notification to the owner (the member, or the comment's author). Task notifications both ways. Coaches mute kinds of member entries on the Account page (`mutedMemberKinds`). Push to devices (Dec 2026): Web Push (RFC 8030/8291/8292) from the server's own code (checked against the RFC 8291 test vector), so it needs no third-party library or account. Browsers subscribe on the Account page through a service worker. UnifiedPush distributors take the same encrypted format, so the Android app can register its endpoint with the same API (`POST /push/subscriptions`). Pushes are short ("who did what", no comment text), carry a tag so the phone replaces rather than stacks them, and don't repeat for the same bell item within 30 minutes. Endpoints must be public HTTPS unless the admin allows private addresses (`ANVILFIT_PUSH_ALLOW_PRIVATE`). Dead endpoints (404/410) are forgotten, and signing out unsubscribes the device. Per-type choices (Dec 2026): messages, comments, reactions, tasks, announcements, coach entries and member entries can each be kept off devices (`pushOff` in settings); they still show in the bell. The Android app registers through UnifiedPush (see Phase 1 status).
- **Daily tasks / goals** (requested 2026-12-06): a coach sets tasks for a member or a whole group, for a day or recurring (e.g. "10k steps", "log all meals", "mobility routine"). The member sees today's tasks on Today, ticks them off, and can comment on a task (same thread rules as other comments). The coach sees completion per member and per group. Tasks can be checked automatically where the data shows it (steps, a logged workout), and manually otherwise. *(Done (web + API): coach groups (`/coach/groups`), tasks once / daily / weekdays with an optional end date, auto-tick at a step count or when a workout is logged, member ticks off on Today, comment thread per task day, coach's "Today" progress per task on the Members page, notifications both ways (grouped per coach per day). Tasks stop showing when the coach is no longer assigned. Group announcements. Coaches edit a task's wording, dates, repeat and automatic check, and who it's for (Dec 2026: any mix of members and groups, `task_audience`; people added later are told). Repeating tasks show a streak (days in a row, ignoring days the task doesn't occur on, up to a year back) to the member on Today and to the coach next to each name. Dec 2026 (from the 2026-12-07 notes): **results** (a time, reps, a distance, a weight, or a number in the coach's unit, with which way is better) that the member records instead of ticking, with "last time" and "best" next to the entry, a History table, and the coach seeing each member's result in Today's progress; an **optional timer** per task or part (a countdown such as "squats in 2 minutes", or a stopwatch for timed results whose time can be used as the result; nothing is saved until the member saves, so an outside timer works as well); **tasks in parts** (a fitness test: 1 km run time, squats in 2 minutes, a cool-down to tick), done when every part is; **weekly** tasks (shown all that week, streaks in weeks) and tasks **on chosen days**; and **members' own tasks** (`/tasks/mine`), with results and history the same way, which only the member sees: not their coach, and no notifications. Videos in task details already worked (rich text). Each member on the Members page has a summary for the last 7 or 30 days (`GET /coach/overview`): this coach's tasks done, workouts and their time, days with food logged, average steps, and when they last logged anything. It respects what the member shares: a hidden category shows as not shared, not as zero. **Android (Dec 2026):** a Tasks screen per account (online, from `/tasks/day`): tick off, record results with last time and best, a countdown (beeps at the end) or stopwatch, parts, and video links in the details; types and result formatting/parsing shared in `core/tasks` for a future iOS app. Creating tasks stays on the website.)*
- **Messaging:** coach ↔ member direct messages, plus coach → group announcements. *(Direct messages done (web + API): one conversation per coach–member pair while assigned (`/messages`; messages are comments on the conversation, so Markdown, photos, edits, reactions and notifications work the same). Only the two of them can read it, not the member's other coaches. Message button on the Members page. Announcements done: a coach posts to any mix of members and groups (Coaching page, or "Send an announcement" while viewing a member; `/coach/announcements`, `post_audience`) and can edit or delete them. Members see recent ones on Today ("From your coach") with a notification, see only which of their groups it came through (not who else got it), and reply privately by message, so members never see each other's replies.)*
- **Sleep page** (Dec 2026): the last 7, 30 or 90 nights. Averages (time asleep, bedtime and wake-up, with how regular bedtime is as ± minutes), deep and REM a night when stages exist, time in bed per night stacked by stage (same blue ramp as the night's hypnogram; nights without stages in grey), a bedtime-to-waking chart, a table view, and each night opens its dialog (edit, delete, comments). A night counts for the day you woke up and naps that day add to it. Coaches see it for members who share sleep.
- **Mood and symptoms** (Dec 2026, from the SparkyFitness tabs): a check-in card on Today: tap a face (awful to great), then optionally energy and stress (1–5), symptoms (common ones to tap, or your own words) and a note. The last 7 days show as faces. New record kind `mood` (AnvilFit only, never from the phone: `SharePolicy.APP_ONLY`); a sharing category of its own, so members can keep it from coaches; coaches are told about new check-ins (mutable like other member entries) and can comment on each one.
- **Mood trends** (Dec 2026): a Mood page (7/30/90 days) with the average mood, energy and stress, a day-by-day chart (each day's average on the five-face scale; gaps where there was no check-in; click a day to list its check-ins and open them, with comments), the most-mentioned symptoms, and "what goes with a better day": average mood after nights of under 6 h, 6–7, 7–8 and 8 h or more, and on workout vs rest days. A group shows only with 2+ days (3+ for workouts) and the comparison only with two groups; it says these are patterns, not proof.
- **Sleep score** (Dec 2026): 0–100 per night from four parts anyone can check: duration (50: full for 7–9 h asleep, none at 4 h), regularity (20: bedtime vs the median of the 7 nights before; needs 3), deep and REM share (20: full at 40 %, none at 15 %) and time awake in bed (10: full at 5 %, none at 20 %). Parts a device can't provide are left out and the rest scaled to 100. On the Sleep page (average tile, tooltip, table, an explainer), in the night dialog (each part with why) and on Today's Sleep tile. Our own formula, worked out in the browser (`lib/sleep.ts`).
- **Fasting tracker** (Dec 2026): turned on in Settings (with a usual goal; off by default). A card on Today: start now or "started earlier" (filled in with the last logged meal), a ring towards the goal while it runs, End fast (asks if before the goal), Change; recent fasts with ✓ when the goal was reached and "this week: x of y reached the goal". Each fast opens to edit times, goal and a note, delete, and comment. New record kind `fast` (startTime, endTime empty while running, payload goalHours 1–168 and note); a sharing category "fasting" of its own, never from the phone (APP_ONLY); commentable; comment notifications open it on Today (?fast=).
- **Group chat** (requested 2026-12-07): the coach turns a chat on for a group they set up (Coaching → Groups, `PUT /coach/groups/{id}/chat`). The group's members and its coach write posts (text and up to 4 pictures); everyone in it can comment on a post (one level of comments) and react (the same 5 reactions). Authors edit and delete their own; the coach can delete anything in the chat, and a post takes its comments with it. Members see each other's names only, never email addresses (a name that looks like an address shows as "A member"). A member belongs to the chat while they're in the group *and* the coach is still assigned to them; turning the chat off hides it but keeps what's been written. Blocking hides someone's posts both ways; posts and comments can be reported (kind `chat`). Unread counts per chat, a notification to everyone else in it (grouped per chat), push category `group_chat`. Writing needs the community rules accepted. *Done (web + API):* Groups page (`#/groups`), 30-second refresh, older posts on request. *Not yet:* Android.
- **Pictures in tasks and announcements** (requested 2026-12-07): coaches attach up to 4 pictures to a task (shown in its details on Today) or an announcement, next to videos in the text. The pictures belong to the coach and are encrypted like all photos. Members the task or announcement reaches, and the people in a group chat, can open them (`/media/{id}` checks this through `MediaStore.sharedWith`); nobody else can. Every attached picture must be the writer's own upload. The Android Tasks screen shows them as thumbnails; a tap opens the picture.
- **Languages** (requested 2026-12-07; *website, Android and push text done 2026-12-07*): English only for now, but built so someone can add a language without touching code. Plan: the website's text moves into one message file per language (`web/src/i18n/en.json`, keys grouped by page) read through a small `t('key', {values})` helper, with plurals from the browser's `Intl.PluralRules` and dates and numbers from `Intl` (already the case for most). The language follows the browser, with a choice in Settings. Android uses its standard `strings.xml` resources (`values-xx/` per language), which Android already picks by the phone's language. Text shared through `core` (task result labels, nutrient names, units) gets keys too, so the web and the apps translate it the same way. Server messages shown to people (errors, push text, the default community rules) get a stable `code` next to the English text, so clients can show their own translation and fall back to the English. A `docs/translating.md` explains how to add a language, and a check fails the build when a key is missing from English. Done one page at a time; no translation service or third-party library needed.
  - Done: every website page and component reads its text from `web/src/i18n/en.json` (about 1,500 messages) with typed keys, plurals, `<Trans>` for links and bold inside sentences, and a pseudo language (`en-XA`, development builds) that shows anything still hard-coded. Weekday names and lists come from `Intl`. Server errors people actually see (sign-in, sign-up, invites, reset links, rate limits, storage full, two-step codes) carry a `code` and `params`; others stay English. Heart insights carry a message id and numbers, and a core test checks the website's English matches the server's. Built-in mood symptoms are stored in English and shown translated.
  - Done (Android): every screen, message and notification channel reads from `res/values/strings.xml` (about 320 strings, plurals for counts), with dates, times, weekday names and numbers from the phone's locale. Server error codes map to the same wording as the website (`errorText`), sign-out is a flag on the account instead of matching English text, and the per-app language setting lists the app's languages (`generateLocaleConfig`). Debug builds have pseudo languages for checking. Core's English task repeat and streak labels moved into the app, translated.
  - Done (push): a push carries its facts (`n`: type, record kind, actor, member, whose) next to the English. The website's service worker words it from the page's `notify` messages (handed over on every language change, kept in the Cache API); the app from its `notify_*` strings. Old clients keep showing the English.
  - Done (rules): when a server uses the default community rules (`isDefault`), the website and the app show their own copy (`rules.defaultText`, `rules_default`), and CommunityRulesTest keeps both word for word the same as the server's English.
  - Done (calorie target): each step of Today's "how this target was worked out" carries an id and values (`key`, `params`), worded from `energy.step`; a core test checks the English matches.
  - Still English by design: rare server errors without a `code` (shown as the server wrote them), and the device names the server records at sign-in ("AnvilFit app · Pixel 9"). Export categories, record kinds and nutrient names are translated on the web by id, with the server's English as the fallback.
- **Rich text for coaches** (requested 2026-12-06): announcements and task details are written in a toolbar editor (bold, italic, headings, lists, links, videos; Ctrl+B/I/K; formatted paste kept as far as the Markdown goes). It saves the same safe Markdown subset as everywhere else, so nothing needs HTML sanitising on the server and the phone apps can show it later. A YouTube, Vimeo or PeerTube link alone on a line becomes a video; nothing loads from the video site until the reader presses play (then from youtube-nocookie.com, or Vimeo with `dnt=1`), so reading an announcement tells YouTube nothing. Comments show videos the same way.
- **Coaching page** (Dec 2026): announcements, tasks and groups moved off the bottom of Members into their own page with tabs; Members and the coach's view of a member link straight to a task or announcement for that member. Sleep can be commented on (and opened from notifications), and so can a whole day: a thread at the bottom of Today (`GET /days/thread?date=`, one per member per day, shown when the member has a coach) for notes on the day as a whole; workout and sleep dialogs have a Comments button that jumps to the thread.
- **Groups:** coach- or admin-created groups that work like a small forum (threads, replies, pinned posts). Members join by invite.
- **GPS route privacy:** for GPS exercises, the route is **never shared by default**. Coaches and portals still get everything else (HR, zones, calories, distance, elevation, pace, duration). The route is shared only when the member shares it explicitly, either for one activity or as a standing per-portal setting. *(Done (web + API): coaches get workouts without `route` (and `routeHidden: true`) unless the member turns on `shareRoutes` (Account) or ticks "Share this route with my coaches" on one workout (`shareRoute: true`). Derived numbers and charts (distance, pace, elevation, splits) stay visible. Shared routes lose the part within `routePrivacyM` (default 200 m; 0, 200, 500 m or 1 km on the Account page) of their start and end.)*

### Requested 2026-12-08 (to do unless marked)
- **Goal wizard:** a short step-by-step setup (what you want: lose, keep, gain; how fast; your activity; the safety floor) that ends by showing the calorie and macro targets it sets, with the same breakdown as Today. Rerunnable from Settings; it only fills in the existing goal settings, so everything stays editable by hand afterwards.
- **Write back to Health Connect (opt-in):** hydration, mindfulness and nutrition entered in AnvilFit can be written to HC, each with its own switch on the phone (off by default). Records we write carry our `clientRecordId`, so reading them back doesn't import them twice. (Lifts part of the write-back back-burner; weight and workouts stay read-only.)
- **Period views:** besides Today and any earlier day, summaries for Last 7 days, Last 30 days, Last 90 days, This year and Last year: totals and daily averages (calories eaten and burned, macros, steps, distance, water, sleep, resting HR, workouts by type, weight change), from the same day totals as Today. *(Done 2026-12-08: a period switch above Today; `GET /dashboard/period` (up to 400 days) gives tiles, daily or weekly charts with a table view, workouts by type and average macros. A test checks every day of a period matches that day on Today.)*
- **Personal records:** fastest 1 km run, 1 km walk, 1 mile, 5 km, 10 km and so on, found automatically from workouts (best rolling split from the route or distance samples) or entered by hand. Each record keeps its history; a record can be deleted (a walk recorded as a run, a car journey), which brings back the one before. A new record (not the first one) notifies the member and their coaches.
- **Meal plans:** named plans with a description, made by members or coaches; coaches keep templates and share a plan with a member or with other coaches. A member activates one plan at a time, and Today/the food log show what the plan has for the day next to what was eaten.
- **Voice notes in messages:** record and attach a short voice note (re-encoded on the server like photos, with a length limit, counted in storage).
- **Scheduling and bookings:** coaches publish sessions or open slots; members book and cancel. Each booking can go to the member's calendar (an .ics file, and a private calendar feed URL they can subscribe to for automatic adding). On by default; an admin can turn the feature off for the server.
- **Exercise library, workout plans and training programs:** a searchable library seeded from wger (CC-BY-SA, with attribution) and Free Exercise DB (public domain). Coaches can copy an exercise to edit it (e.g. embed their own video), and add new ones. Each exercise has primary and secondary muscles, equipment, and a published/unpublished status: members see published exercises only and can't edit the library. Workouts and multi-week programs are built from exercises, and members and coaches can add them as tasks.
- **Equipment:** members list what they can use from a ready-made list of common equipment (including running shoes), or add their own. Weighted items take a weight, either several entries of the same item (dumbbells 5 kg, 10 kg) or a range. Coaches set the equipment an exercise needs, so plans can match what the member has.
- **Email notifications:** members choose which notifications also come by email (and how often: straight away or a daily digest); admins set up the server's email (SMTP) in Server admin.
- **Android: Sync now from Health Connect** with a choice of how far back: today, this week, this month, or a full import. *(Done 2026-12-08: "Sync now…" on the Health Connect card reads the chosen period again for every account that has had its history; records keep their ids, so the server updates rather than duplicates (checked: same record count after a re-read). Without the history permission HC gives 30 days at most.)*

### Lessons from Everfit (what not to do)
- **No app-only lock-in:** members get a full **web portal** as well as the app, not just coaches.
- **Responsive layouts:** the Android app supports rotation, landscape, tablets and foldables (adaptive Compose layouts, list-detail panes). Never a stretched phone column.
- **Full Health Connect support:** read every relevant record type, so nothing has to be logged twice (e.g. food logged in Chompass shows up for the coach automatically).
- **UX quality bar:** fast, clear and consistent. Usability-test the key flows (joining a gym, sharing settings, viewing a session) before Phase 3 ships.

## 4. Architecture

**Multiple accounts in the app, like an email app.** In the Android app I can add as many accounts as I like: my self-hosted server, Gym A, Gym B, and so on. Each one is an ordinary account on that portal, with its own login and its own **share settings**. The app syncs with each account separately, in both directions.

**No phone required.** Every portal's web app is a complete client on its own. Someone without a phone just uses their gym's website (or their own server's) to log water, food, workouts and weight, comment, and see every dashboard and report. The Android app adds the Health Connect bridge, offline use, and the convenience of seeing all of a person's accounts in one place.

```
  Other apps ──▶ Health Connect ◀─▶ Android app (optional)
                                     accounts: [Home] [Gym A] [Gym B]
                                     local DB + per-account share settings
                                       │▲            │▲            │▲
                            two-way sync│      two-way│sync  two-way│sync
                                       ▼│            ▼│            ▼│
                              ┌────────────┐ ┌────────────┐ ┌────────────┐
                              │ Home server │ │ Gym A       │ │ Gym B       │
                              │ (self-host) │ │ portal      │ │ portal      │
                              └────────────┘ └────────────┘ └────────────┘
                                    ▲              ▲              ▲
                              web browser    member + coach   member + coach
                              (full client)  web              web
```

- **Portals are independent.** They never talk to each other, and a gym portal knows nothing about my other accounts.
- **Each account gets only what its share settings allow** (see "Multiple accounts and share settings" below). Health Connect data and anything I log in the app is pushed to each account within those settings.
- **Changes made on a portal's website come back to the app**, so the app and each portal stay in step.
- **Coach-originated data** (programs, assigned workouts, comments, messages) syncs from that gym's account into the app, and appears under that account.

### Sync protocol
- **Record identity:** every record has a stable UUID created wherever it was first made (app or portal), plus `version`, `updated_at` and `updated_by`. Records imported from HC also keep `data_origin` and the HC record id.
- **Change feed:** every write on a server appends to a per-user change log with a monotonically increasing sequence number. The app pulls with `GET /sync/changes?since=<cursor>` and pushes with `POST /sync/changes` (batched and idempotent). The app keeps one cursor and one OAuth token (authorization code + PKCE) per account. Web clients use the same feed for live updates.
- **Deletes** are tombstones, so they sync like any other change and are purged after a retention period.
- **When sync runs:**
  - when the app opens or comes to the foreground
  - on a WorkManager periodic job
  - immediately after a local edit
  - when the server sends a UnifiedPush "changes available" ping (if enabled), with polling as the fallback
  - the web UI updates live (SSE or WebSocket) when the app pushes changes.
- **Conflicts:** last-writer-wins per field for simple records such as water, notes, settings and goals. The server decides the order by version. Records that are added to (comment threads, diary entries) never conflict, because each entry is a separate record. Losing versions are kept briefly in a history table for debugging and undo.
- **Who can edit what:**
  - **Created in AnvilFit** (water, manual entries, goals, settings, comments, notes, sharing choices) can be edited on any synced surface the share policy allows.
  - **Came from another app via HC** (Iron runs, Forge sessions, Gravel HR, scale readings, Chompass food) is editable in AnvilFit (decided 2026-12-06). Health Connect only lets the app that wrote a record change it, so the edit (or deletion) is kept in AnvilFit and the record is marked `userEdited`. The phone's importer sends what it reads from HC with `fromSource = true`; the server ignores source changes to a `userEdited` record, so a re-import never undoes the edit or brings back a deleted entry. Provenance never changes: the record still says which app it came from, and the UI shows "edited". **Revert** (Dec 2026): each record keeps the source app's latest version (`source_version`, updated by every source change, even ignored ones), and "Revert to <app>" in the food, workout and sleep dialogs puts it back, clears `userEdited` and lets the app's changes through again (`POST /records/{id}/revert`, owner only; `GET /records/{id}/source`). Edits made before this have no kept version until the phone sends history again. Notes, comments and sharing choices are separate records linked to it. If the origin app edits or deletes the record in HC, the change is picked up through HC's change tokens and propagated, unless the user has edited that record.
- **Health Connect write-back (opt-in, per data type) — on the back burner (Dec 2026): reading from HC is enough for now.** AnvilFit-created data such as hydration, manual weight or manual workouts can be written to HC so other apps see it. Records we write carry our own `clientRecordId`, so when we read them back from HC they're recognised as ours and not imported twice.

- **Shared domain library (`core/`):** calorie engine, aggregation rules and the data model as a plain Kotlin/JVM library, used by both the server and the Android app (Android consumes JVM libraries directly). It can be converted to Kotlin Multiplatform later if a non-JVM client ever needs it.
- **Stack (decided):**
  - Server: Kotlin + Ktor (shares `core/`).
  - DB: PostgreSQL with row-level security for tenant and family isolation. Time-series health samples go in partitioned tables (TimescaleDB optional, not required).
  - Web: Svelte 5 + Vite SPA, served by the server (decided 2026-12-06).
  - Android: Kotlin + Jetpack Compose, minSdk with HC available (Android 14+ has HC built in; earlier versions use the HC APK).
- **API:** versioned REST (OpenAPI spec as the source of truth) plus the two-way sync endpoints described above. HC imports are idempotent, keyed by `(origin, hc_record_id)`.

### De-Googled Android requirements
- No Google Play Services, Firebase, ML Kit or Google Maps. Use OSM maps (MapLibre) for exercise routes. Routes come from Health Connect (`ExerciseRoute`, from whichever app recorded the session) or from imported files.
- Health Connect itself works on GrapheneOS (it's an AOSP module on 14+). Verify this with HC on GrapheneOS early in Phase 1.
- Push notifications: **UnifiedPush** (ntfy) optional. Otherwise poll or use WorkManager periodic sync.
- Distribute via F-Droid / Obtainium plus our own signed APK (same approach as the Gravel build).

### iOS readiness (not built by us)
We only build the Android app, but someone with an iPhone must be able to write an iOS client without server changes:
- **The sync API is the contract, not shared code.** An iOS app can be Swift talking to the REST and sync endpoints, or reuse `core/` after converting it to Kotlin Multiplatform (Kotlin/Native). `core/` stays free of JVM-only APIs where practical to keep that conversion cheap.
- **Provenance is platform-neutral.** `origin` is the source app id (Android package name or iOS bundle id), `hcRecordId` holds the source platform's record id (HC record id or HealthKit sample UUID). The docs call it the "source record id"; the field name stays for compatibility.
- **HealthKit mapping** (to be added to `docs/hc-mapping.md` as a second column when needed):
  - Heart rate, resting HR, steps, active/basal energy, distance, flights/elevation, body mass, body fat %, lean mass, BMR, water → `HKQuantitySample` types; sleep → `HKCategoryTypeIdentifierSleepAnalysis`; workouts → `HKWorkout` (+ `HKWorkoutRoute` for GPS).
  - Food: HealthKit stores one sample per nutrient, grouped by an `HKCorrelation` of type food. The client folds a correlation into one `nutrition` record. HealthKit has no standard meal type, so `mealType` is UNKNOWN unless the source app adds its own metadata, and the time-of-day grouping applies.
  - Incremental reads and deletions: `HKAnchoredObjectQuery` gives new samples and deleted-object UUIDs, which map directly to our upserts and tombstones.
  - HealthKit has no 30-day history limit, so the "sync history on account setup (optional time limit)" option works the same way.
- **Notifications:** iOS has no UnifiedPush. An iOS client would poll/background-refresh, or a server could optionally be configured with APNs credentials. Never required.
- Write-back to HealthKit follows the same opt-in rules as HC write-back.

### Multiple accounts and share settings
- **Add account:** in the app, choose **Add account** and either enter a portal URL or open an invite link. Then sign in or create the account.
- **Sync Health Connect history (option during setup):** choose whether to send existing HC history to the new account, with an optional time limit (e.g. last 30 days, last year, all history, or none). It's limited to the categories in that account's share settings, and it can be run again later from the account's settings. Accounts can be added, removed or paused at any time. The web version of each portal works on its own and needs no app.
- Each account has its own **share settings**:
  - Categories: steps, HR, sessions, body comp, nutrition, sleep, cycle, meds...
  - **Granularity:** raw samples, session summaries, or daily totals only. A gym might get "session HR + calories" but never my weight.
  - **GPS routes:** never shared with gym accounts by default. Enabled per account or per activity. My own server can be set to receive everything.
  - Inbound: can this account send me programs, workouts, comments and messages? Can its coaches add check-ins and progress photos for me?
- Adding a gym account shows a clear consent screen listing exactly what the gym requests vs what I grant. The gym sees only what I grant, and the app shows "last shared X with Gym A".
- Removing an account or revoking a category stops sync and *requests* deletion of already-shared data. The portal must honour that, and the protocol includes a delete call.
- Audit log in the app and on each portal: what was sent, when, and to which account.
- **No self-hosting needed:** a gym member can have only the gym account, used through the web, the app, or both.

## 5. Security and privacy

- Auth: OIDC (Authentik, Keycloak), local password + TOTP, passkeys (WebAuthn). Mobile uses OAuth2 + PKCE per portal.
- RLS in Postgres as defence in depth beneath application authorisation.
- Encryption: TLS everywhere; progress photos and attachments encrypted at rest; optional mTLS for self-hosters (I already run tuxserver).
- No telemetry, no third-party SDKs, no analytics. Food database lookups are proxied through the server, or can be disabled.
- Data protection by design: export, delete and an audit trail. Minimise what gym portals store.
- Security CI: dependency scanning, SAST, container scanning, signed images and releases.
- *Done (Dec 2026 hardening pass):* sign-in, sign-up, reset-link and invite-link attempts are rate-limited (per address, per email+address, per email; in memory; `ANVILFIT_TRUST_PROXY` reads the client address from X-Forwarded-For behind a proxy). Request bodies are capped (1 MB, 32 MB for sync batches, which the phone halves on HTTP 413; uploads keep their own limits). Pages get a Content Security Policy (scripts from self only; images from self and the configured tile server; frames only for videos; no framing by other sites) plus nosniff, Referrer-Policy and Permissions-Policy. Account import refuses oversized settings/manifest files and over-long record lines (a small zip could otherwise fill memory). Passwords over 72 bytes (bcrypt's limit) get a clear message. Server-side fetches (push endpoints) also refuse carrier-grade NAT (100.64/10, e.g. Tailscale) and other reserved ranges. Coaches' comment inboxes leave out threads on kinds the member hides from them. Already in place before: bcrypt passwords, hashed tokens, equal-time sign-in for unknown emails, owner checks on every record/photo read, zip-bomb and pixel limits, XML parsing without entities.
  - **Signed-in devices** (Account → Where you're signed in): each browser and phone with when it signed in and was last used (updated at most every 5 minutes, which also saves a database write per request), sign out one, or everywhere else. Web sign-ins are labelled like "Firefox on Linux". Expired tokens and reset links are deleted hourly.
  - *Done (Dec 2026):* **two-step sign-in (TOTP, RFC 6238)**: per account on the Account page (password → QR code or key → confirm with a code), 10 one-time recovery codes (hashed; new set with password + code), turning off needs password + code. Login answers `401 {code: "two_factor_required"}` after a right password (not counted as a failure), then takes `code`; wrong codes count as failed sign-ins and toward 10/hour per account; each code works once (`totp_last_step`). Secrets encrypted with the media key. Admins can turn it off for a member (Server admin → Accounts). The Android app asks for the code when adding an account or signing in again.
  - *Done (Dec 2026):* **dependency audit**: `scripts/audit-deps.sh` checks the server's and the app's resolved Maven dependencies against OSV.dev and the website's with `npm audit`; CI runs it on every push and weekly. First run found 13 Netty advisories in Ktor 3.5.1's Netty 4.2.15 (one critical: SNI routing bypass; HTTP/2 and pipelining memory issues) → pinned `netty-bom` 4.2.21.Final; Guava 32.0.0 in the app (via Health Connect) → 33.8.0-android.
  - *Done (Dec 2026):* **passkeys (WebAuthn, webauthn4j 0.32.1)**: added on the Account page after the password (discoverable, user verification required, attestation "none"; excludes ones already added), listed with last use, removable. "Sign in with a passkey" on the sign-in page: no email, password or code (it proves possession plus the device's lock, so it skips the TOTP step). Challenges are single-use, 5 minutes, in memory (capped); the origin and RP id come from `ANVILFIT_PUBLIC_URL` or the request's Host. Users get a random 32-byte WebAuthn handle, never their email. Failed sign-ins count toward the per-address limit. Tested with webauthn4j's emulated authenticator (look-alike origin, replay, unknown and removed passkeys, disabled account) and end to end in Chromium with a virtual authenticator. *Not yet:* passkeys in the Android app (it signs in with password + code).
  - *Not yet:* OIDC, RLS, static analysis in CI.

## 6. Deployment

- **Self-host:** a single `docker compose up` (api + web + postgres, optional reverse proxy). Sensible defaults, one `.env`.
- **Scalable:** Helm chart plus Terraform modules (managed Postgres, object storage for photos, horizontal API pods). The API is stateless, with sessions in the DB or Redis.
- Backups: built-in scheduled `pg_dump` plus restore docs. Test the restore in CI.
- **Demo server** (Dec 2026): `ANVILFIT_DEMO=true` + nightly `seed-demo` (wipes, then a made-up gym with six shared accounts that can't be locked or deleted); see [demo-server.md](demo-server.md).
- **Photo storage quota** per account (admin setting `photoQuotaMb`, default 1 GB, 0 = no limit). Uploads are refused with a clear message when an account is full; usage is shown on the Account page and per account to admins. *(Done.)*

### Server admin (in the web app)
- The first account on a server becomes its admin. Admins get a **Server admin** page.
- **Roles:** member, coach, admin. Admins change roles in the accounts table; the last admin can't be demoted. Coaches see a **Portal** page (branding now; their members' shared data with the gym features).
- **Coach access (done, read-only):** a coach (or an admin) can read a member's data only while an admin has assigned them to that member (`coach_assignments`). Read endpoints take `?member=<id>` and refuse it otherwise, whatever the caller's role. Writes always go to the caller's own account. Demoting a coach removes their assignments. Members see who can view their data on their Account page. In the web app, coaches get a **Members** page and a read-only view with a "Back to my data" banner. Coaches can add check-ins and progress photos for assigned members (see Progress photos). Since then: members choose which kinds of data coaches see (hidden kinds are filtered from every coach view, including the inbox), coach groups with announcements and tasks, and coach–member messages are built (see their sections).
- **Shared coaching (Dec 2026, requested 2026-12-07):** a gym can let several coaches work with the same members (e.g. a 12-week program: 4 coaches, 15 members, each coach the main coach of 5, but every coach does day-one check-ins) without every coach being told about every member. Each assignment has a **notify** switch (`coach_assignments.notify`): access is the same either way, but only coaches with it on hear about the member's new entries and comment threads (bell and push), and the comment inbox shows them only those threads. A coach with it off still hears about threads they've written in. Admins choose it when assigning (single or bulk; assigning in bulk never turns an existing coach's notifications off) and change it for ticked members; each coach changes it for themselves on Members ("Notifications on/off", with an All / Notified filter). Messages and task notifications are unchanged (they're between the two people involved). **Groups with several coaches** (`member_group_coaches`, view `group_coaches`): any of a group's coaches edits it, adds other coaches, gives it tasks and announcements (reaching the members assigned to them) and runs its chat; only the one who made it deletes it, the others can leave. A coach adds only members assigned to them, and members another coach added stay when they save. Group members not assigned to the reader show without an email address. The group chat includes every coach of the group, and a member while any of them is assigned to them. **Covering for a coach** (Dec 2026): what's given to a group belongs to the group, not just to the coach who wrote it. Every coach of the group sees its tasks and announcements in their lists (marked "set by …"), edits or deletes them, and sees the group's progress on them; a group's tasks and announcements keep reaching a member while *any* of its coaches is assigned to them, so they don't vanish when the coach who set them is unassigned. When a member finishes one, the coach who set it is told, and so is any other coach of the group with notifications on for that member, so a coach covering for a sick colleague turns notifications on for those members and has everything the main coach had. Direct messages stay private to each coach–member pair. Not a new role: "main coach" is per member, so the same coach can be main for some and helper for others.
- **Branding (admins and coaches):** name, logo, accent colour and sign-in page text. Shown on the sign-in page and in the menu, with "Powered by AnvilFit" under it. Logos are decoded and re-encoded on the server (PNG/JPEG/GIF in, PNG out, max 512 px, metadata dropped, SVG refused) and stored in the database's `media` table, which progress and food photos will reuse.
- **Sign-ups:** a switch to allow or refuse new accounts, stored in the database and applied immediately. `ANVILFIT_REGISTRATION_OPEN` only sets the starting value for a new server. When sign-ups are closed, the sign-in page hides "Create an account". In gym portals (Phase 3) the same page gains invites, so a closed gym can still add members by invitation.
- Account list (email, name, role, created), with search, role filter and paging. Roles (member, coach, admin), disabling accounts and password-reset links are done (Dec 2026). **Invite links** (Dec 2026, `invites`): sign up even when sign-ups are closed. Admins invite members (with any coach, and one of that coach's groups) or coaches; coaches invite members to themselves (Coaching → Invite members). Each link has a number of uses (1–1,000), lasts 1–90 days, can be bound to one email address, and can be revoked. Nobody is invited as an admin. The invite is used in the same transaction as the sign-up, so a failed sign-up doesn't use it up; a coach demoted since doesn't get the member.
- **Reports and blocking (Dec 2026, Play's User Generated Content policy; see [play-store.md](play-store.md)):** anyone can report a comment, message, announcement or person (reason, optional details; a copy of the text is kept with the report). Admins are notified (bell and push) and handle reports on Server admin: dismiss, remove the content, or remove it and disable the author. Blocking someone hides their comments, messages and announcements, stops notifications from them, and stops both from writing to each other; unblock on the Account page. Reports by or about an account go when it is deleted.
- **Community rules (Dec 2026):** shipped default text, admins edit it (Server admin) and choose whether a change asks everyone to agree again (`rules.changedAt` moves; small fixes don't). Sign-up takes `acceptRules`; `users.rules_accepted_at` must be no older than `changedAt` to write comments, messages or announcements. Reading never needs it.

### One server, multi-tenant (decided 2026-12-05)
Personal use, families and gyms all run on the same server and codebase. Gym features (orgs, coaches, groups, messaging) are a server setting that can be switched off.

**Why it scales:**
- The API is stateless, so it scales horizontally behind a load balancer.
- Every row carries `tenant_id` / `owner_id`, isolated by Postgres RLS on top of application checks.
- Health samples go in time-partitioned tables.
- Read replicas serve dashboards and reports. Heavy work (HC history imports, adaptive TDEE recalculation, exports) runs in a background job queue backed by Postgres, so no extra infrastructure is needed.
- If it ever grows large enough: shard by tenant (e.g. Citus), or move a big gym to its own deployment. The same code supports both.

**Domains:**
- **Hosted / SaaS mode (subdomains):**
  - `app.<domain>`: personal web app (members, families, self-tracking).
  - `<gym-slug>.<domain>`: each gym's portal, with branding, coach and admin UI, and the member web view. Uses wildcard DNS and a wildcard TLS certificate (ACME DNS-01).
  - `api.<domain>`: a single API host for the mobile app and integrations. The org comes from the token, not the hostname.
  - Later: a gym's own custom domain (`portal.mygym.com`) via CNAME plus on-demand TLS (e.g. Caddy).
  - Benefits: host-only cookies per gym (one portal's session can't be used on another), clear branding for members, and per-tenant rate limits and routing at the proxy.
- **Self-host mode (default):** a single hostname with path-based routing (`/`, `/api`, `/o/<org-slug>`), so it works with one DNS record and one certificate. Subdomain mode can be enabled with a setting.
- **Invite links** carry the portal's base URL, so the app knows where to connect. This works the same in both modes.

## 7. Phased roadmap

**Phase 0: decisions and skeleton (short)**
- Pick the name (§9). License and stack are decided. Create the repo, CI, and the `docs/clean-room.md` policy.
- Write the HC record → internal model mapping for every record type in §1.

**Phase 1: replace Sparky for me (MVP)**
- Web app as a full client: logging, dashboards and reports with no phone required.
- Check-in: manual and retroactive measurements, plus automated check-ins from HC scale data.
- Android app: HC read (the §1 types) with history import, local store, **two-way sync** with one account (change feed, tombstones, conflict rules from §4). The multi-account plumbing (account list, per-account tokens and cursors) goes in from the start, even though only one account is used in Phase 1.
  - *Status (Dec 2026):* `mobile/androidApp/` (Compose, minSdk 34, no Google libraries). Reads 34 HC types with history import (none/30 days/1 year/all, `READ_HEALTH_DATA_HISTORY` asked for, 30 days without it) and the HC change feed after that; SQLite outbox per account, push in batches, pull of the change feed into a local store. Several accounts already work, each with its own share categories and a separate GPS-route switch, pause, "send history again" and re-sign-in. Background sync every 15 minutes (WorkManager) when HC allows background reads. Quick water logging and today's totals per account. Tokens encrypted with a Keystore key. Tested on the plain AOSP API 35 emulator (HC built in), with a debug-only screen that writes fake HC data. Release build minified with R8 (~3 MB). Removing an account can also delete it on the server. Notifications through UnifiedPush (connector 3.3.6; no Google services): a switch per account registers with the user's distributor and hands the endpoint to `/push/subscriptions`; pushes show as notifications that open the page on the website. *Not yet tested with a real distributor* (needs e.g. ntfy on the phone). **Offline day views** (Dec 2026): a Day view per account (from the account card) built from the phone's own copy of the change feed with unsent entries laid over it, so it works with no connection: steps, food by meal with macros, water, last night's sleep, resting HR, latest weight, workouts, mood check-ins and fasts, with previous/next day. Days follow the account's time zone (fetched from its settings at each sync), like the website. The totals come from `core/day/DayView` so an iPhone app can reuse them. When the server can't be reached the account says so and keeps entries waiting. **More from Health Connect** (Dec 2026): height (a check-in measurement); vitals as `vital` records (heart-rate variability (RMSSD), blood pressure with body position and arm, blood glucose with specimen and meal timing, blood oxygen, breathing rate, body, basal and skin temperature, VO2 max with how it was measured); floors climbed and wheelchair pushes (Today tiles); running speed and power during workouts (the workout view uses recorded speed for pace when there's no route, and adds a power chart and average/max); mindfulness sessions (Today tile with minutes). Vitals and mindfulness are their own share categories and are **off unless chosen** per account (`SharePolicy.OPT_IN`). Skin temperature and mindfulness are only asked for when the phone's HC supports them. The website's Vitals page shows each type's latest reading, average and range, a chart and the readings (7/30/90 days; glucose in mg/dL and temperatures in °F for imperial). When the kinds of data read change (an update adds some, or a permission is granted), the old change token is finished off and the new kinds' history is read for each account as far back as its history choice, so nothing needs sending again by hand. Not read: cycle tracking (left out on purpose). *Not yet:* tablet layouts, MapLibre. (HC write-back: on the back burner.)
- Server: sync API (change feed), accounts (single user + admin), Postgres schema for samples, sessions, body comp and nutrition totals.
- Calorie engine v1: BMR, adaptive TDEE, goal modes, safety floor, breakdown view.
- Web dashboard: today plus trends, date-range reports, CSV/JSON export.
- **Health Connect history import** on first connect, so the dashboard, HR timeline and adaptive TDEE are useful immediately with no waiting period. HC only lets apps read data older than 30 days with the `READ_HEALTH_DATA_HISTORY` permission, so request it and handle a refusal gracefully. Imports are idempotent, keyed by HC record id.
- Optionally import my SparkyFitness history as well (via its export).
- HR analytics view (§2a).
- **Exit criteria:** after importing history, compare daily calorie targets with Sparky over the same past weeks. They must agree, or the difference must be explainable from the breakdown. Then retire Sparky.

**Phase 2: complete personal and family**
- Progress photos (front, side and back, retroactive, compare). Route/activity file import (GPX, KML, KMZ, TCX, FIT).
- Native food diary (OFF/USDA, barcode), meal plans, strength workouts (wger DB), sleep, fasting, cycle, meds, water, mood.
- Family sharing with granular permissions. Calorie cycling and weekly plans.
- docker-compose polish, backups, OIDC, passkeys.

**Phase 3: gym portal and multi-portal**
- Orgs, roles and invites. Coach view limited by consent. Programs and assignments. Member-controlled sharing of exercise sessions and food/meal entries with the coach, with comment threads and photos on anything shared.
- Member web portal (not app-only). Coach ↔ member messaging and forum-style groups.
- Multiple accounts in the app: Add account, per-account share settings (including GPS route privacy), consent screens, HC history sync on setup (optional time limit), revocation and deletion protocol.
- Helm and Terraform.

**Phase 4: extras**
- Leaderboards, UnifiedPush, Home Assistant integration, MCP / bring-your-own-LLM (local first). An iOS app is possible at any point (see §4 "iOS readiness") but needs someone with an iPhone.

## 8. Testing strategy
- **Fake data generator and fake user:** a seeded generator that produces realistic months of HC-shaped data. That means all-day HR with sleep dips, runs and evening walks with GPS routes, HR, elevation and calories, group classes, weigh-ins with composition, water from a drinks app, and Chompass-style nutrition. It's used for unit tests, dev databases, demos and screenshots. No real personal data goes into the repo. Since Dec 2026 it also copies the *shape* of real Health Connect data (learned from aggregate counts of a real export that stays on the developer's machine and is never committed): the phone and the watch both count steps at different granularity, tracking apps write distance records next to workouts, many nights are split into 2–3 sleep sessions with gaps and the odd overlap, and seeded users weigh in four days a week.
- Calorie engine: unit tests plus golden datasets from the generator, with known expected TDEE.
- Android: tests with a fake HC client (it can also load generated data into the emulator's Health Connect). Screenshots come only from the emulator with fake data.
- API: contract tests from the OpenAPI spec. Migration tests up and down.
- E2E: compose stack + Playwright for web.

## 9. Open questions (need my decision)
Decided (2026-12-05):
- **License:** AGPL-3.0.
- **Stack:** Kotlin/Ktor server + KMP shared engine + Kotlin/Compose Android.
- **Food logging:** keep Chompass for now; AnvilFit only ingests HC Nutrition.
- **Everfit lessons:** captured in §3.

- **Gym portal:** same server, multi-tenant, with subdomains in hosted mode (§6).
- **Map tiles:** OSM's servers by default, with an alternative source configurable (§3).

- **Name: AnvilFit** (decided 2026-12-05). It sits alongside Iron, Forge and Gravel.

### AnvilFit: name notes
- Checked on 2026-12-05:
  - GitHub: 1 repo named anvilfit.
  - F-Droid: no app by that name.
  - Domains: `anvilfit.app`, `anvilfit.dev` and `anvilfit.fit` had no DNS records, so they are probably free. `anvilfit.com` and `anvil.fit` are taken.
- Nearest existing product: "Anvil Workout", a small paid iOS strength app (developer IAMJARL). It's a different name and a different platform, but keep the branding distinct from it.
- **To do before public launch:**
  - Register the domains (at least `.app` and `.fit`).
  - Do a trademark search (USPTO, EUIPO, CIPO).
  - Reserve the GitHub org, the F-Droid package id (e.g. `fit.anvil.app` or `app.anvilfit`) and any social handles.

No open questions remain from draft 1. The next step is Phase 0.
