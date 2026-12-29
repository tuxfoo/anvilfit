// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.anvilfit.android.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Pictures to send with a message or post: up to 4, kept as Uri strings (so they survive rotation). */
const val MAX_PICTURES = app.anvilfit.core.media.Attachments.MAX

/**
 * An "Attach picture" button (the system photo picker, no storage permission) for a message box.
 * [picked] is what's chosen so far; [onPicked] gets the new list (at most [MAX_PICTURES]).
 */
@Composable
internal fun AddPicturesButton(picked: List<String>, enabled: Boolean, limit: Int, onPicked: (List<String>) -> Unit) {
    var overflow by remember { mutableStateOf(false) }
    if (overflow) AlertDialog(onDismissRequest = { overflow = false },
        text = { ErrorNotice(pluralStringResource(R.plurals.attachment_limit, MAX_PICTURES, MAX_PICTURES)) },
        confirmButton = { TextButton(onClick = { overflow = false }) { Text(stringResource(android.R.string.ok)) } })
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PICTURES)) { uris ->
        if (enabled && uris.isNotEmpty()) {
            val all = (picked + uris.map { it.toString() }).distinct()
            overflow = all.size > limit
            onPicked(all.take(limit))
        }
    }
    val full = stringResource(R.string.attachment_full)
    IconButton(modifier = Modifier.semantics { if (picked.size >= limit) stateDescription = full },
        enabled = enabled && picked.size < limit, onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
        Icon(Icons.Outlined.AddPhotoAlternate, stringResource(R.string.pictures_add))
    }
}

/** The pictures chosen for a message, each with a button to take it out again. */
@Composable
internal fun PickedPictures(picked: List<String>, enabled: Boolean, onChange: (List<String>) -> Unit) {
    if (picked.isEmpty()) return
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        picked.forEachIndexed { i, u ->
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                Box(Modifier.clearAndSetSemantics {}) { LocalThumb(u.toUri(), null) }
                IconButton(enabled = enabled, onClick = { onChange(picked - u) }, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Default.Close, stringResource(R.string.pictures_remove, i + 1), Modifier.align(Alignment.TopEnd).size(24.dp).background(MaterialTheme.colorScheme.surface, CircleShape).padding(3.dp), tint = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

/** A picked picture, small and upright (ImageDecoder follows its EXIF orientation). */
@Composable
internal fun LocalThumb(uri: Uri, label: String?) {
    val context = LocalContext.current
    val bmp by produceState<Bitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
                    val scale = 168f / maxOf(info.size.width, info.size.height)
                    if (scale < 1f) d.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
                }
            }.getOrNull()
        }
    }
    bmp?.let { Image(it.asImageBitmap(), label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        ?: CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
}
