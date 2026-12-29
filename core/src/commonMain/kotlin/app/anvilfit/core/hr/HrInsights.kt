// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.hr

import app.anvilfit.core.energy.Sex
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

@Serializable
enum class InsightLevel { GOOD, INFO, WATCH, SEE_DOCTOR }

/**
 * One plain-language comment on someone's heart rate. [title] and [text] are English; [message] and [params]
 * let an app show it in another language (the web's message files have `heart.insight.<message>`).
 */
@Serializable
data class Insight(
    val key: String, val level: InsightLevel, val title: String, val text: String,
    val message: String = key, val params: Map<String, String> = emptyMap(),
)

/** What the insights look at. Everything is optional: missing data means fewer insights. */
data class HrInsightInput(
    val ageYears: Int?,
    val sex: Sex?,
    /** Resting HR per day, oldest first (the last ~4 weeks). */
    val restingDaily: List<Int>,
    /** Seconds in each zone (0 = below zone 1) during workouts in the last 7 days. */
    val weekZoneSeconds: Map<Int, Int>,
    val workoutsThisWeek: Int,
    val maxHr: Int,
    /** True when [maxHr] comes from age, not from the user. */
    val maxHrEstimated: Boolean,
    /** Highest reading in the last ~4 weeks. */
    val peakObserved: Int?,
    /** Readings well above resting outside workouts, last 7 days. */
    val elevatedThisWeek: Int,
)

/**
 * Wellness feedback on heart rate. The rules and numbers are documented in docs/hr-insights.md.
 * Not medical advice; readings far outside normal ranges suggest talking to a doctor.
 */
object HrInsights {

    /** Resting HR bands by age group (upper bound of each band, bpm). See docs/hr-insights.md. */
    enum class RestingBand(val label: String) { ATHLETE("athlete"), EXCELLENT("excellent"), GOOD("good"), ABOVE_AVERAGE("above average"), AVERAGE("average"), BELOW_AVERAGE("below average"), POOR("poor") }

    private val ageGroups = listOf(25, 35, 45, 55, 65, Int.MAX_VALUE)
    // Upper bounds for athlete … below average; above the last one is "poor".
    private val male = listOf(
        listOf(55, 61, 65, 69, 73, 81), listOf(54, 61, 65, 70, 74, 81), listOf(56, 62, 66, 70, 75, 82),
        listOf(57, 63, 67, 71, 76, 83), listOf(56, 61, 67, 71, 75, 81), listOf(55, 61, 65, 69, 73, 79),
    )
    private val female = listOf(
        listOf(60, 65, 69, 73, 78, 84), listOf(59, 64, 68, 72, 76, 82), listOf(59, 64, 69, 73, 78, 84),
        listOf(60, 65, 69, 73, 77, 83), listOf(59, 64, 68, 73, 77, 83), listOf(59, 64, 68, 72, 76, 84),
    )

    fun restingBand(bpm: Int, ageYears: Int, sex: Sex): RestingBand {
        val group = ageGroups.indexOfFirst { ageYears <= it }
        val bounds = (if (sex == Sex.MALE) male else female)[group]
        val i = bounds.indexOfFirst { bpm <= it }
        return if (i == -1) RestingBand.POOR else RestingBand.entries[i]
    }

