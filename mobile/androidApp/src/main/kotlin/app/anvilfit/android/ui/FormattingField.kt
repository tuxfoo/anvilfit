// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import app.anvilfit.android.AppError
import app.anvilfit.android.R
import app.anvilfit.core.text.CoachText
import app.anvilfit.core.text.MarkdownEditor
import app.anvilfit.core.text.CoachText.Style
import app.anvilfit.core.text.PictureLabels

@Composable
internal fun CoachTextField(
    vm: AppViewModel, id: String, text: String, label: Int, enabled: Boolean, canInsert: Boolean,
    onChange: (String, String?) -> Unit,
) = FormattingField(vm, id, text, stringResource(label), enabled, canInsert, 10_000, coach = true, onChange = onChange)

/** [fixedPhotos] is set for group edits, where the server keeps the original attachments. */
@Composable
internal fun FormattingField(
    vm: AppViewModel, id: String, text: String, label: String, enabled: Boolean, canInsert: Boolean,
    max: Int, member: String? = null, coach: Boolean = false, autofocus: Boolean = false,
    fixedPhotos: List<String>? = null, plain: Boolean = false, onChange: (String, String?) -> Unit,
) {
    val editor = remember(text) { MarkdownEditor(text) }
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(editor.text, TextRange(editor.text.length)))
    }
    // Also handle a sent draft or an attachment removed from outside the field.
    val value = if (field.text == editor.text) field else TextFieldValue(editor.text, field.selection)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (autofocus) focus.requestFocus() }
    var linking by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var preview by rememberSaveable { mutableStateOf(false) }
    var tooLong by remember { mutableStateOf(false) }
    // A collapsed toggle changes future input without adding empty markers to the draft.
    var typing by rememberSaveable { mutableStateOf<Style?>(null) }
    LaunchedEffect(text) { if (field.text != editor.text) typing = null }
    val start = value.selection.min
    val end = value.selection.max

    fun applyEdit(edit: CoachText.Edit, added: String? = null) {
        tooLong = edit.text.length > max
        if (tooLong) return
        typing = null
        val next = MarkdownEditor(edit.text)
        field = TextFieldValue(next.text, TextRange(next.fieldOffset(edit.start), next.fieldOffset(edit.end)))
        onChange(edit.text, added)
        focus.requestFocus()
    }

    val picture = stringResource(R.string.inline_picture_label)
    val linkColor = MaterialTheme.colorScheme.primary
    val transformation = remember(editor, picture, linkColor) { pictureTransformation(editor, picture, linkColor) }
    OutlinedTextField(value, { next ->
        if (!plain && start == end && next.selection.start == start + 1 &&
            next.text.length == value.text.length + 1 && next.text.getOrNull(start) == '\n' &&
            next.text.removeRange(start, start + 1) == value.text) {
            editor.continueList(start)?.let {
                applyEdit(it)
                return@OutlinedTextField
            }
        }
        if (!plain && start == end && start > 0 && next.selection.start == start - 1 &&
            next.text.length == value.text.length - 1 && next.text == value.text.removeRange(start - 1, start)) {
            editor.removeListPrefix(start)?.let {
                applyEdit(it)
                return@OutlinedTextField
            }
        }
        val md = editor.typed(next.text, next.selection.start, typing, start, end)
        tooLong = md.length > max && md.length > text.length
        if (!tooLong) {
            if (next.text == value.text && next.selection != value.selection || !next.selection.collapsed) typing = null
            field = next
            if (md != text) onChange(md, null)
        }
    }, Modifier.fillMaxWidth().focusRequester(focus), enabled = enabled, isError = tooLong, visualTransformation = transformation,
        label = { Text(label) }, singleLine = plain, minLines = if (coach) 3 else 1, maxLines = if (coach || autofocus) 10 else 5)
    if (tooLong) ErrorNotice(stringResource(R.string.format_limit, max))

    if (plain) return
    val upload = rememberUpload()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null && enabled && canInsert && fixedPhotos == null) upload {
            if (editor.photo(start, "0".repeat(36)).text.length > max) throw AppError(R.string.inline_too_long)
            val photo = vm.uploadInlinePicture(id, uri, member)
            applyEdit(editor.photo(start, photo), photo)
        }
    }
    val state = remember(editor, start, end) { editor.formatting(start, end) }
    val bold = typing?.let { it == Style.BOLD } ?: state.bold
    val italic = typing?.let { it == Style.ITALIC } ?: state.italic
    fun toggle(style: Style, checked: Boolean) {
        if (start != end) applyEdit(editor.emphasis(start, end, style == Style.BOLD))
        else {
            typing = if (checked) Style.PLAIN else style
            focus.requestFocus()
        }
    }
    Row(Modifier.semantics { isTraversalGroup = true }.horizontalScroll(rememberScrollState())) {
        @Composable fun action(icon: ImageVector, name: Int, available: Boolean = true, checked: Boolean? = null, run: () -> Unit) {
            if (checked != null) IconToggleButton(checked, onCheckedChange = { run() },
                modifier = Modifier.size(48.dp).semantics { role = Role.Button }, enabled = enabled && available) {
                Icon(icon, stringResource(name))
            } else IconButton(onClick = run, modifier = Modifier.size(48.dp), enabled = enabled && available) {
                Icon(icon, stringResource(name))
            }
        }
        action(Icons.Default.FormatBold, R.string.coach_bold, checked = bold) { toggle(Style.BOLD, bold) }
        action(Icons.Default.FormatItalic, R.string.coach_italic, checked = italic) { toggle(Style.ITALIC, italic) }
        action(Icons.AutoMirrored.Filled.FormatListBulleted, R.string.coach_bullet, checked = state.bullet) { applyEdit(editor.list(start, end, false)) }
        action(Icons.Default.FormatListNumbered, R.string.coach_numbered, checked = state.numbered) { applyEdit(editor.list(start, end, true)) }
        action(Icons.Default.Link, R.string.coach_link) { linking = true }
        action(Icons.Default.Image, R.string.insert_photo, canInsert) {
            if (fixedPhotos != null) choosing = true
            else picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        if (coach) action(Icons.Default.Title, R.string.coach_heading) { applyEdit(editor.heading(start, end)) }
        action(Icons.Default.Visibility, R.string.coach_format, checked = preview) { preview = !preview }
    }
    if (preview) {
        Column(Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState())) {
            Hint(stringResource(R.string.coach_video_hint))
            RichText(text) { media, thumb -> vm.photo(id, media, thumb, member) }
        }
    }
    if (linking) {
        var address by rememberSaveable { mutableStateOf("") }
        val edit = editor.link(start, end, address)
        val addressFocus = remember { FocusRequester() }
        AlertDialog(onDismissRequest = { linking = false },
            title = { Text(stringResource(R.string.coach_link)) },
            text = {
                OutlinedTextField(address, { address = it }, Modifier.focusRequester(addressFocus),
                    label = { Text(stringResource(R.string.format_address)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    isError = address.isNotBlank() && edit == null)
                LaunchedEffect(Unit) { addressFocus.requestFocus() }
            },
            confirmButton = {
                TextButton(enabled = edit != null, onClick = { linking = false; edit?.let { applyEdit(it) } }) {
                    Text(stringResource(android.R.string.ok))
                }
            },
            dismissButton = { TextButton(onClick = { linking = false }) { Text(stringResource(R.string.common_cancel)) } })
    }
    if (choosing && fixedPhotos != null) {
        AlertDialog(onDismissRequest = { choosing = false }, title = { Text(stringResource(R.string.insert_photo)) },
            text = {
                Photos(fixedPhotos, { media, thumb -> vm.photo(id, media, thumb) },
                    fullLabel = stringResource(R.string.messages_picture), onSelect = {
                        choosing = false
                        applyEdit(editor.photo(start, it))
                    })
            },
            confirmButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.common_cancel)) } })
    }
}

