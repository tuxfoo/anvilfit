// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.core.media.StoredFile
import app.anvilfit.core.text.CoachText

/** Keep the draft above a lazy post list so a send can finish while the composer is off screen. */
internal class MessageDraft(
    body: MutableState<String>, uploaded: MutableState<List<String>>, picked: MutableState<List<String>>,
    attachments: MutableState<List<StoredFile>>, val voice: VoiceRecorder,
) {
    var text by body
    var inline by uploaded
    var pictures by picked
    var files by attachments

    fun sent() {
        text = ""
        inline = emptyList()
        pictures = emptyList()
        files = emptyList()
        voice.clear()
    }
}

@Composable
internal fun rememberMessageDraft(key: String) = MessageDraft(
    rememberSaveable(key) { mutableStateOf("") },
    rememberSaveable(key) { mutableStateOf(emptyList()) },
    rememberSaveable(key) { mutableStateOf(emptyList()) },
    rememberFiles(key), rememberVoiceRecorder(),
)

@Composable
internal fun MessageComposer(
    vm: AppViewModel, account: String, draft: MessageDraft, label: String, busy: Boolean,
    member: String? = null, max: Int = 4000, sendLabel: Int = R.string.messages_send, send: () -> Unit,
) = with(draft) {
    FileChips(files, vm.fileReader(account), !busy) { files = files - it }
    PickedPictures(pictures, !busy) { pictures = it }
    VoiceRecorderBar(voice)
    FormattingField(vm, account, text, label, !busy, inline.size + pictures.size + files.size < MAX_PICTURES,
        max, member) { next, added ->
        text = next
        // Deleting a picture from a new message also cancels sending it.
        if (added != null || inline.isNotEmpty()) {
            val referenced = CoachText.inlinePhotoIds(next)
            inline = (inline + listOfNotNull(added)).filter { it in referenced }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        AttachmentButtons(vm, account, !busy, pictures, files, { pictures = it }, { files = it }, inline.size)
        RecordVoiceButton(voice, !busy)
        Spacer(Modifier.weight(1f))
        val ready = text.isNotBlank() || pictures.isNotEmpty() || files.isNotEmpty() || voice.ready != null
        val sendName = stringResource(sendLabel)
        IconButton(modifier = Modifier.semantics { contentDescription = sendName }, enabled = ready && !busy && !voice.recording, onClick = send) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Icon(Icons.AutoMirrored.Filled.Send, null)
        }
    }
}
