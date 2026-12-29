// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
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
import app.anvilfit.core.text.CoachText
import app.anvilfit.core.text.MarkdownEditor
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.android.net.ChatMessageRow
import app.anvilfit.core.media.StoredFile
import app.anvilfit.android.net.ChatRow
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** The reactions the server takes (as on the website). */
private val REACTIONS = listOf("👍", "💪", "🔥", "👏", "❤️")

private const val MAX_CHAT_BODY = 5_000

/**
 * Group chats the account is in (from the server): the chats, then one as a feed, newest post
 * first, with comments and reactions under each post. Pictures show (tap for full size) and voice notes
 * play. Posts and replies can carry four pictures and files in total.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupChatScreen(vm: AppViewModel, id: String, onBack: () -> Unit) {
    val accounts by vm.accounts.collectAsState()
    if (accounts.none { it.id == id }) { onBack(); return }
    val res = LocalResources.current
    var list by remember { mutableStateOf<List<ChatRow>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(reload, openId) {
        val got = vm.chats(id)
        ensureActive() // asked again meanwhile: that answer counts
        got.fold({ list = it; error = null }, { error = res.errorText(it, R.string.chat_load_failed); list = list ?: emptyList() })
    }
    // With one chat there's nothing to choose: it opens straight away.
    LaunchedEffect(list) { list?.singleOrNull()?.let { if (openId == null) openId = it.groupId } }
    val open = list?.firstOrNull { it.groupId == openId }
    val single = list?.size == 1
    // With one group the feed needs no list next to it.
    val wide = twoPanes() && !single
    fun back() { if (openId != null && !single && !wide) openId = null else onBack() }
    // Each group keeps its own draft, also while another one is open next to the list.
    val feeds = rememberSaveableStateHolder()
    BackHandler { back() }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(open?.name?.takeIf { !wide } ?: stringResource(R.string.chat_title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onClick = ::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
            actions = { if (open == null || wide) IconButton(onClick = { reload++ }) { Icon(Icons.Default.Refresh, stringResource(R.string.tasks_refresh)) } },
        )
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad)) {
            ListDetail(wide, open != null, list = {
                Column {
                    error?.let { ErrorNotice(it, Modifier.padding(16.dp)) }
                    val l = list
                    when {
                        l == null -> CircularProgressIndicator(Modifier.padding(16.dp).size(32.dp))
                        l.isEmpty() && error == null -> Text(stringResource(R.string.chat_none), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                        else -> LazyColumn {
                            items(l, key = { it.groupId }) { c ->
                                val shown = wide && c.groupId == openId
                                ListItem(
                                    headlineContent = { Text(c.name, fontWeight = if (c.unread > 0) FontWeight.SemiBold else null) },
                                    supportingContent = { Text(listOfNotNull(c.coaches.takeIf { it.isNotEmpty() }?.let { cs -> stringResource(R.string.schedule_with, cs.joinToString(", ") { it.name }) }, pluralStringResource(R.plurals.chat_members, c.members, c.members)).joinToString(" · ")) },
                                    trailingContent = {
                                        if (c.unread > 0) {
                                            val label = pluralStringResource(R.plurals.chat_new, c.unread, c.unread)
                                            Badge(Modifier.semantics { contentDescription = label }) { Text("${c.unread}") }
                                        }
                                    },
                                    colors = rowColors(shown),
                                    modifier = Modifier.clickable { openId = c.groupId }.semantics { if (wide) selected = shown },
                                )
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }) {
                if (open != null) feeds.SaveableStateProvider(open.groupId) {
                    Column {
                        if (wide) Text(open.name, Modifier.padding(16.dp, 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                        // Next to the list, the count of new posts there goes as they're read.
                        Feed(vm, id, open) { if (wide) reload++ }
                    }
                } else if (!list.isNullOrEmpty()) Text(stringResource(R.string.chat_choose), Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** One chat: a box to write a post, then the posts (newest first, refreshed every 20 s), older ones on request. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Feed(vm: AppViewModel, account: String, c: ChatRow, onRead: () -> Unit) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    val avatars = rememberAvatars(vm, account)
    val zone = vm.zoneOf(account)
    var posts by remember(c.groupId) { mutableStateOf<List<ChatMessageRow>?>(null) }
    var older by remember(c.groupId) { mutableStateOf<List<ChatMessageRow>>(emptyList()) }
    var more by remember(c.groupId) { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    val draft = rememberMessageDraft(c.groupId)
    var busy by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ChatMessageRow?>(null) }
    var editing by rememberSaveable(c.groupId) { mutableStateOf<String?>(null) }
    // Every change (a post, edit, delete, reaction, block) starts a new generation: a read begun before it
    // is dropped when it answers, so a slow earlier read can't bring back what was changed or blocked.
    val gen = remember(c.groupId) { intArrayOf(0) }
    var refreshing by remember(c.groupId) { mutableStateOf(false) }
    var loadingOlder by remember(c.groupId) { mutableStateOf(false) }
    // After a block nothing shown before stays up: the chat reads itself again from the start.
    val report = rememberReport(vm, account) { gen[0]++; refreshing = false; loadingOlder = false; posts = null; older = emptyList(); more = false; tick++ }
    LaunchedEffect(c.groupId, tick) {
        while (true) {
            // A poll started during a refresh could finish after it and overwrite the fresh page.
            if (refreshing) { delay(20_000); continue }
            val g = gen[0]
            val got = vm.chat(account, c.groupId)
            // Keep the page boundary fixed while Older reads from it, or a new post can leave a gap.
            if (g == gen[0] && !loadingOlder) got.fold({ p ->
                // New posts push the last ones off the first page: those move to the older ones instead of vanishing.
                val last = p.posts.lastOrNull()?.createdAt
                if (older.isEmpty()) more = p.more
                else if (last != null) older = posts.orEmpty().filter { o -> o.createdAt < last && older.none { it.id == o.id } } + older
                posts = p.posts; error = null
            }, { error = res.errorText(it, R.string.chat_load_failed); posts = posts ?: emptyList() })
            delay(20_000)
        }
    }
    /**
     * Shows a change: the first page again, then the older pages that were loaded (the 20-second refresh leaves
     * those alone), one after another from the fresh first page, so nothing read earlier can overwrite them.
     */
    // A re-read after a change failed: the older pages may still hold what was changed, so they go; "Older" reads them again.
    fun failedAfterChange(e: Throwable) { error = res.errorText(e, R.string.chat_load_failed); if (older.isNotEmpty()) { older = emptyList(); more = true } }
    suspend fun refresh(g: Int) {
        run {
            val first = vm.chat(account, c.groupId).getOrElse { if (g == gen[0]) failedAfterChange(it); return }
            if (g != gen[0]) return
            val oldest = older.lastOrNull()?.createdAt
            val again = mutableListOf<ChatMessageRow>()
            var hasMore = first.more
            var from = first.posts.lastOrNull()?.createdAt
            while (oldest != null && hasMore && from != null && from > oldest) {
                val page = vm.chat(account, c.groupId, from).getOrElse {
                    if (g == gen[0]) { posts = first.posts; failedAfterChange(it) }
                    return
                }
                if (g != gen[0]) return
                again += page.posts
                hasMore = page.more
                from = page.posts.lastOrNull()?.createdAt
            }
            if (g != gen[0]) return
            posts = first.posts; older = again; more = hasMore; error = null
        }
    }
    fun changed() {
        val g = ++gen[0]
        loadingOlder = false
        refreshing = true
        scope.launch {
            try { refresh(g) } finally { if (g == gen[0]) refreshing = false }
        }
    }
    val latest = posts?.let { p -> p.firstOrNull()?.id to p.sumOf { it.comments.size } }
    LaunchedEffect(latest) { if (latest != null) onRead() }
    // The first page, then older pages loaded on request (a post in both shows once, as it is now).
    val shown = posts?.let { p -> p + older.filter { o -> p.none { it.id == o.id } } }
    fun write(post: String?, body: String, photos: List<String>, attachments: List<StoredFile>, done: () -> Unit) {
        busy = true
        scope.launch {
            val e = vm.writeInChat(account, c.groupId, post, body.trim(), photos,
                if (post == null) draft.voice.ready else null, attachments, if (post == null) draft.inline else emptyList())
            busy = false
            if (e != null) error = e else { done(); changed() }
        }
    }
    fun react(m: ChatMessageRow, emoji: String) = scope.launch {
        val on = m.reactions.none { it.emoji == emoji && it.mine }
        vm.react(account, c.groupId, m.id, emoji, on)?.let { error = it } ?: changed()
    }

    Column(Modifier.fillMaxSize()) {
        error?.let { ErrorNotice(it, Modifier.padding(12.dp)) }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Column {
                    MessageComposer(vm, account, draft, stringResource(R.string.chat_write, c.name), busy,
                        max = MAX_CHAT_BODY, sendLabel = R.string.chat_post) {
                        write(null, draft.text, draft.pictures, draft.files, draft::sent)
                    }
                }
            }
            when {
                shown == null -> item { CircularProgressIndicator(Modifier.size(32.dp)) }
                shown.isEmpty() && error == null -> item { Text(stringResource(R.string.chat_empty), style = MaterialTheme.typography.bodyMedium) }
                else -> items(shown, key = { it.id }) { p ->
                    Post(vm, account, avatars, p, zone, busy, c.isCoach, onReact = { e -> react(p, e) }, onReactComment = { m, e -> react(m, e) }, onEdit = { editing = it.id }, onDelete = { deleting = it },
                        onReport = { m ->
                            report(ReportTarget("chat", m.id, res.getString(if (m.id == p.id) R.string.report_post else R.string.report_comment, m.author.name), m.author.id, m.author.name))
                        },
                        onComment = { body, photos, files, done -> write(p.id, body, photos, files, done) }, photo = { m, thumb -> vm.photo(account, m, thumb) }, voice = { vm.media(account, it) })
                }
            }
            if (more) item {
                // Not while a refresh after a change sets the pages, nor twice at once.
                OutlinedButton(enabled = !refreshing && !loadingOlder, onClick = {
                    if (refreshing || loadingOlder) return@OutlinedButton
                    val oldest = shown?.lastOrNull()?.createdAt ?: return@OutlinedButton
                    val g = gen[0]
                    loadingOlder = true
                    scope.launch {
                        val got = try { vm.chat(account, c.groupId, oldest) } finally { if (g == gen[0]) loadingOlder = false }
                        if (g == gen[0]) got.fold({ p -> older = older + p.posts.filter { n -> older.none { it.id == n.id } }; more = p.more }, { error = res.errorText(it, R.string.chat_load_failed) })
                    }
                }) { Text(stringResource(R.string.chat_older)) }
            }
        }
    }

    editing?.let { e -> shown?.firstNotNullOfOrNull { p -> if (p.id == e) p else p.comments.firstOrNull { it.id == e } } }?.let { m ->
        EditMessageDialog(vm, account, m.id, m.body, m.photos, m.files.size, m.voice != null,
            group = true, reply = shown?.none { it.id == m.id } == true, max = MAX_CHAT_BODY, save = { newBody, _ ->
            vm.editChatMessage(account, c.groupId, m, newBody).also { failed ->
                if (failed == null) {
                    // Keep a confirmed edit even if the first page cannot be fetched again.
                    fun ChatMessageRow.edited() = if (id == m.id) copy(body = newBody) else this
                    fun List<ChatMessageRow>.updated() = map { p -> p.edited().copy(comments = p.comments.map { it.edited() }) }
                    posts = posts?.updated(); older = older.updated()
                    changed()
                }
            }
        }) { editing = null }
    }
    deleting?.let { m ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            text = { Text(stringResource(R.string.chat_confirm_delete)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    scope.launch {
                        vm.deleteChatMessage(account, c.groupId, m.id)?.let { error = it } ?: run {
                            // Gone at once, whether or not the re-read gets through.
                            fun List<ChatMessageRow>.without() = filter { it.id != m.id }.map { p -> p.copy(comments = p.comments.filter { it.id != m.id }) }
                            posts = posts?.without(); older = older.without()
                            changed()
                        }
                    }
                }) { Text(stringResource(R.string.chat_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

@Composable
private fun Post(
    vm: AppViewModel, account: String,
    avatars: Avatars, p: ChatMessageRow, zone: java.time.ZoneId, busy: Boolean, coach: Boolean,
    onReact: (String) -> Unit, onReactComment: (ChatMessageRow, String) -> Unit, onEdit: (ChatMessageRow) -> Unit, onDelete: (ChatMessageRow) -> Unit, onReport: (ChatMessageRow) -> Unit,
    onComment: (String, List<String>, List<StoredFile>, () -> Unit) -> Unit, photo: suspend (String, Boolean) -> android.graphics.Bitmap?, voice: suspend (String) -> ByteArray?,
) {
    var replying by rememberSaveable(p.id) { mutableStateOf(false) }
    var reply by rememberSaveable(p.id) { mutableStateOf("") }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            MessageBody(vm.fileReader(account), avatars, p, zone, photo, voice)
            Reactions(p, onReact) {
                if (!replying) TextButton(onClick = { replying = true }) { Text(stringResource(R.string.chat_comment), style = MaterialTheme.typography.labelMedium) }
                MessageButtons(p, coach, onEdit, onDelete, onReport)
            }
            if (p.comments.isNotEmpty()) {
                HorizontalDivider()
                for (m in p.comments) Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    MessageBody(vm.fileReader(account), avatars, m, zone, photo, voice)
                    Reactions(m, { onReactComment(m, it) }) { MessageButtons(m, coach, onEdit, onDelete, onReport) }
                }
            }
            if (replying) {
                val body = remember(reply) { MarkdownEditor("").typed(reply, reply.length) }
                val tooLong = body.length > MAX_CHAT_BODY
                var files by rememberFiles(p.id)
                var pictures by rememberSaveable(p.id) { mutableStateOf(emptyList<String>()) }
                FileChips(files, vm.fileReader(account), !busy) { files = files - it }
                PickedPictures(pictures, !busy) { pictures = it }
                OutlinedTextField(reply, { reply = it.take(MAX_CHAT_BODY) }, enabled = !busy,
                    modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.chat_comment_hint)) },
                    singleLine = true, isError = tooLong)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AttachmentButtons(vm, account, !busy, pictures, files, { pictures = it }, { files = it })
                    androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                    IconButton(enabled = (reply.isNotBlank() || files.isNotEmpty() || pictures.isNotEmpty()) && !busy && !tooLong,
                        onClick = { onComment(body, pictures, files) { reply = ""; replying = false } }) {
                        Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.chat_comment))
                    }
                }
                if (tooLong) ErrorNotice(stringResource(R.string.format_limit, MAX_CHAT_BODY))
            }
        }
    }
}

