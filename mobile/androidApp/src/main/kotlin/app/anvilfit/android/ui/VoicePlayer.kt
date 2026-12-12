// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.media.AudioAttributes
import android.media.MediaDataSource
import android.media.MediaPlayer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Playback { IDLE, LOADING, PLAYING, PAUSED, FAILED }

/** A voice note played straight from memory: the decrypted audio never goes to a file. */
private class BytesSource(private val bytes: ByteArray) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= bytes.size) return -1
        val n = minOf(size, bytes.size - position.toInt())
        System.arraycopy(bytes, position.toInt(), buffer, offset, n)
        return n
    }
    override fun getSize(): Long = bytes.size.toLong()
    override fun close() {}
}

private fun mmss(ms: Int): String = (ms / 1000).let { "%d:%02d".format(it / 60, it % 60) }

/**
 * A voice note (Opus in WebM, as the server writes them): play/pause, a progress bar and the time.
 * Fetched on the first tap only, through [load] (null: it couldn't be fetched).
 */
@Composable
internal fun VoiceNote(mediaId: String, label: String, load: suspend (String) -> ByteArray?) {
    val scope = rememberCoroutineScope()
    var state by remember(mediaId) { mutableStateOf(Playback.IDLE) }
    var player by remember(mediaId) { mutableStateOf<MediaPlayer?>(null) }
    var position by remember(mediaId) { mutableIntStateOf(0) }
    var duration by remember(mediaId) { mutableIntStateOf(0) }
    DisposableEffect(mediaId) { onDispose { player?.release(); player = null } }
    LaunchedEffect(state) {
        while (state == Playback.PLAYING) { position = runCatching { player?.currentPosition }.getOrNull() ?: position; delay(200) }
    }

    fun start() {
        state = Playback.LOADING
        scope.launch {
            val mp = withContext(Dispatchers.IO) {
                val bytes = load(mediaId) ?: return@withContext null
                runCatching {
                    MediaPlayer().apply {
                        setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                        setDataSource(BytesSource(bytes))
                        prepare()
                    }
                }.getOrNull()
            }
            if (mp == null) { state = Playback.FAILED; return@launch }
            mp.setOnCompletionListener { position = 0; it.seekTo(0); state = Playback.PAUSED }
            player = mp; duration = mp.duration; mp.start(); state = Playback.PLAYING
        }
    }

    Row(Modifier.widthIn(min = 200.dp), verticalAlignment = Alignment.CenterVertically) {
        val playLabel = stringResource(R.string.voice_play, label)
        val pauseLabel = stringResource(R.string.voice_pause, label)
        IconButton(enabled = state != Playback.LOADING, onClick = {
            when (state) {
                Playback.PLAYING -> { player?.pause(); state = Playback.PAUSED }
                Playback.PAUSED -> { player?.start(); state = Playback.PLAYING }
                Playback.IDLE, Playback.FAILED -> start()
                Playback.LOADING -> {}
            }
        }) {
            if (state == Playback.LOADING) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            else Icon(if (state == Playback.PLAYING) Icons.Default.Pause else Icons.Default.PlayArrow, if (state == Playback.PLAYING) pauseLabel else playLabel)
        }
        Column(Modifier.weight(1f, fill = false)) {
            if (state == Playback.FAILED) Text(stringResource(R.string.voice_not_available), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            else Text(label, style = MaterialTheme.typography.bodySmall)
            if (duration > 0) {
                LinearProgressIndicator(progress = { position.toFloat() / duration }, modifier = Modifier.fillMaxWidth())
                Text("${mmss(position)} / ${mmss(duration)}", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
