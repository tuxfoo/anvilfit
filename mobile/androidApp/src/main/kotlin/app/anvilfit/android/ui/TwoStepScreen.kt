// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.android.net.TwoStepSetup
import app.anvilfit.android.net.TwoStepStatus
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Two-step sign-in with an authenticator app: turning it on and off, and new recovery codes. */
@Composable
fun TwoStepScreen(vm: AppViewModel, id: String, onBack: () -> Unit) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    val going = vm.twoStep.collectAsState().value[id]
    var status by remember(id) { mutableStateOf<TwoStepStatus?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    // "on", "off" or "codes": what the password is being asked for.
    var asking by rememberSaveable(id) { mutableStateOf<String?>(null) }
    // Passwords and codes are never kept in saved state.
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var asked by remember { mutableStateOf(false) }
    val busy = asked || id in vm.twoStepBusy.collectAsState().value
    LaunchedEffect(id, reload, going == null, busy) {
        // Rotation cancels the old screen's waiter. Reconcile the restored form with the completed request.
        if (going != null) asking = null
        if (busy) return@LaunchedEffect
        loadError = null
        val result = vm.twoStepStatus(id)
        ensureActive()
        result.fold({ s ->
            status = s
            if (s.enabled && asking == "on" || !s.enabled && (asking == "off" || asking == "codes")) asking = null
        }) { loadError = res.errorText(it, R.string.error_load) }
    }

    fun clear() { password = ""; code = ""; error = null }
    fun run(work: suspend () -> Throwable?) {
        if (busy) return
        asked = true; error = null
        scope.launch {
            val e = work()
            asked = false
            if (e == null) { clear(); asking = null; reload++ } else error = res.errorText(e, R.string.error_save)
        }
    }

    AccountPage(R.string.two_step_title, onBack) {
        val codes = going?.codes
        val setup = going?.setup
        if (codes != null) return@AccountPage Codes(vm, codes) { vm.twoStepDone(id) }
        if (setup != null) return@AccountPage Scan(setup, code, { code = it; error = null }, error, busy, onCancel = { clear(); vm.twoStepDone(id) }) { run { vm.twoStepEnable(id, code.filter(Char::isDigit)) } }
        val s = status ?: return@AccountPage NotYet(loadError) { reload++ }
        Text(stringResource(if (s.enabled) R.string.two_step_on else R.string.two_step_off_why))
        if (s.enabled) {
            Text(stringResource(R.string.two_step_left, s.recoveryCodesLeft))
            if (s.recoveryCodesLeft <= 3) Text(stringResource(R.string.two_step_running_out), color = MaterialTheme.colorScheme.error)
        }
        val what = asking
        if (what == null) {
            if (!s.enabled) Button(onClick = { asking = "on" }) { Text(stringResource(R.string.two_step_turn_on)) }
            else {
                OutlinedButton(onClick = { asking = "codes" }) { Text(stringResource(R.string.two_step_new_codes)) }
                OutlinedButton(onClick = { asking = "off" }) { Text(stringResource(R.string.two_step_turn_off)) }
            }
            return@AccountPage
        }
        when (what) { "codes" -> Text(stringResource(R.string.two_step_confirm_codes)); "off" -> Text(stringResource(R.string.two_step_confirm_off)) }
        PasswordField(password, R.string.two_step_password) { password = it; error = null }
        if (what != "on") CodeField(code, R.string.two_step_code_or_recovery) { code = it; error = null }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Buttons(
            when (what) { "codes" -> R.string.two_step_make_codes; "off" -> R.string.two_step_turn_off; else -> R.string.goals_next },
            !busy && password.isNotEmpty() && (what == "on" || code.isNotBlank()), { clear(); asking = null },
        ) {
            run {
                when (what) { "codes" -> vm.newRecoveryCodes(id, password, code.trim()); "off" -> vm.twoStepOff(id, password, code.trim()); else -> vm.twoStepBegin(id, password) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Buttons(yes: Int, enabled: Boolean, onCancel: () -> Unit, onYes: () -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Button(enabled = enabled, onClick = onYes) { Text(stringResource(yes)) }
    OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel)) }
}

@Composable
private fun CodeField(code: String, label: Int, onChange: (String) -> Unit) =
    OutlinedTextField(code, { onChange(it.take(20)) }, label = { Text(stringResource(label)) }, singleLine = true, keyboardOptions = PASSWORD_KEYBOARD)

@Suppress("UnusedReceiverParameter")
@Composable
private fun ColumnScope.Scan(setup: TwoStepSetup, code: String, onCode: (String) -> Unit, error: String?, busy: Boolean, onCancel: () -> Unit, onDone: () -> Unit) {
    val ctx = LocalContext.current
    var noApp by remember { mutableStateOf(false) }
    Text(stringResource(R.string.two_step_add))
    Button(onClick = {
        try { ctx.startActivity(Intent(Intent.ACTION_VIEW, setup.uri.toUri())) } catch (_: ActivityNotFoundException) { noApp = true }
    }) { Text(stringResource(R.string.two_step_open_app)) }
    if (noApp) Text(stringResource(R.string.two_step_no_app), color = MaterialTheme.colorScheme.error)
    Text(stringResource(R.string.two_step_key))
    SelectionContainer { Text(setup.secret.chunked(4).joinToString(" "), fontFamily = FontFamily.Monospace) }
    OutlinedButton(onClick = { copySecret(ctx, setup.secret) }) { Text(stringResource(R.string.two_step_copy_key)) }
    Text(stringResource(R.string.two_step_scan))
    Qr(setup.uri)
    CodeField(code, R.string.two_step_code_from_app, onCode)
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    Buttons(R.string.two_step_turn_on, !busy && code.count { it.isDigit() } == 6, onCancel, onDone)
}

/** The recovery codes, until the person says they're kept somewhere: the server can't show them again. */
@OptIn(ExperimentalLayoutApi::class)
@Suppress("UnusedReceiverParameter")
@Composable
private fun ColumnScope.Codes(vm: AppViewModel, codes: List<String>, onSaved: () -> Unit) {
    val ctx = LocalContext.current
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { it.write((res.getString(R.string.two_step_codes_file) + "\n\n" + codes.joinToString("\n") + "\n").toByteArray()) } }.isSuccess
            }
            vm.message.value = res.getString(if (ok) R.string.two_step_file_saved else R.string.two_step_file_failed)
        }
    }
    Text(stringResource(R.string.two_step_save_codes))
    SelectionContainer { Text(codes.joinToString("\n"), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleMedium) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { copySecret(ctx, codes.joinToString("\n")) }) { Text(stringResource(R.string.two_step_copy)) }
        OutlinedButton(onClick = { save.launch("anvilfit-recovery-codes.txt") }) { Text(stringResource(R.string.two_step_save_file)) }
    }
    Button(onClick = onSaved) { Text(stringResource(R.string.two_step_saved)) }
}

/** Copied without the text showing in the system's clipboard preview (Android says itself that it was copied). */
internal fun copySecret(ctx: Context, text: String) {
    val clip = ClipData.newPlainText("AnvilFit", text)
    clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    ctx.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(clip)
}

/** Dark on white whatever the theme, with the quiet edge scanners need. */
@Composable
private fun Qr(text: String) {
    val m = remember(text) { qrMatrix(text) }
    val label = stringResource(R.string.two_step_qr)
    Canvas(Modifier.background(Color.White).padding(16.dp).size(200.dp).semantics { contentDescription = label }) {
        val cell = size.minDimension / m.width
        // A hair larger than its place, so no light lines show between neighbours.
        for (y in 0 until m.height) for (x in 0 until m.width) if (m[x, y]) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
    }
}

internal fun qrMatrix(text: String) = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0))
