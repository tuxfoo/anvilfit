// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.core.media.Attachments
import app.anvilfit.core.media.StoredFile
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

internal typealias FileReader = suspend (StoredFile, java.io.OutputStream) -> Unit

@Composable
internal fun rememberFiles(key: String, initial: List<StoredFile> = emptyList()) =
    rememberSaveable(key, stateSaver = Saver<List<StoredFile>, String>(
        save = { Json.encodeToString(it) }, restore = { Json.decodeFromString(it) }
    )) { mutableStateOf(initial) }

/** Keep the composer unchanged until the picker upload has either succeeded or failed. */
@Composable
internal fun rememberUpload(): (suspend () -> Unit) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val uploading = stringResource(R.string.attachment_uploading)
    if (busy) Dialog(onDismissRequest = {}) {
        CircularProgressIndicator(Modifier.semantics { contentDescription = uploading })
    }
    error?.let {
        AlertDialog(onDismissRequest = { error = null }, text = { ErrorNotice(it) },
            confirmButton = { TextButton(onClick = { error = null }) { Text(stringResource(android.R.string.ok)) } })
    }
    return { send ->
        busy = true
        scope.launch {
            try { send() } catch (e: Exception) { error = context.errorText(e, R.string.error_save) }
            finally { busy = false }
        }
    }
}

@Composable
internal fun FileChips(files: List<StoredFile>, read: FileReader, removable: Boolean = true, remove: ((StoredFile) -> Unit)? = null) {
    for (file in files) key(file.id) {
        var show by rememberSaveable { mutableStateOf(false) }
        val icon = when {
            file.type.startsWith("audio/") -> Icons.Outlined.AudioFile
            file.type.startsWith("video/") -> Icons.Outlined.VideoFile
            file.type == "application/pdf" -> Icons.Outlined.PictureAsPdf
            file.type == "text/csv" || "spreadsheet" in file.type -> Icons.Outlined.TableChart
            else -> Icons.Outlined.Description
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val size = Attachments.size(file.size)
            val options = stringResource(R.string.file_options, file.name, size)
            AssistChip(onClick = { show = true },
                modifier = Modifier.weight(1f, fill = false).heightIn(min = 48.dp).semantics { contentDescription = options },
                leadingIcon = { Icon(icon, null) }, label = {
                    Column {
                        Text(file.name)
                        Text(size)
                    }
                })
            if (remove != null) IconButton(enabled = removable, onClick = { remove(file) }) {
                Icon(Icons.Outlined.Close, stringResource(R.string.file_remove, file.name))
            }
        }
        if (show) FileActions(file, read) { show = false }
    }
}

@Composable
private fun FileActions(file: StoredFile, read: FileReader, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    fun download(destination: android.net.Uri?) {
        busy = true
        scope.launch {
            try {
                val cached = withContext(Dispatchers.IO) {
                    val dir = File(context.cacheDir, "attachments").apply { mkdirs() }
                    // Leave viewers time to read the granted URI, then prune old copies on the next download.
                    val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
                    dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
                    val name = requireNotNull(Attachments.filename(file.name))
                    val tmp = File.createTempFile("file-", "." + name.substringAfterLast('.'), dir)
                    try {
                        tmp.outputStream().use { read(file, it) }
                        if (destination != null) {
                            val out = requireNotNull(context.contentResolver.openOutputStream(destination, "wt"))
                            out.use { tmp.inputStream().use { input -> input.copyTo(it) } }
                        }
                        tmp
                    } catch (e: Exception) {
                        tmp.delete()
                        throw e
                    } finally {
                        if (destination != null) tmp.delete()
                    }
                }
                if (destination == null) {
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.photos", cached, file.name)
                    context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, file.type)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                }
                close()
            } catch (_: android.content.ActivityNotFoundException) {
                error = R.string.file_no_viewer
            } catch (_: Exception) {
                error = if (destination == null) R.string.file_download else R.string.error_write_file
            } finally { busy = false }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(file.type)) { it?.let(::download) }
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = { Text(file.name) },
        text = { if (busy) CircularProgressIndicator() else error?.let { ErrorNotice(stringResource(it)) } },
        confirmButton = { TextButton(enabled = !busy, onClick = { download(null) }) { Text(stringResource(R.string.file_open)) } },
        dismissButton = { TextButton(enabled = !busy, onClick = { save.launch(file.name) }) { Text(stringResource(R.string.file_save)) } })
}

