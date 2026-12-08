// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.exercises

import app.anvilfit.core.exercises.Workout
import app.anvilfit.server.tasks.Measure
import app.anvilfit.server.tasks.NewTask
import app.anvilfit.server.tasks.Repeat
import app.anvilfit.server.tasks.TaskPart

/**
 * A workout as a task: one part per exercise, with its target and a link to the exercise. The
 * member records the weight they used (weighted exercises), their time, distance or reps; steps
 * written in rather than from the library (a warm-up) are just ticked off.
 */
object WorkoutTasks {
    fun task(
        w: Workout, date: String, repeat: Repeat = Repeat.ONCE, weekdays: List<Int> = emptyList(), until: String? = null,
        memberIds: List<String> = emptyList(), groupIds: List<String> = emptyList(), title: String = w.name,
    ) = NewTask(
        title = title.take(100),
        details = w.description.ifBlank { null },
        memberIds = memberIds, groupIds = groupIds,
        date = date, repeat = repeat, weekdays = weekdays, until = until,
        parts = w.items.mapIndexed { i, item ->
            val t = item.target
            // Steps written in (a warm-up) are ticked off; exercises record a result.
            val measure = t.resultKind()?.takeIf { item.exerciseId != null }?.let { kind ->
                Measure(
                    kind = kind,
                    // A run's time: faster is better. A plank's: longer.
                    better = if (kind == "time" && t.distanceM != null) "lower" else "higher",
                    timerSeconds = t.seconds?.takeIf { kind == "time" && t.distanceM == null && it in 5..3600 },
                )
            }
            TaskPart(id = "e${i + 1}", title = item.name, details = item.note, measure = measure, exerciseId = item.exerciseId, target = t)
        },
    )
}
