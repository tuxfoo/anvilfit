// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.tools

import app.anvilfit.core.energy.GoalSettings
import app.anvilfit.core.energy.Sex
import app.anvilfit.core.fake.FakeDataGenerator
import app.anvilfit.core.fake.FakeSync
import app.anvilfit.core.model.ProfileSettings
import app.anvilfit.core.model.UserSettings
import app.anvilfit.server.auth.Accounts
import app.anvilfit.server.settings.SettingsRepository
import app.anvilfit.server.sync.SyncRepository
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import javax.sql.DataSource
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

/**
 * Development/demo only: creates a fake user with [days] of synthetic data ending today, as if a
 * phone had imported it from Health Connect. Never touches real users' data.
 */
object SeedFake {
    fun run(ds: DataSource, email: String, password: String, days: Int) {
        val accounts = Accounts(ds, registrationOpen = { true }, tokenLifetime = 1.days)
        // "coach@example.com" -> "Coach (fake)", so several fake accounts are told apart.
        val name = email.substringBefore('@').replace(Regex("[._-]+"), " ").trim()
            .replaceFirstChar { it.uppercase() }.ifEmpty { "Demo" } + " (fake)"
        val userId = accounts.register(email, password, name)
        val today = Clock.System.now().toLocalDateTime(TimeZone.UTC).date
        // Weigh-ins four days a week, like most people (see the generator for the rest of the real-world mess).
        val data = FakeDataGenerator().generate(
            today.minus(DatePeriod(days = days - 1)), days,
            weighInDays = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.SATURDAY),
        )
        SettingsRepository(ds).put(
            userId,
            UserSettings(
                profile = ProfileSettings(Sex.MALE, LocalDate(today.year - 40, 3, 15), 178.0),
                goals = GoalSettings(weeklyChangeKg = -0.4),
            ),
        )
        val sync = SyncRepository(ds)
        FakeSync.changes(data).chunked(SyncRepository.MAX_PAGE).forEach { batch ->
            val res = sync.push(userId, "seed", batch)
            check(res.rejected.isEmpty()) { "seed rejected: ${res.rejected.first()}" }
        }
        println("Seeded $email with $days days of fake data.")
    }
}
