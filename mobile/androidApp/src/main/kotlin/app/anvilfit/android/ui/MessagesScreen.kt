// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.activity.compose.BackHandler
import androidx.core.net.toUri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Badge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.android.net.ConversationRow
import app.anvilfit.android.net.MessageRow
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * Coach–member messages (from the server): the conversations, then one of them, read and written
 * as text. Pictures show (tap for full size) and voice notes play here; up to 4 pictures and files can go with a
 * message, and a voice note recorded here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessagesScreen(vm: AppViewModel, id: String, onBack: () -> Unit, with: String? = null) {
    val accounts by vm.accounts.collectAsState()
    if (accounts.none { it.id == id }) { onBack(); return }
    val res = LocalResources.current
    var list by remember { mutableStateOf<List<ConversationRow>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(reload, openId) {
        val got = vm.conversations(id)
        ensureActive() // asked again meanwhile: that answer counts
        got.fold({ list = it; error = null }, { error = res.errorText(it, R.string.messages_load_failed); list = list ?: emptyList() })
    }
    // Opened to write to someone (Reply on an announcement): their conversation, once the list is in.
    var opened by rememberSaveable { mutableStateOf(false) }
    var direct by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(list, with) {
        val l = list ?: return@LaunchedEffect
        if (with != null && !opened) { opened = true; l.firstOrNull { it.with.id == with }?.let { openId = it.id; direct = it.id } }
    }
    // Back from a conversation opened that way goes back where the reply started, not to the list.
    val closeThread = { if (openId != null && openId == direct) onBack() else openId = null }
    val open = list?.firstOrNull { it.id == openId }
    val wide = twoPanes()
    BackHandler(enabled = openId != null && !wide) { closeThread() }
    // Blocking hides the conversation.
    val onBlocked: () -> Unit = { openId = null; reload++ }
    val report = rememberReport(vm, id, onBlocked)
    val block = rememberBlock(vm, id, onBlocked)
    // Each conversation keeps its own draft, also while another one is open next to the list.
    val avatars = rememberAvatars(vm, id)
    val threads = rememberSaveableStateHolder()

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(open?.with?.name?.takeIf { !wide } ?: stringResource(R.string.messages_title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onClick = { if (openId != null && !wide) closeThread() else onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
            actions = {
                if (open == null || wide) IconButton(onClick = { reload++ }) { Icon(Icons.Default.Refresh, stringResource(R.string.tasks_refresh)) }
                if (open != null) MoreMenu(R.string.person_options, listOf(
                    R.string.report_this to { report(ReportTarget("user", open.with.id, open.with.name, open.with.id, open.with.name)) },
                    R.string.block_person to { block(open.with.id, open.with.name) },
                ))
            },
        )
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad)) {
            ListDetail(wide, open != null, list = {
                Column {
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
                    val l = list
                    when {
                        l == null -> CircularProgressIndicator(Modifier.padding(16.dp).size(32.dp))
                        l.isEmpty() && error == null -> Text(stringResource(R.string.messages_none), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                        else -> LazyColumn {
                            items(l, key = { it.id }) { c ->
                                val shown = wide && c.id == openId
                                ListItem(
                                    leadingContent = { Avatar(avatars, c.with.id, c.with.picture, c.with.name) },
                                    headlineContent = { Text(c.with.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (c.unread > 0) FontWeight.SemiBold else null) },
                                    supportingContent = { Text(preview(res, c), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    trailingContent = {
                                        if (c.unread > 0) {
                                            val label = pluralStringResource(R.plurals.messages_unread, c.unread, c.unread)
                                            Badge(Modifier.semantics { contentDescription = label }) { Text("${c.unread}") }
                                        }
                                    },
                                    colors = rowColors(shown),
                                    modifier = Modifier.clickable { openId = c.id }.semantics { if (wide) selected = shown },
                                )
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }) {
                if (open != null) threads.SaveableStateProvider(open.id) {
                    Column {
                        if (wide) Text(open.with.name, Modifier.padding(16.dp, 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                        // Next to the list, reading or writing shows there at once.
                        Thread(vm, avatars, id, open, onBlocked) { if (wide) reload++ }
                    }
                } else if (!list.isNullOrEmpty()) Text(stringResource(R.string.messages_choose), Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun preview(res: android.content.res.Resources, c: ConversationRow): String {
    val m = c.last ?: return ""
    val text = plain(m.body).ifEmpty {
        m.files.firstOrNull()?.name ?: res.getString(if (m.voice != null) R.string.messages_voice else R.string.messages_photo)
    }
    return if (m.mine) res.getString(R.string.messages_you, text) else text
}

/** Markdown marks off, for plain text. */
internal fun plain(md: String) = md.replace(Regex("[*_`#>]+"), "").replace(Regex("(?m)^\\s*[-+]\\s+"), "").replace(Regex("\\s+"), " ").trim()

/** One conversation: messages oldest first (refreshed every 15 s while open) and a box to write. */
@Composable
private fun Thread(vm: AppViewModel, avatars: Avatars, account: String, c: ConversationRow, onBlocked: () -> Unit, onRead: () -> Unit) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var messages by remember(c.id) { mutableStateOf<List<MessageRow>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var text by rememberSaveable(c.id) { mutableStateOf("") }
    var files by rememberFiles(c.id)
    var pictures by rememberSaveable(c.id) { mutableStateOf(listOf<String>()) }
    val voice = rememberVoiceRecorder()
    var sending by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    val state = rememberLazyListState()
    val zone = vm.zoneOf(account)
    LaunchedEffect(c.id, tick) {
        while (true) {
            vm.messages(account, c).fold({ messages = it; error = null }, { error = res.errorText(it, R.string.messages_load_failed); messages = messages ?: emptyList() })
            delay(15_000)
        }
    }
    val latest = messages?.lastOrNull()?.id
    LaunchedEffect(latest) { if (latest != null) onRead() }
    LaunchedEffect(messages?.size) { messages?.size?.takeIf { it > 0 }?.let { state.scrollToItem(it - 1) } }

    val menus = rememberMessageMenus(vm, account, c.memberId, messages, onBlocked) { tick++ }
    Column(Modifier.fillMaxSize()) {
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
        val list = messages
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                list == null -> CircularProgressIndicator(Modifier.padding(16.dp).size(32.dp))
                list.isEmpty() && error == null -> Text(stringResource(R.string.messages_empty), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                else -> LazyColumn(state = state, contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(list, key = { it.id }) { m -> Bubble(m, zone, vm.fileReader(account, c.memberId), avatars = avatars, voice = { vm.messageMedia(account, c, it) }, menu = menus(m)) { id, thumb -> vm.messagePhoto(account, c, id, thumb) } }
                }
            }
        }
        FileChips(files, vm.fileReader(account)) { if (!sending) files = files - it }
        PickedPictures(pictures) { pictures = it }
        VoiceRecorderBar(voice)
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            AttachmentButtons(vm, account, !sending, pictures, files, { pictures = it }, { files = it })
            RecordVoiceButton(voice, !sending)
            OutlinedTextField(
                text, { text = it.take(4000) }, modifier = Modifier.weight(1f),
                placeholder = { Text(stringResource(R.string.messages_write, c.with.name)) }, maxLines = 5,
            )
            IconButton(enabled = (text.isNotBlank() || pictures.isNotEmpty() || files.isNotEmpty() || voice.ready != null) && !sending && !voice.recording, onClick = {
                sending = true
                scope.launch {
                    val e = vm.sendMessage(account, c, text.trim(), pictures.map { it.toUri() }, voice.ready, files)
                    sending = false
                    if (e != null) error = e else { text = ""; pictures = emptyList(); files = emptyList(); voice.sent(); tick++ }
                }
            }) {
                if (sending) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.messages_send))
            }
        }
    }
}

@Composable
internal fun Bubble(
    m: MessageRow, zone: java.time.ZoneId, read: FileReader, avatars: Avatars, voice: suspend (String) -> ByteArray? = { null },
    /** What can be done about the message (see rememberMessageMenus). */
    menu: (@Composable () -> Unit)? = null,
    photo: suspend (String, Boolean) -> android.graphics.Bitmap?,
) {
    val res = LocalResources.current
    val mine = m.mine
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            Modifier.widthIn(max = 320.dp)
                .background(if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            if (m.author != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Avatar(avatars, m.author.id, m.author.picture, m.author.name)
                    Text(m.author.name, style = MaterialTheme.typography.labelMedium)
                }
            }
            val body = plain(m.body)
            if (body.isNotEmpty()) Text(m.body.replace("**", ""), style = MaterialTheme.typography.bodyMedium,
                color = if (mine) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
            FileChips(m.files, read)
            if (m.photos.isNotEmpty()) Photos(m.photos, photo, fullLabel = stringResource(R.string.messages_picture))
            m.voice?.let { v ->
                val who = m.author?.name?.ifBlank { null }
                VoiceNote(v, if (who != null && !mine) stringResource(R.string.voice_from, who) else stringResource(R.string.voice_note), voice)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(listOfNotNull(res.clock(zone, m.createdAt, withDay = true), m.editedAt?.let { stringResource(R.string.message_edited) }).joinToString(" · "), style = MaterialTheme.typography.labelSmall,
                    color = if (mine) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                menu?.invoke()
            }
        }
    }
}
