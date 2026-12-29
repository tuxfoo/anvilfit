// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.anvilfit.android.R
import kotlinx.coroutines.delay
import java.io.File

/** Longest voice note: the server takes 3 minutes; this leaves room, like the website's recorder. */
private const val MAX_VOICE_MS = 178_000

/**
 * Records a voice note for a message: Opus in Ogg at 32 kbit/s (what the server takes, and under its
 * 1 MB request limit at full length), to a cache file that's deleted once sent or thrown away.
 */
internal class VoiceRecorder(private val context: Context) {
    var recording by mutableStateOf(false); private set
    var elapsedMs by mutableLongStateOf(0L); private set
    /** A finished recording, waiting to be sent. */
    var ready by mutableStateOf<File?>(null); private set
    var readyMs by mutableLongStateOf(0L); private set
    var failed by mutableStateOf(false); private set
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var started = 0L

    fun start() {
        clear(); failed = false
        val dir = File(context.cacheDir, "voice").apply { mkdirs() }
        val f = File.createTempFile("voice", ".ogg", dir)
        val r = MediaRecorder(context)
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.OGG)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.OPUS)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(48_000)
            r.setAudioEncodingBitRate(32_000)
            r.setMaxDuration(MAX_VOICE_MS)
            r.setOutputFile(f)
            r.setOnInfoListener { _, what, _ -> if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) stop() }
            r.prepare()
            r.start()
        } catch (e: Exception) {
            r.release(); f.delete(); failed = true; return
        }
        recorder = r; file = f; started = SystemClock.elapsedRealtime(); elapsedMs = 0; recording = true
    }

    fun tick() { if (recording) elapsedMs = SystemClock.elapsedRealtime() - started }

    /** Stops and keeps the recording (too short to be a note: thrown away). */
    fun stop() {
        val r = recorder ?: return
        val ms = SystemClock.elapsedRealtime() - started
        val ok = runCatching { r.stop() }.isSuccess
        r.release(); recorder = null; recording = false
        val f = file; file = null
        if (ok && ms >= 500 && f != null) { ready = f; readyMs = ms } else f?.delete()
    }

    /** Stops and throws the recording away. */
    fun cancel() {
        recorder?.let { runCatching { it.stop() }; it.release() }
        recorder = null; recording = false
        file?.delete(); file = null
    }

    /** Lets go of a finished recording (sent, so the view model deleted it, or thrown away). */
    fun clear() { missing = false; ready?.delete(); ready = null; readyMs = 0 }

    var missing by mutableStateOf(false); private set

    fun restore(name: String, duration: Long) {
        if (name.isEmpty()) return
        val f = File(File(context.cacheDir, "voice"), name)
        if (f.isFile) { ready = f; readyMs = duration } else missing = true
    }
}

@Composable
internal fun rememberVoiceRecorder(): VoiceRecorder {
    val context = LocalContext.current
    val r = rememberSaveable(saver = listSaver<VoiceRecorder, Any>(
        save = { listOf(it.ready?.name.orEmpty(), it.readyMs) },
        restore = { values -> VoiceRecorder(context.applicationContext).apply { restore(values[0] as String, values[1] as Long) } },
    )) { VoiceRecorder(context.applicationContext) }
    DisposableEffect(r) { onDispose { r.cancel() } }
    LaunchedEffect(r.recording) { while (r.recording) { r.tick(); delay(250) } }
    return r
}

private fun mmss(ms: Long): String = (ms / 1000).let { "%d:%02d".format(it / 60, it % 60) }

/** The microphone button for a message box (asks for the microphone the first time). */
@Composable
internal fun RecordVoiceButton(r: VoiceRecorder, enabled: Boolean) {
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) r.start() }
    IconButton(enabled = enabled && !r.recording && r.ready == null, onClick = {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) r.start()
        else permission.launch(Manifest.permission.RECORD_AUDIO)
    }) { Icon(Icons.Outlined.Mic, stringResource(R.string.voice_record)) }
}

/** While recording: the time, Stop and Cancel; afterwards: the note waiting to be sent, with Remove. */
@Composable
internal fun VoiceRecorderBar(r: VoiceRecorder) {
    val ready = r.ready
    if (r.missing) ErrorNotice(stringResource(R.string.voice_draft_missing))
    if (!r.recording && ready == null && !r.failed) return
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            r.recording -> {
                Text(stringResource(R.string.voice_recording, mmss(r.elapsedMs)), Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { r.stop() }) { Text(stringResource(R.string.voice_stop)) }
                TextButton(onClick = { r.cancel() }) { Text(stringResource(R.string.common_cancel)) }
            }
            ready != null -> {
                Text(stringResource(R.string.voice_ready, mmss(r.readyMs)), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { r.clear() }) { Text(stringResource(R.string.photos_remove)) }
            }
            else -> Text(stringResource(R.string.voice_record_failed), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}
