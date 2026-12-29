// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.core.text.initials
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/** The screen owns both pending requests and decoded pictures. Never share across accounts. */
internal class Avatars(private val scope: CoroutineScope, private val load: suspend (String, String) -> Bitmap?) {
    private data class Key(val user: String, val version: String)
    private val cache = object : LruCache<Key, Deferred<Bitmap?>>(32) {
        override fun create(key: Key) = scope.async { load(key.user, key.version) }
    }

    suspend fun get(user: String, version: String) = cache.get(Key(user, version)).await()
}

@Composable
internal fun rememberAvatars(vm: AppViewModel, account: String): Avatars {
    val scope = rememberCoroutineScope()
    return remember(vm, account) { Avatars(scope) { user, version -> vm.picture(account, user, version) } }
}

@Composable
internal fun Avatar(avatars: Avatars, user: String, version: String?, name: String) {
    val picture by produceState<Bitmap?>(null, avatars, user, version) {
        value = null
        if (version != null) value = avatars.get(user, version)
    }
    Portrait(picture, name)
}

@Composable
private fun Portrait(picture: Bitmap?, name: String, size: Int = 32) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        if (picture != null) Image(picture.asImageBitmap(), null, Modifier.fillMaxSize())
        else Text(initials(name), Modifier.clearAndSetSemantics {}, maxLines = 1,
            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 6.sp, maxFontSize = 12.sp),
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun PictureEditor(
    vm: AppViewModel, account: String, user: String, version: String?, name: String, onSaved: (String?) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val picture by produceState<Bitmap?>(null, account, user, version) {
        value = null
        if (version != null) value = vm.picture(account, user, version)
    }
    var busy by remember(account, user) { mutableStateOf(false) }
    var error by remember(account, user) { mutableStateOf<String?>(null) }
    fun change(uri: Uri?) {
        busy = true
        scope.launch {
            error = vm.setPicture(account, uri, onSaved)
            busy = false
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) change(uri)
    }
    HorizontalDivider()
    Text(stringResource(R.string.profile_picture), style = MaterialTheme.typography.titleMedium)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Portrait(picture, name, 72)
        Column {
            OutlinedButton(enabled = !busy, onClick = {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }) { Text(stringResource(R.string.profile_choose)) }
            if (version != null) TextButton(enabled = !busy, onClick = { change(null) }) {
                Text(stringResource(R.string.profile_remove))
            }
        }
    }
    Text(stringResource(R.string.profile_hint), style = MaterialTheme.typography.bodySmall)
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}
