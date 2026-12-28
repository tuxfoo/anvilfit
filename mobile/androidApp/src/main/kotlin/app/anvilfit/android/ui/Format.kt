// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.content.res.Resources
import android.content.pm.PackageManager
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.anvilfit.android.R
import app.anvilfit.core.model.MealType
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.time.Instant

/*
 * Words and dates shared by the screens, in the app's language. Resources extensions rather than
 * composables so they also work inside lambdas (joinToString, let); screens pass LocalResources.current.
 */

private fun Resources.locale(): Locale = configuration.locales[0]

/** "45 min", "1 h 5 min", "8 h". */
fun Resources.hm(minutes: Long): String = when {
    minutes < 60 -> getString(R.string.duration_min, minutes)
    minutes % 60 == 0L -> getString(R.string.duration_h, minutes / 60)
    else -> getString(R.string.duration_h_min, minutes / 60, minutes % 60)
}

/** Mood 1 (awful) to 5 (great). */
fun Resources.moodName(mood: Int): String =
    listOf(R.string.mood_awful, R.string.mood_bad, R.string.mood_okay, R.string.mood_good, R.string.mood_great).getOrNull(mood - 1)?.let(::getString).orEmpty()

val MOOD_FACES = listOf("😣", "🙁", "😐", "🙂", "😄")

fun Resources.mealLabel(t: MealType): String = getString(when (t) {
    MealType.BREAKFAST -> R.string.meal_breakfast
    MealType.LUNCH -> R.string.meal_lunch
    MealType.DINNER -> R.string.meal_dinner
    MealType.SNACK -> R.string.meal_snacks
    MealType.UNKNOWN -> R.string.meal_other
})

/** A date in the phone's own order, from a skeleton such as "EEEdMMM" ("Mon 7 Dec", "Mon, Dec 7"). */
fun Resources.dateText(d: LocalDate, skeleton: String = "EEEdMMM"): String =
    d.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale(), skeleton), locale()))

/** "Today", "Yesterday", or the date. */
fun Resources.dayTitle(d: LocalDate, today: LocalDate): String = when (d) {
    today -> getString(R.string.day_today)
    today.minusDays(1) -> getString(R.string.day_yesterday)
    else -> dateText(d)
}

/** A clock time in [zone]; [withDay] adds "today", "yesterday" or the date. */
fun Resources.clock(zone: ZoneId, t: Instant, withDay: Boolean = false): String {
    val z = java.time.Instant.ofEpochMilli(t.toEpochMilliseconds()).atZone(zone)
    val time = z.toLocalTime().format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale()))
    if (!withDay) return time
    val d = z.toLocalDate(); val today = LocalDate.now(zone)
    return when (d) {
        today -> getString(R.string.clock_today, time)
        today.minusDays(1) -> getString(R.string.clock_yesterday, time)
        else -> getString(R.string.clock_on_day, dateText(d, "dMMM"), time)
    }
}

/** Numbers with the phone's separators: "%,d" and "%.1f" in its locale. */
fun Resources.num(n: Long): String = String.format(locale(), "%,d", n)
/** Where an entry came from: AnvilFit, a file import, an app name or its package. */
@Composable
fun Resources.originLabel(origin: String): String = when {
    origin == app.anvilfit.core.model.Provenance.ORIGIN_ANVILFIT -> "AnvilFit"
    origin.startsWith(app.anvilfit.core.model.Provenance.IMPORT_PREFIX) -> getString(R.string.origin_file, origin.removePrefix(app.anvilfit.core.model.Provenance.IMPORT_PREFIX).uppercase())
    else -> app.anvilfit.core.model.Origins.appName(origin) ?: key(origin, locale()) {
        val pm = LocalContext.current.packageManager
        produceState(origin) {
            value = withContext(Dispatchers.IO) {
                localOriginLabel(origin) {
                    pm.getApplicationInfo(it, PackageManager.ApplicationInfoFlags.of(0)).loadLabel(pm)
                }
            }
        }.value
    }
}

internal fun localOriginLabel(origin: String, lookup: (String) -> CharSequence?): String = try {
    lookup(origin)?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: origin
} catch (_: PackageManager.NameNotFoundException) {
    origin // Uninstalled, hidden by Android, or recorded on another phone.
} catch (_: SecurityException) {
    origin
}

fun Resources.dec(x: Double, digits: Int = 1): String = String.format(locale(), "%.${digits}f", x)

/** A distance in the account's units: "5.2 km" or "3.2 mi" ([digits] decimals). */
fun Resources.distance(m: Double, units: app.anvilfit.core.model.UnitSystem, digits: Int = 1): String =
    if (units == app.anvilfit.core.model.UnitSystem.IMPERIAL) getString(R.string.unit_mi, dec(m / 1609.344, digits)) else getString(R.string.unit_km, dec(m / 1000, digits))

/** A weight in the account's units: "82.4 kg" or "181.7 lb". */
fun Resources.weight(kg: Double, units: app.anvilfit.core.model.UnitSystem): String =
    if (units == app.anvilfit.core.model.UnitSystem.IMPERIAL) getString(R.string.unit_lb, dec(kg / 0.45359237)) else getString(R.string.unit_kg, dec(kg))

