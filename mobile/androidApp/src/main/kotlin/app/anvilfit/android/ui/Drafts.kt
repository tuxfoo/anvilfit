// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import app.anvilfit.android.routeParts
import kotlinx.coroutines.launch

private class Drafts(val holder: SaveableStateHolder, val keys: ArrayList<String>)
private val LocalDrafts = staticCompositionLocalOf<Drafts> { error("DraftHost missing") }

/** Outside the navigation stack so popping a screen doesn't throw away its editors.
 * An expired token keeps the local account id. Removing the account retires it. */
@Composable
internal fun DraftHost(vm: AppViewModel, content: @Composable () -> Unit) {
    val holder = rememberSaveableStateHolder()
    val keys = rememberSaveable { arrayListOf<String>() }
    val accounts by vm.accounts.collectAsState()
    LaunchedEffect(accounts.map { it.id }) {
        keys.removeAll { key ->
            val gone = accounts.none { it.id == key.substringBefore('/') }
            if (gone) holder.removeState(key)
            gone
        }
    }
    CompositionLocalProvider(LocalDrafts provides remember(holder) { Drafts(holder, keys) }, content = content)
}

/** Opt in only non-secret editors. Include the member, record or conversation in the key.
 * Call clear when a successful save closes the form. */
@Composable
internal fun DraftPlace(account: String, vararg place: String, content: @Composable (clear: () -> Unit) -> Unit) {
    val drafts = LocalDrafts.current
    val key = routeParts(account, *place)
    SideEffect {
        if (key !in drafts.keys) drafts.keys.add(key)
    }
    drafts.holder.SaveableStateProvider(key) {
        content {
            drafts.holder.removeState(key)
            drafts.keys.remove(key)
        }
    }
}

/** Only update a still-mounted form and prevent double taps while SQLite is writing. */
@Composable
internal fun rememberEntrySave(): (write: () -> kotlinx.coroutines.Deferred<Boolean>, saved: () -> Unit) -> Unit {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    return { write, saved ->
        if (!busy) {
            busy = true
            scope.launch {
                try { if (write().await()) saved() } finally { busy = false }
            }
        }
    }
}
