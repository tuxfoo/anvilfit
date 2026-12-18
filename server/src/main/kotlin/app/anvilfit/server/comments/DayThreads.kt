// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.comments

import kotlinx.datetime.LocalDate
import java.sql.Date
import java.util.UUID
import javax.sql.DataSource

/** One comment thread per member per day, made the first time someone opens it. */
class DayThreads(private val ds: DataSource) {
    fun getOrCreate(member: UUID, day: LocalDate): UUID = ds.connection.use { c ->
        c.prepareStatement("INSERT INTO day_threads (id, member_id, day) VALUES (?, ?, ?) ON CONFLICT (member_id, day) DO NOTHING").use { st ->
            st.setObject(1, UUID.randomUUID()); st.setObject(2, member); st.setDate(3, Date.valueOf(day.toString())); st.executeUpdate()
        }
        c.prepareStatement("SELECT id FROM day_threads WHERE member_id = ? AND day = ?").use { st ->
            st.setObject(1, member); st.setDate(2, Date.valueOf(day.toString()))
            st.executeQuery().use { it.next(); it.getObject(1, UUID::class.java) }
        }
    }
}
