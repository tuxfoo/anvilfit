// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.content.Intent
import android.provider.CalendarContract
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.android.net.SessionRow
import kotlinx.coroutines.launch
import kotlin.time.toJavaInstant

/**
 * Sessions from the member's coaches (from the server): book a place, cancel before the start, and
 * add a booking to the phone's calendar. Coaches publish and run sessions on the website.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleScreen(vm: AppViewModel, id: String, onBack: () -> Unit) {
    val accounts by vm.accounts.collectAsState()
    if (accounts.none { it.id == id }) { onBack(); return }
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var sessions by remember { mutableStateOf<List<SessionRow>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var bookingError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var cancelling by remember { mutableStateOf<SessionRow?>(null) }
    LaunchedEffect(reload) {
        error = null
        vm.sessions(id).fold({ sessions = it }, { error = res.errorText(it, R.string.schedule_load_failed) })
    }
    val zone = vm.zoneOf(id)
    fun book(s: SessionRow, on: Boolean) = scope.launch {
        bookingError = null
        busy = s.id
        val e = vm.book(id, s.id, on)
        busy = null
        bookingError = e
        reload++
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.schedule_title)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
            actions = { IconButton(onClick = { bookingError = null; reload++ }) { Icon(Icons.Default.Refresh, stringResource(R.string.tasks_refresh)) } },
        )
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.schedule_intro), style = MaterialTheme.typography.bodyMedium)
                bookingError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (sessions != null) error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                val list = sessions
                when {
                    list == null -> NotYet(error) { reload++ }
                    list.isEmpty() && error == null -> Text(stringResource(R.string.schedule_none), style = MaterialTheme.typography.bodyMedium)
                    else -> for ((day, items) in list.sortedBy { it.startsAt }.groupBy { it.startsAt.toJavaInstant().atZone(zone).toLocalDate() }) {
                        Text(res.dayTitle(day, java.time.LocalDate.now(zone)), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                        for (s in items) SessionCard(s, zone, busy == s.id, onBook = { book(s, true) }, onCancel = { cancelling = s })
                    }
                }
            }
        }
    }

    cancelling?.let { s ->
        AlertDialog(
            onDismissRequest = { cancelling = null },
            text = { Text(stringResource(R.string.schedule_confirm_cancel, s.title)) },
            confirmButton = { TextButton(onClick = { cancelling = null; book(s, false) }) { Text(stringResource(R.string.schedule_cancel_booking)) } },
            dismissButton = { TextButton(onClick = { cancelling = null }) { Text(stringResource(R.string.schedule_keep)) } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SessionCard(s: SessionRow, zone: java.time.ZoneId, busy: Boolean, onBook: () -> Unit, onCancel: () -> Unit) {
    val res = LocalResources.current
    val context = LocalContext.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val start = s.startsAt.toJavaInstant(); val end = s.endsAt.toJavaInstant()
    val started = start.isBefore(java.time.Instant.now())
    val left = (s.capacity - s.booked).coerceAtLeast(0)
    Card(
        Modifier.fillMaxWidth(),
        // A booking is outlined: the theme's containers are too dark for the muted lines.
        border = if (s.mine && !s.cancelled) androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${res.clock(zone, s.startsAt)}–${res.clock(zone, s.endsAt)} · ${s.title}", style = MaterialTheme.typography.titleSmall)
            Text(
                listOfNotNull(stringResource(R.string.schedule_with, s.coach.name), s.location.ifBlank { null }, s.groupName).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = muted,
            )
            if (s.description.isNotBlank()) Text(s.description, style = MaterialTheme.typography.bodyMedium)
            when {
                s.cancelled -> Text(stringResource(R.string.schedule_cancelled), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge)
                else -> {
                    if (!s.mine) Text(
                        if (left == 0) stringResource(R.string.schedule_full_short) else if (s.capacity == 1) stringResource(R.string.schedule_free) else pluralStringResource(R.plurals.schedule_places_left, left, left, s.capacity),
                        style = MaterialTheme.typography.bodySmall, color = if (left == 0) MaterialTheme.colorScheme.error else muted,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (s.mine) {
                            Text(stringResource(R.string.schedule_booked), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge, modifier = Modifier.align(Alignment.CenterVertically))
                            OutlinedButton(onClick = {
                                // The phone's own calendar app: no permission needed, works without Google.
                                val i = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start.toEpochMilli())
                                    .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end.toEpochMilli())
                                    .putExtra(CalendarContract.Events.TITLE, s.title)
                                    .putExtra(CalendarContract.Events.EVENT_LOCATION, s.location)
                                    .putExtra(CalendarContract.Events.DESCRIPTION, s.description)
                                runCatching { context.startActivity(i) }
                            }) { Text(stringResource(R.string.schedule_add_calendar)) }
                            if (!started) TextButton(onClick = onCancel, enabled = !busy) { Text(stringResource(R.string.schedule_cancel_booking)) }
                        } else if (!started && left > 0) FilledTonalButton(onClick = onBook, enabled = !busy) { Text(stringResource(R.string.schedule_book)) }
                    }
                }
            }
        }
    }
}
