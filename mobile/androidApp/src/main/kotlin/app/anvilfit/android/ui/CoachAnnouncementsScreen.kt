// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.core.text.CoachText
import app.anvilfit.android.net.CoachAnnouncementRow
import app.anvilfit.core.tasks.Audience
import kotlinx.coroutines.launch

@Composable
fun CoachAnnouncementsScreen(vm: AppViewModel, id: String, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var deleting by remember { mutableStateOf<CoachAnnouncementRow?>(null) }
    var busy by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    // null shows the list, an empty ID starts a new announcement.
    var editing by rememberSaveable(id) { mutableStateOf<String?>(null) }
    val edit = editing
    if (edit != null) {
        BackHandler { editing = null }
        AccountPage(if (edit.isEmpty()) R.string.announce_new else R.string.announce_edit, { editing = null }) {
            DraftPlace(id, "announcement", edit) { clear ->
                val saved = { clear(); editing = null }
                if (edit.isEmpty()) AnnouncementForm(vm, id, null, saved)
                else MemberRead({ vm.coachAnnouncements(id).mapCatching { rows -> rows.first { it.id == edit } } }) {
                    AnnouncementForm(vm, id, it, saved)
                }
            }
        }
        return
    }
    AccountPage(R.string.announce_title, onBack) {
        Hint(stringResource(R.string.announce_intro))
        Button(enabled = !busy, onClick = { editing = "" }) { Text(stringResource(R.string.announce_new)) }
        Text(stringResource(R.string.announce_sent_list), style = MaterialTheme.typography.titleMedium)
        key(reload) {
            MemberRead({ vm.coachAnnouncements(id) }) { list ->
                if (list.isEmpty()) Text(stringResource(R.string.announce_none))
                for (a in list.sortedByDescending { it.createdAt }) key(a.id) {
                    Card(Modifier.fillMaxWidth()) {
                        val gallery = CoachText.galleryPhotos(a.photos, a.body)
                        Column(Modifier.padding(16.dp).messageItem(gallery.size, a.files), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val groups = a.groups.ifEmpty { listOfNotNull(a.group) }
                            val who = (groups.map { it.name } + a.members.map { it.name }).joinToString(", ")
                            val ago = android.text.format.DateUtils.getRelativeTimeSpanString(a.createdAt.toEpochMilliseconds())
                            Text(listOfNotNull(stringResource(R.string.announce_to_line, who, ago), a.author?.name,
                                a.editedAt?.let { stringResource(R.string.message_edited) }).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                            val load: suspend (String, Boolean) -> android.graphics.Bitmap? = { m, thumb -> vm.photo(id, m, thumb) }
                            RichText(a.body, load)
                            if (gallery.isNotEmpty()) Photos(gallery, load)
                            FileChips(a.files, vm.fileReader(id))
                            Row {
                                TextButton(enabled = !busy, onClick = { editing = a.id }) { Text(stringResource(R.string.common_edit)) }
                                TextButton(enabled = !busy, onClick = { deleting = a }) { Text(stringResource(R.string.chat_delete), color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
        }
    }
    deleting?.let { a ->
        Ask(stringResource(R.string.announce_delete_confirm), R.string.chat_delete, { deleting = null }) {
            deleting = null; busy = true
            scope.launch {
                vm.deleteAnnouncement(id, a.id)?.let { vm.message.value = it }
                busy = false; reload++
            }
        }
    }
}

@Composable
private fun AnnouncementForm(vm: AppViewModel, id: String, original: CoachAnnouncementRow?, close: () -> Unit) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf(original?.body.orEmpty()) }
    var photos by rememberSaveable { mutableStateOf(original?.photos.orEmpty()) }
    var files by rememberFiles(original?.id.orEmpty(), original?.files.orEmpty())
    var picked by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val initial = Audience(original?.members.orEmpty().map { it.id },
        original?.groups.orEmpty().ifEmpty { listOfNotNull(original?.group) }.map { it.id })
    AudiencePicker(vm, id, initial, !busy) { audience ->
        CoachTextField(vm, id, text, R.string.announce_text, !busy,
            photos.size + picked.size + files.size < MAX_PICTURES) { next, inserted ->
            text = next
            if (inserted != null) photos = photos + inserted
        }
        PictureAttachments(vm, id, photos, picked, files, busy, { files = it }, { photo ->
            photos = photos - photo
            text = CoachText.removePhoto(text, photo)
        }, { picked = it })
        error?.let { ErrorNotice(it) }
        Button(enabled = !busy && text.isNotBlank() && audience.selected, onClick = {
            busy = true; error = null
            scope.launch {
                error = vm.announce(id, original?.id, text.trim(), audience, photos, picked, files)
                busy = false
                if (error == null) {
                    vm.message.value = res.getString(if (original == null) R.string.announce_sent else R.string.coach_updated)
                    close()
                }
            }
        }) { Text(stringResource(if (original == null) R.string.announce_send else R.string.common_save)) }
    }
}