@Composable
private fun MessageBody(read: FileReader, avatars: Avatars, m: ChatMessageRow, zone: java.time.ZoneId, photo: suspend (String, Boolean) -> android.graphics.Bitmap?, voice: suspend (String) -> ByteArray?) {
    val res = LocalResources.current
    val gallery = CoachText.galleryPhotos(m.photos, m.body)
    Column(Modifier.messageItem(gallery.size, m.files, m.voice != null), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Avatar(avatars, m.author.id, m.author.picture, m.author.name)
            Text(
                listOfNotNull(m.author.name + if (m.author.coach) " · " + stringResource(R.string.chat_coach) else "", res.clock(zone, m.createdAt, withDay = true), m.editedAt?.let { stringResource(R.string.message_edited) }).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (m.body.isNotBlank()) RichText(m.body, photo)
        FileChips(m.files, read)
        if (gallery.isNotEmpty()) Photos(gallery, photo, fullLabel = stringResource(R.string.messages_picture))
        m.voice?.let { VoiceNote(it, stringResource(R.string.voice_from, m.author.name), voice) }
    }
}

/** Your own messages can be changed and deleted, others' reported, and a group's coaches can delete any. */
@Composable
private fun MessageButtons(m: ChatMessageRow, coach: Boolean, onEdit: (ChatMessageRow) -> Unit, onDelete: (ChatMessageRow) -> Unit, onReport: (ChatMessageRow) -> Unit) {
    if (!m.mine) TextButton(onClick = { onReport(m) }) { Text(stringResource(R.string.report_this), style = MaterialTheme.typography.labelMedium) }
    if (m.mine) TextButton(onClick = { onEdit(m) }) { Text(stringResource(R.string.common_edit), style = MaterialTheme.typography.labelMedium) }
    if (m.mine || coach) TextButton(onClick = { onDelete(m) }) { Text(stringResource(R.string.chat_delete), style = MaterialTheme.typography.labelMedium) }
}

/** Reactions in use as chips (yours selected; a tap adds or takes back yours), and "React" for the rest. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Reactions(m: ChatMessageRow, onTap: (String) -> Unit, extra: @Composable () -> Unit = {}) {
    var choosing by remember { mutableStateOf(false) }
    val used = m.reactions.filter { it.count > 0 }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.Center) {
        for (r in used) FilterChip(selected = r.mine, onClick = { onTap(r.emoji) }, label = {
            val label = stringResource(R.string.reaction_count, r.emoji, r.count)
            Text("${r.emoji} ${r.count}", Modifier.semantics { contentDescription = label })
        })
        if (choosing) for (e in REACTIONS.filter { e -> used.none { it.emoji == e } }) FilterChip(selected = false, onClick = { choosing = false; onTap(e) }, label = {
            val label = stringResource(R.string.reaction_add, e)
            Text(e, Modifier.semantics { contentDescription = label })
        })
        else TextButton(onClick = { choosing = true }) { Text(stringResource(R.string.chat_react), style = MaterialTheme.typography.labelMedium) }
        extra()
    }
}