    fun build(input: HrInsightInput): List<Insight> {
        val out = ArrayList<Insight>()
        val recent = input.restingDaily.takeLast(7)
        val restingNow = recent.takeIf { it.size >= 3 }?.average()?.roundToInt()

        // ---- resting heart rate: level ----
        if (restingNow != null) {
            when {
                restingNow > 100 -> out += Insight("resting-high", InsightLevel.SEE_DOCTOR, "Resting heart rate above 100",
                    "Your resting heart rate has averaged $restingNow bpm this week. A resting rate above 100 bpm is higher than normal for adults. " +
                        "It can come from illness, fever, stress, caffeine or some medicines, but it's worth checking with a doctor, especially if it stays high.",
                    "resting_high", mapOf("bpm" to "$restingNow"))
                restingNow < 40 && input.workoutsThisWeek < 3 -> out += Insight("resting-very-low", InsightLevel.SEE_DOCTOR, "Very low resting heart rate",
                    "Your resting heart rate has averaged $restingNow bpm this week. Rates this low are common in endurance athletes, " +
                        "but if you feel dizzy, faint or unusually tired, talk to a doctor.",
                    "resting_very_low", mapOf("bpm" to "$restingNow"))
                input.ageYears != null && input.sex != null -> {
                    val band = restingBand(restingNow, input.ageYears, input.sex)
                    val who = "${if (input.sex == Sex.MALE) "men" else "women"} ${ageLabel(input.ageYears)}"
                    val level = when (band) {
                        RestingBand.ATHLETE, RestingBand.EXCELLENT, RestingBand.GOOD -> InsightLevel.GOOD
                        RestingBand.ABOVE_AVERAGE, RestingBand.AVERAGE -> InsightLevel.INFO
                        else -> InsightLevel.WATCH
                    }
                    val tip = when (band) {
                        RestingBand.ATHLETE -> " That's typical of people who train regularly."
                        RestingBand.BELOW_AVERAGE, RestingBand.POOR -> " Regular aerobic exercise, good sleep and less stress usually bring it down over a few months."
                        else -> ""
                    }
                    out += Insight("resting-band", level, "Resting heart rate: ${band.label}",
                        "Your resting heart rate of $restingNow bpm is in the ${band.label} range for $who.$tip",
                        "resting_band", mapOf("bpm" to "$restingNow", "band" to band.name, "sex" to input.sex.name, "age" to ageGroup(input.ageYears)))
                }
                else -> out += Insight("resting-level", InsightLevel.INFO, "Resting heart rate $restingNow bpm",
                    "Add your birth date and sex in Settings to see how this compares with others your age.",
                    "resting_level", mapOf("bpm" to "$restingNow"))
            }
        }

        // ---- resting heart rate: trend against the weeks before ----
        val baseline = input.restingDaily.dropLast(7).takeLast(21)
        if (restingNow != null && baseline.size >= 7) {
            val base = baseline.average()
            val diff = restingNow - base
            if (diff >= 5) out += Insight("resting-rising", InsightLevel.WATCH, "Resting heart rate is up",
                "This week's resting heart rate is ${diff.roundToInt()} bpm above your usual ${base.roundToInt()}. " +
                    "That often means poor sleep, stress, alcohol, a coming cold or training harder than you're recovering from. Consider an easier few days.",
                "resting_rising", mapOf("diff" to "${diff.roundToInt()}", "usual" to "${base.roundToInt()}"))
            else if (diff <= -3) out += Insight("resting-falling", InsightLevel.GOOD, "Resting heart rate is down",
                "This week's resting heart rate is ${(-diff).roundToInt()} bpm below your usual ${base.roundToInt()}: a common sign of improving fitness and good recovery.",
                "resting_falling", mapOf("diff" to "${(-diff).roundToInt()}", "usual" to "${base.roundToInt()}"))
        }

        // ---- training load this week (zones) ----
        val z = input.weekZoneSeconds
        val totalMin = z.values.sum() / 60
        if (input.workoutsThisWeek > 0 && totalMin > 0) {
            val moderate = ((z[2] ?: 0) + (z[3] ?: 0)) / 60
            val vigorous = ((z[4] ?: 0) + (z[5] ?: 0)) / 60
            val easy = ((z[1] ?: 0) + (z[2] ?: 0)) / 60
            val equivalent = moderate + 2 * vigorous
            out += if (equivalent >= 150) Insight("activity-goal", InsightLevel.GOOD, "Weekly activity goal met",
                "In the last 7 days you did $moderate min of moderate (zones 2–3) and $vigorous min of vigorous (zones 4–5) exercise. " +
                    "That meets the common guideline of 150 minutes of moderate activity a week (vigorous minutes count double).",
                "activity_met", mapOf("moderate" to "$moderate", "vigorous" to "$vigorous"))
            else Insight("activity-goal", InsightLevel.INFO, "${150 - equivalent} more minutes this week",
                "In the last 7 days you did $moderate min of moderate (zones 2–3) and $vigorous min of vigorous (zones 4–5) exercise. " +
                    "The common guideline is 150 minutes of moderate activity a week; vigorous minutes count double.",
                "activity_short", mapOf("moderate" to "$moderate", "vigorous" to "$vigorous", "more" to "${150 - equivalent}"))
            if (input.workoutsThisWeek >= 3 && totalMin >= 60 && vigorous > totalMin / 2) out += Insight("mostly-hard", InsightLevel.WATCH, "Most of your training was hard",
                "Over half of this week's workout time was in zones 4–5. Many coaches suggest doing most training at an easy pace (zones 1–2) and keeping hard sessions to one or two a week, for better recovery and endurance.", "mostly_hard")
            else if (totalMin >= 60 && easy >= totalMin * 0.6) out += Insight("mostly-easy", InsightLevel.GOOD, "Good easy base",
                "Most of this week's workout time was in zones 1–2, which builds endurance with little strain.", "mostly_easy")
        }

        // ---- max heart rate: zones may be off ----
        val peak = input.peakObserved
        if (peak != null && peak > input.maxHr + 3) {
            out += Insight("max-hr", InsightLevel.INFO, "Your zones may be set too low",
                "You reached $peak bpm recently, above the ${input.maxHr} bpm max heart rate your zones use" +
                    (if (input.maxHrEstimated) " (estimated from your age)" else "") +
                    ". If that reading was real and not a sensor glitch, set your max heart rate to $peak in Settings so your zones fit you.",
                if (input.maxHrEstimated) "max_hr_estimated" else "max_hr", mapOf("peak" to "$peak", "max" to "${input.maxHr}"))
        }

        if (input.elevatedThisWeek >= 3) out += Insight("elevated", InsightLevel.INFO, "Raised heart rate outside workouts",
            "Your heart rate was well above resting ${input.elevatedThisWeek} times this week outside recorded workouts (marked ⚠ on the chart). " +
                "Usually that's unrecorded activity, stairs, stress or caffeine. If it happens at rest with palpitations, dizziness or breathlessness, see a doctor.",
            "elevated", mapOf("count" to "${input.elevatedThisWeek}"))

        return out
    }

    /** The age group of the resting-HR table, as an id for translations. */
    private fun ageGroup(age: Int) = when {
        age <= 25 -> "18_25"
        age <= 35 -> "26_35"
        age <= 45 -> "36_45"
        age <= 55 -> "46_55"
        age <= 65 -> "56_65"
        else -> "over_65"
    }

    private fun ageLabel(age: Int) = when {
        age <= 25 -> "aged 18–25"
        age <= 35 -> "aged 26–35"
        age <= 45 -> "aged 36–45"
        age <= 55 -> "aged 46–55"
        age <= 65 -> "aged 56–65"
        else -> "over 65"
    }
}
