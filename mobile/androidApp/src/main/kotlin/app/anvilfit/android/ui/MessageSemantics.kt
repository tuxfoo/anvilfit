// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import app.anvilfit.android.R
import app.anvilfit.core.media.StoredFile

/** Let Compose merge visible prose and metadata, leaving nested buttons and links actionable.
 * The gallery and chips are separate controls, so also announce their contents with the post. */
@Composable
internal fun Modifier.messageItem(pictures: Int, files: List<StoredFile>, voice: Boolean = false): Modifier {
    val attachments = listOfNotNull(
        if (pictures > 0) pluralStringResource(R.plurals.attached_pictures, pictures, pictures) else null,
        if (files.isNotEmpty()) stringResource(R.string.attached_files, files.joinToString { it.name }) else null,
        if (voice) stringResource(R.string.voice_note) else null,
    ).joinToString(". ")
    return semantics(mergeDescendants = true) {
        if (attachments.isNotEmpty()) stateDescription = attachments
    }
}