/** A workout type ("STRENGTH_TRAINING") by name: the app's string when it has one, else "Strength training". */
@android.annotation.SuppressLint("DiscouragedApi") // The type names are open-ended: looked up by name, with a fallback.
fun Resources.exerciseName(type: String): String {
    val id = getIdentifier("exercise_" + type.lowercase(), "string", R::class.java.`package`!!.name)
    return if (id != 0) getString(id) else type.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
}

/** A clock time in the phone's style ("23:00", "11:00 PM"). */
fun Resources.timeText(t: java.time.LocalTime): String = t.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale()))

/** A date and time ("Mon 7 Dec, 23:00"). */
fun Resources.dateTimeText(t: java.time.LocalDateTime): String = getString(R.string.date_time, dateText(t.toLocalDate()), timeText(t.toLocalTime()))

/** "Every day", "Weekdays", "Weekly (from Sun)", "Mon, Wed", "On 7 Dec". */
fun Resources.repeatLabel(t: app.anvilfit.core.tasks.TaskInfo): String {
    fun dayName(iso: Int) = java.time.DayOfWeek.of(iso).getDisplayName(java.time.format.TextStyle.SHORT, locale())
    return when (t.repeat) {
        "DAILY" -> getString(R.string.repeat_daily)
        "WEEKDAYS" -> getString(R.string.repeat_weekdays)
        "WEEKLY" -> getString(R.string.repeat_weekly, dayName(LocalDate.parse(t.date).dayOfWeek.value))
        "DAYS" -> t.weekdays.joinToString(", ") { dayName(it) }
        else -> getString(R.string.repeat_once, runCatching { dateText(LocalDate.parse(t.date), "dMMMy") }.getOrDefault(t.date))
    }
}

/** "3 days in a row", "2 weeks in a row". */
fun Resources.streakLabel(t: app.anvilfit.core.tasks.TaskInfo, n: Int): String =
    getQuantityString(if (t.repeat == "WEEKLY") R.plurals.streak_weeks else R.plurals.streak_days, n, n)

/** A task result ("1:45", "32 reps", "1.20 km"): core's format, with the words translated. */
fun Resources.resultText(m: app.anvilfit.core.tasks.Measure, v: Double, units: app.anvilfit.core.model.UnitSystem): String =
    if (m.kind == "reps") Math.round(v).let { getQuantityString(R.plurals.result_reps, it.toInt(), num(it)) }
    else app.anvilfit.core.tasks.TaskResults.format(m, v, units)

/** The unit a result is typed in ("reps" translated; symbols such as km kept). */
fun Resources.inputUnit(m: app.anvilfit.core.tasks.Measure, units: app.anvilfit.core.model.UnitSystem): String =
    if (m.kind == "reps") getString(R.string.result_reps_unit) else app.anvilfit.core.tasks.TaskResults.inputUnit(m, units)

/** "45 s" under a minute, else "1:30" (or "1:02:00"). */
fun Resources.workoutClock(seconds: Int): String = when {
    seconds < 60 -> getString(R.string.workout_seconds, seconds)
    seconds >= 3600 -> "%d:%02d:%02d".format(seconds / 3600, seconds % 3600 / 60, seconds % 60)
    else -> "%d:%02d".format(seconds / 60, seconds % 60)
}

/** A weight in the member's units ("12 kg", "26.5 lb"). */
fun Resources.weightText(kg: Double, units: app.anvilfit.core.model.UnitSystem): String {
    val imperial = units == app.anvilfit.core.model.UnitSystem.IMPERIAL
    val v = if (imperial) kg / 0.45359237 else kg
    val nf = java.text.NumberFormat.getNumberInstance(configuration.locales[0]).apply { maximumFractionDigits = if (imperial) 1 else 2 }
    return nf.format(v) + if (imperial) " lb" else " kg"
}

/** "3 × 8–12 · 12 kg · rest 1:30", as the website's targetText. */
fun Resources.targetText(t: app.anvilfit.core.exercises.ExerciseTarget?, units: app.anvilfit.core.model.UnitSystem): String {
    if (t == null) return ""
    val reps = t.reps?.replace(Regex("^(\\d+)\\s*-\\s*(\\d+)$"), "$1–$2")
    val sets = t.sets
    val head = when {
        sets != null && reps != null -> getString(R.string.workout_sets_reps, sets, reps)
        sets != null && t.seconds != null -> getString(R.string.workout_sets_time, sets, workoutClock(t.seconds!!))
        sets != null -> getQuantityString(R.plurals.workout_sets, sets, sets)
        reps != null -> getString(R.string.workout_reps, reps)
        else -> null
    }
    return listOfNotNull(
        head,
        t.weightKg?.let { weightText(it, units) },
        t.seconds?.takeIf { !(sets != null && reps == null) }?.let { workoutClock(it) },
        t.distanceM?.let { app.anvilfit.core.tasks.TaskResults.format(app.anvilfit.core.tasks.Measure("distance"), it, units) },
        t.restSeconds?.takeIf { it > 0 }?.let { getString(R.string.workout_rest, workoutClock(it)) },
    ).joinToString(" · ")
}
