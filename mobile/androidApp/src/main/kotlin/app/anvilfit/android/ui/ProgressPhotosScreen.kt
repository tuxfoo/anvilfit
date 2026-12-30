// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.SyncRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate

private val POSES = listOf(Payloads.Pose.FRONT, Payloads.Pose.SIDE, Payloads.Pose.BACK)

@Composable
private fun poseName(p: Payloads.Pose): String = stringResource(when (p) {
    Payloads.Pose.FRONT -> R.string.photos_front; Payloads.Pose.SIDE -> R.string.photos_side
    Payloads.Pose.BACK -> R.string.photos_back; Payloads.Pose.OTHER -> R.string.photos_other
})

private fun SyncRecord.photoPayload() = runCatching { Payloads.decode(Payloads.ProgressPhoto.serializer(), this) }.getOrNull()
private fun SyncRecord.pose() = photoPayload()?.pose
private fun SyncRecord.media(): String? = photoPayload()?.photos?.firstOrNull()

/**
 * Progress photos, like the website's check-ins: take or choose front, side and back (dated from the
 * first photo's own date, else now), and the gallery by date (tap one for full size, or to delete it).
 * Online only. An assigned coach sees their entries and any photos the member shares.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProgressPhotosScreen(vm: AppViewModel, id: String, onBack: () -> Unit, member: String? = null) {
    val accounts by vm.accounts.collectAsState()
    val account = accounts.firstOrNull { it.id == id } ?: run { onBack(); return }
    val res = LocalResources.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var subject by remember { mutableStateOf<AppViewModel.PhotoMember?>(null) }
    var list by remember { mutableStateOf<List<SyncRecord>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<SyncRecord?>(null) }
    // Pose name to the picked picture's Uri (kept through rotation).
    var picked by rememberSaveable { mutableStateOf(mapOf<String, String>()) }
    var pose by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraUri by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(reload) {
        error = null
        if (member != null && subject == null) {
            subject = vm.photoMember(id, member).getOrElse {
                error = res.errorText(it, R.string.photos_load_failed)
                return@LaunchedEffect
            }
        }
        vm.progressPhotos(id, member).fold({ list = it }, {
            error = res.errorText(it, R.string.photos_load_failed)
            list = null
        })
    }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val p = pose; if (uri != null && p != null) picked = picked + (p to uri.toString())
    }
    val take = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val p = pose; val u = cameraUri; if (ok && p != null && u != null) picked = picked + (p to u)
    }
    fun cameraFile(): Uri {
        val dir = java.io.File(context.cacheDir, "photos").apply { mkdirs() }
        val f = java.io.File.createTempFile("progress", ".jpg", dir)
        return FileProvider.getUriForFile(context, context.packageName + ".photos", f)
    }
    fun clearCameraFiles(sent: Collection<String>) {
        java.io.File(context.cacheDir, "photos").listFiles()?.forEach { f ->
            if (FileProvider.getUriForFile(context, context.packageName + ".photos", f).toString() in sent) f.delete()
        }
    }
    // The app declares the camera permission (for barcodes), and then Android won't start the camera
    // app for it until that's granted: ask first. Without a camera app, say so instead of failing.
    fun startCamera() {
        val u = cameraFile(); cameraUri = u.toString()
        runCatching { take.launch(u) }.onFailure { error = res.getString(R.string.photos_no_camera) }
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera() else error = res.getString(R.string.photos_camera_denied)
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(subject?.let { stringResource(R.string.photos_for, it.name) } ?: stringResource(R.string.photos_title)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
        )
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val target = subject
                if (member != null && target == null) return@Column NotYet(error) { reload++ }
                val zone = target?.zone ?: vm.zoneOf(id)
                if (target != null) Text(stringResource(R.string.photos_coach_hint, target.name), style = MaterialTheme.typography.bodyMedium)
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error)
                    if (list == null) TextButton(onClick = { reload++ }) { Text(stringResource(R.string.common_retry)) }
                }
                if (!account.paused) Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.photos_add), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                        Text(stringResource(R.string.photos_add_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        POSES.forEach { p ->
                            val name = poseName(p)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                                    picked[p.name]?.let { LocalThumb(it.toUri(), name) }
                                }
                                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                val takeLabel = stringResource(R.string.photos_take_pose, name)
                                val chooseLabel = stringResource(R.string.photos_choose_pose, name)
                                val removeLabel = stringResource(R.string.photos_remove_pose, name)
                                if (picked[p.name] != null) TextButton(enabled = !saving, onClick = { picked = picked - p.name }, modifier = Modifier.semantics { contentDescription = removeLabel }) { Text(stringResource(R.string.photos_remove)) }
                                else {
                                    TextButton(enabled = !saving, onClick = {
                                        pose = p.name; error = null
                                        if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) startCamera()
                                        else cameraPermission.launch(android.Manifest.permission.CAMERA)
                                    }, modifier = Modifier.semantics { contentDescription = takeLabel }) { Text(stringResource(R.string.photos_take)) }
                                    TextButton(enabled = !saving, onClick = { pose = p.name; choose.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, modifier = Modifier.semantics { contentDescription = chooseLabel }) { Text(stringResource(R.string.photos_choose)) }
                                }
                            }
                        }
                        Button(enabled = picked.isNotEmpty() && !saving, onClick = {
                            saving = true; error = null
                            scope.launch {
                                val sent = picked
                                val e = vm.addProgressPhotos(id, sent.mapKeys { Payloads.Pose.valueOf(it.key) }.mapValues { it.value.toUri() }, zone, member)
                                saving = false
                                if (e != null) error = e else { picked = emptyMap(); withContext(Dispatchers.IO) { clearCameraFiles(sent.values) }; reload++ }
                            }
                        }) {
                            if (saving) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Text(stringResource(R.string.photos_save))
                        }
                    }
                }

                val l = list
                val byDay = l.orEmpty().groupBy { Instant.ofEpochMilli(it.startTime.toEpochMilliseconds()).atZone(zone).toLocalDate() }
                fun dayLabel(day: LocalDate) = res.dateText(day, if (day.year == LocalDate.now(zone).year) "EEEdMMM" else "EEEdMMMy")
                if (byDay.size >= 2) Compare(byDay, ::dayLabel) { m -> vm.photo(id, m, thumb = false, member = member) }
                when {
                    l == null -> if (error == null) CircularProgressIndicator(Modifier.padding(16.dp).size(32.dp))
                    l.isEmpty() -> Text(stringResource(R.string.photos_none), style = MaterialTheme.typography.bodyMedium)
                    else -> byDay.forEach { (day, recs) ->
                        // Front, side, back, then the rest, as on the website.
                        val shown = recs.filter { it.media() != null }.sortedBy { it.pose()?.ordinal ?: 9 }
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(dayLabel(day), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
                                for (row in shown.chunked(3)) {
                                    val ids = row.mapNotNull { it.media() }
                                    androidx.compose.runtime.key(ids) {
                                        Photos(
                                            ids, { m, thumb -> vm.photo(id, m, thumb, member) },
                                            fullLabel = stringResource(R.string.photos_title),
                                            captions = row.map { r -> r.pose()?.let { poseName(it) } ?: "" },
                                            canDelete = { m -> canDeleteProgressPhoto(target?.coachTag, row.first { it.media() == m }.photoPayload()?.enteredBy) },
                                            onDelete = { m -> deleting = row.firstOrNull { it.media() == m } },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (member == null) Text(stringResource(R.string.photos_private), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    deleting?.let { r ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.photos_delete_title)) },
            text = { Text(subject?.let { stringResource(R.string.photos_delete_member, it.name) } ?: stringResource(R.string.photos_delete_body)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    scope.launch { vm.deleteProgressPhoto(id, r, member)?.let { error = it } ?: reload++ }
                }) { Text(stringResource(R.string.photos_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

/** Two dates side by side for one pose (oldest and newest at first), like the website's Compare. */
@Composable
private fun Compare(byDay: Map<LocalDate, List<SyncRecord>>, dayLabel: (LocalDate) -> String, load: suspend (String) -> Bitmap?) {
    val days = byDay.keys.sortedDescending()
    var a by rememberSaveable { mutableStateOf(days.last().toString()) }
    var b by rememberSaveable { mutableStateOf(days.first().toString()) }
    var pose by rememberSaveable { mutableStateOf(Payloads.Pose.FRONT.name) }
    val p = Payloads.Pose.valueOf(pose)
    val poseLabel = poseName(p)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.photos_compare), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Picker(stringResource(R.string.photos_from), days.map { it.toString() to dayLabel(it) }, a) { a = it }
                Picker(stringResource(R.string.photos_to), days.map { it.toString() to dayLabel(it) }, b) { b = it }
                Picker(stringResource(R.string.photos_pose), POSES.map { it.name to poseName(it) }, pose) { pose = it }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (key in listOf(a, b)) {
                    val day = runCatching { LocalDate.parse(key) }.getOrNull()
                    val media = day?.let { byDay[it] }?.firstOrNull { it.pose() == p }?.media()
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (media == null) Text(stringResource(R.string.photos_none_that_day, poseLabel.lowercase()), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
                            else {
                                val bmp by produceState<Bitmap?>(null, media) { value = load(media) }
                                val alt = stringResource(R.string.photos_pose_on, poseLabel, day?.let(dayLabel).orEmpty())
                                bmp?.let { Image(it.asImageBitmap(), alt, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                                    ?: CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                            }
                        }
                        Text(day?.let(dayLabel).orEmpty(), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

/** A labelled choice from a short list, as a button that opens a menu. */
@Composable
private fun Picker(label: String, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        androidx.compose.material3.OutlinedButton(onClick = { open = true }) {
            Text("$label: ${options.firstOrNull { it.first == selected }?.second.orEmpty()}")
        }
        androidx.compose.material3.DropdownMenu(open, onDismissRequest = { open = false }) {
            options.forEach { (key, text) ->
                androidx.compose.material3.DropdownMenuItem(text = { Text(text) }, onClick = { onSelect(key); open = false })
            }
        }
    }
}