/** TalkBack and sighted readers get the same label. The IME still edits one atomic character. */
internal fun pictureTransformation(editor: MarkdownEditor, label: String, linkColor: Color = Color.Unspecified): VisualTransformation {
    val labels = PictureLabels(editor, label)
    val display = buildAnnotatedString {
        append(labels.text)
        for (span in editor.spans) {
            val style = when (span.style) {
                Style.BOLD -> SpanStyle(fontWeight = FontWeight.Bold)
                Style.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)
                Style.CODE -> SpanStyle(fontFamily = FontFamily.Monospace)
                Style.LINK -> SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)
                Style.PLAIN -> continue
            }
            addStyle(style, labels.displayOffset(span.start), labels.displayOffset(span.end))
        }
        for (range in editor.headings) {
            addStyle(SpanStyle(fontWeight = FontWeight.Bold), labels.displayOffset(range.first), labels.displayOffset(range.last + 1))
        }
    }
    val mapping = object : OffsetMapping {
        override fun originalToTransformed(offset: Int) = labels.displayOffset(offset)
        override fun transformedToOriginal(offset: Int) = labels.fieldOffset(offset)
    }
    return VisualTransformation { input ->
        // Material also transforms empty text when measuring the label.
        if (input.text != editor.text) TransformedText(input, OffsetMapping.Identity)
        else TransformedText(display, mapping)
    }
}
