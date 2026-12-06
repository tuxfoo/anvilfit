// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.anvilfit.android.scan.CameraScanner
import app.anvilfit.core.food.BarcodeResult
import app.anvilfit.core.food.Barcodes
import app.anvilfit.core.food.FoodProduct
import app.anvilfit.core.food.entryFor
import app.anvilfit.core.model.MealType
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.SyncRecord
import kotlinx.coroutines.launch
import java.time.LocalTime

private val MEALS = listOf(MealType.BREAKFAST to "Breakfast", MealType.LUNCH to "Lunch", MealType.DINNER to "Dinner", MealType.SNACK to "Snack")

private fun mealNow(): MealType = LocalTime.now().hour.let { h ->
    when { h < 11 -> MealType.BREAKFAST; h < 16 -> MealType.LUNCH; h < 21 -> MealType.DINNER; else -> MealType.SNACK }
}

private fun fmt(v: Double?): String = when {
    v == null -> ""
    v == Math.floor(v) && v < 1e9 -> v.toLong().toString()
    else -> v.toString()
}

/** Typed numbers: a comma works as a decimal point too; negative or nonsense is "not given". */
private fun num(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it >= 0 && it.isFinite() }

/**
 * Logging food on the phone: by hand, from a recent food, or by scanning the package's barcode
 * (looked up through the account's own server). Saved like water: kept on the phone until sent.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FoodScreen(vm: AppViewModel, accountId: String, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var meal by remember { mutableStateOf(mealNow()) }
    var name by remember { mutableStateOf("") }
    var brand by remember { mutableStateOf("") }
    var kcal by remember { mutableStateOf("") }
    var protein by remember { mutableStateOf("") }
    var carbs by remember { mutableStateOf("") }
    var fat by remember { mutableStateOf("") }
    // What the form started from (a product, a recent food): keeps its other nutrients and serving.
    var base by remember { mutableStateOf<Payloads.Nutrition?>(null) }
    var barcode by remember { mutableStateOf<String?>(null) }
    var product by remember { mutableStateOf<FoodProduct?>(null) }
    var perServing by remember { mutableStateOf(true) }
    var servings by remember { mutableStateOf("1") }
    var scanning by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var looking by remember { mutableStateOf(false) }
    var recent by remember { mutableStateOf<List<SyncRecord>>(emptyList()) }
    LaunchedEffect(accountId) { recent = vm.recentFoods(accountId) }

    fun fill(n: Payloads.Nutrition) {
        base = n.copy(photos = emptyList(), photoCredits = emptyMap())
        name = n.name.orEmpty(); brand = n.brand.orEmpty()
        kcal = fmt(Math.round(n.kcal).toDouble()); protein = fmt(n.proteinG); carbs = fmt(n.carbsG); fat = fmt(n.fatG)
    }

    // [servings] is a number of servings, or grams (ml) eaten when going by weight.
    fun byServing(p: FoodProduct) = perServing && p.servingAmount != null
    fun applyProduct(p: FoodProduct) {
        val q = num(servings)?.takeIf { it > 0 }
        fill(if (byServing(p)) p.entryFor(p.servingAmount!!, meal, q ?: 1.0) else p.entryFor(q ?: 100.0, meal))
    }

    fun onCode(raw: String) {
        val code = Barcodes.normalize(raw) ?: run { status = "That isn't a valid barcode: check the numbers under the stripes."; return }
        scanning = false; looking = true; status = null
        scope.launch {
            val result = vm.lookupBarcode(accountId, code)
            looking = false
            barcode = code
            result.onFailure {
                product = null
                status = "Couldn't look it up (no connection?). Fill it in below: the barcode is saved with the entry."
            }.onSuccess { r ->
                product = r.product
                val mine = r.mine
                when {
                    mine != null -> {
                        fill(Payloads.json.decodeFromJsonElement(Payloads.Nutrition.serializer(), mine.payload))
                        status = "Filled in from your last entry of this."
                    }
                    r.product != null -> {
                        perServing = r.product!!.servingAmount != null; servings = if (perServing) "1" else "100"
                        applyProduct(r.product!!); status = null
                    }
                    r.lookup == BarcodeResult.NOT_FOUND -> status = "Not in Open Food Facts yet. Fill it in below: the barcode is saved, so scanning it again fills it in."
                    r.lookup == BarcodeResult.OFF -> status = "Looking up barcodes is turned off on this server. Fill it in below: the barcode is saved with the entry."
                    else -> status = "The food database can't be reached right now. Fill it in below, or try again later."
                }
            }
        }
    }

    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) scanning = true else status = "Without the camera you can type the barcode's numbers instead."
    }
    fun startScan() {
        status = null
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) scanning = true
        else cameraPermission.launch(Manifest.permission.CAMERA)
    }

    val kcalValue = num(kcal)
    Scaffold(topBar = {
        TopAppBar(title = { Text("Add food") }, navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (scanning) {
                    CameraScanner(::onCode, Modifier.fillMaxWidth().aspectRatio(4f / 3f))
                    Text("Point the camera at the barcode.", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { scanning = false }) { Text("Stop scanning") }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = ::startScan, enabled = !looking) {
                            Icon(Icons.Outlined.QrCodeScanner, null); Text(if (looking) "  Looking it up…" else if (barcode != null) "  Scan another" else "  Scan barcode")
                        }
                        barcode?.let { Text("Barcode $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(typed, { typed = it.filter(Char::isDigit).take(14) }, label = { Text("Or type the barcode") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                    TextButton(onClick = { onCode(typed) }, enabled = typed.length >= 8 && !looking) { Text("Look up") }
                }
                status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }

                product?.let { p ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(listOfNotNull(p.name ?: "Unnamed product", p.brand).joinToString(" · "), fontWeight = FontWeight.SemiBold)
                            Text("Per 100 ${p.unit}: " + listOfNotNull(
                                p.per100["kcal"]?.let { "${Math.round(it)} kcal" },
                                p.per100["proteinG"]?.let { "${fmt(it)} g protein" },
                                p.per100["carbsG"]?.let { "${fmt(it)} g carbs" },
                                p.per100["fatG"]?.let { "${fmt(it)} g fat" },
                            ).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                            if (p.servingAmount != null) SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                                SegmentedButton(perServing, { perServing = true; servings = "1"; applyProduct(p) }, SegmentedButtonDefaults.itemShape(0, 2)) {
                                    Text("1 serving (${p.servingSize ?: "${fmt(p.servingAmount)} ${p.unit}"})")
                                }
                                SegmentedButton(!perServing, { perServing = false; servings = "100"; applyProduct(p) }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("By weight") }
                            }
                            OutlinedTextField(servings, { servings = it; if (num(it)?.let { n -> n > 0 } == true) applyProduct(p) },
                                label = { Text(if (byServing(p)) "Servings" else "Amount (${p.unit})") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                            listOfNotNull(p.nutriScore?.let { "Nutri-Score ${it.uppercase()}" }, p.novaGroup?.let { "NOVA $it" })
                                .takeIf { it.isNotEmpty() }?.let { Text(it.joinToString(" · "), style = MaterialTheme.typography.bodySmall) }
                            if (p.allergens.isNotEmpty()) Text("Allergens: ${p.allergens.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
                            Text("From Open Food Facts (Open Database License). Check the values against the label.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                if (recent.isNotEmpty() && barcode == null) {
                    Text("Recent", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (r in recent.take(8)) {
                            val n = runCatching { Payloads.json.decodeFromJsonElement(Payloads.Nutrition.serializer(), r.payload) }.getOrNull() ?: continue
                            FilterChip(selected = base?.name == n.name && base?.kcal == n.kcal, onClick = { fill(n); barcode = n.barcode; product = null },
                                label = { Text(listOfNotNull(n.name, n.brand?.let { "($it)" }).joinToString(" ")) })
                        }
                    }
                }

                HorizontalDivider()
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    MEALS.forEachIndexed { i, (m, label) -> SegmentedButton(meal == m, { meal = m }, SegmentedButtonDefaults.itemShape(i, MEALS.size)) { Text(label) } }
                }
                OutlinedTextField(name, { name = it.take(200) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (barcode != null || brand.isNotEmpty()) OutlinedTextField(brand, { brand = it.take(200) }, label = { Text("Brand") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField(kcal, { kcal = it }, "Calories (kcal)", Modifier.weight(1f))
                    NumberField(protein, { protein = it }, "Protein (g)", Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField(carbs, { carbs = it }, "Carbs (g)", Modifier.weight(1f))
                    NumberField(fat, { fat = it }, "Fat (g)", Modifier.weight(1f))
                }
                Button(
                    onClick = {
                        val entry = (base ?: Payloads.Nutrition(kcal = 0.0)).copy(
                            kcal = kcalValue ?: 0.0, proteinG = num(protein), carbsG = num(carbs), fatG = num(fat),
                            name = name.trim().ifEmpty { null }, brand = brand.trim().ifEmpty { null }, mealType = meal, barcode = barcode,
                        )
                        vm.addFood(accountId, entry)
                        onDone()
                    },
                    enabled = kcalValue != null && kcalValue < 20_000 && name.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Add food") }
                Text("Saved on the phone and sent with the next sync, so it works without a connection.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun NumberField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier) =
    OutlinedTextField(value, { onChange(it.take(10)) }, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = modifier)