/** What the one Attach button offers: pictures first (the most common), then the file types the server keeps. */
internal val ATTACH_TYPES = arrayOf(
    "image/*", "application/pdf", "text/plain", "text/csv", "audio/*", "video/mp4", "video/webm",
    "application/ogg", "application/mp4",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    "application/vnd.oasis.opendocument.text", "application/vnd.oasis.opendocument.spreadsheet",
    "application/vnd.oasis.opendocument.presentation",
)

// A reselected picture is already counted in the draft. It must not displace a new file.
internal fun <T> attachmentSelection(uris: List<T>, pictures: List<String>, room: Int): Pair<List<T>, Boolean> {
    val fresh = uris.distinct().filterNot { it.toString() in pictures }
    return fresh.take(room) to (fresh.size > room)
}

internal fun isPictureType(type: String?, fromName: () -> String?): Boolean {
    val mime = if (type.isNullOrBlank() || type.equals("application/octet-stream", true)) fromName() else type
    return mime?.startsWith("image/", ignoreCase = true) == true
}

/**
 * One Attach button for pictures and files alike. Pictures go to [onPictures] (sent as photos: shrunk, location removed);
 * anything else is uploaded as a file and goes to [onFiles].
 */
@Composable
internal fun AttachmentButtons(
    vm: AppViewModel, account: String, enabled: Boolean, pictures: List<String>, files: List<StoredFile>,
    onPictures: (List<String>) -> Unit, onFiles: (List<StoredFile>) -> Unit, retained: Int = 0,
) {
    val context = LocalContext.current
    val upload = rememberUpload()
    var overflow by remember { mutableStateOf(false) }
    val limit = Attachments.remaining(retained, files.size)
    val canAdd = enabled && pictures.size < limit
    val latestPictures by rememberUpdatedState(pictures)
    val latestFiles by rememberUpdatedState(files)
    if (overflow) AlertDialog(onDismissRequest = { overflow = false },
        text = { ErrorNotice(pluralStringResource(R.plurals.attachment_limit, Attachments.MAX, Attachments.MAX)) },
        confirmButton = { TextButton(onClick = { overflow = false }) { Text(stringResource(android.R.string.ok)) } })
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (!canAdd || uris.isEmpty()) return@rememberLauncherForActivityResult
        val room = Attachments.remaining(retained + latestPictures.size, latestFiles.size)
        val (chosen, skipped) = attachmentSelection(uris, latestPictures, room)
        overflow = skipped
        if (chosen.isEmpty()) return@rememberLauncherForActivityResult
        upload {
            val (images, others) = withContext(Dispatchers.IO) {
                chosen.partition(vm::isPictureAttachment).also { (pictures, _) ->
                    // Some providers only grant temporary access. Keep that grant usable for this session.
                    for (u in pictures) runCatching {
                        context.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                }
            }
            if (images.isNotEmpty()) onPictures((latestPictures + images.map { it.toString() }).distinct())
            var added = latestFiles
            for (u in others) { added = added + vm.uploadAttachment(account, u); onFiles(added) }
        }
    }
    val full = stringResource(R.string.attachment_full)
    IconButton(modifier = Modifier.semantics { if (!canAdd && enabled) stateDescription = full },
        enabled = canAdd, onClick = { picker.launch(ATTACH_TYPES) }) {
        Icon(Icons.Outlined.AttachFile, stringResource(R.string.attach))
    }
}
