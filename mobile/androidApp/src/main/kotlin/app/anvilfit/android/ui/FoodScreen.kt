// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import app.anvilfit.android.R
import app.anvilfit.core.day.DayView
import app.anvilfit.android.errorText
import androidx.compose.ui.res.stringResource
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Lock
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.anvilfit.android.scan.CameraScanner
import app.anvilfit.core.food.BarcodeResult
import app.anvilfit.core.food.Barcodes
import app.anvilfit.core.food.Favourites
import app.anvilfit.core.food.FoodProduct
import app.anvilfit.core.food.entryFor
import app.anvilfit.core.model.MealType
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.SyncRecord
import kotlinx.coroutines.launch
import kotlinx.serialization.serializer
import java.time.LocalTime

private val MEALS = listOf(MealType.BREAKFAST to R.string.meal_breakfast, MealType.LUNCH to R.string.meal_lunch, MealType.DINNER to R.string.meal_dinner, MealType.SNACK to R.string.meal_snack)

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

// Keep the selected food alongside the editable fields when visiting Meal plans. Recreating only
// the visible text would lose the serving, extra nutrients and photo credit when the draft is saved.
@Composable
private inline fun <reified T : Any> rememberFoodValue(account: String) =
    rememberSaveable(account, stateSaver = Saver<T?, String>(
        save = { value -> value?.let { Payloads.json.encodeToString(serializer<T>(), it) } },
        restore = { Payloads.json.decodeFromString(serializer<T>(), it) },
    )) { mutableStateOf<T?>(null) }

/**
 * Logging food on the phone: by hand, from a recent food, or by scanning the package's barcode
 * (looked up through the account's own server). Saved like water: kept on the phone until sent.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FoodScreen(vm: AppViewModel, accountId: String, onDone: () -> Unit, onSaved: () -> Unit, onEntry: (String) -> Unit = {}, onPlans: () -> Unit = {}) {
    val context = LocalContext.current
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    val save = rememberEntrySave()
    var meal by rememberSaveable(accountId) { mutableStateOf(mealNow()) }
    var name by rememberSaveable(accountId) { mutableStateOf("") }
    var brand by rememberSaveable(accountId) { mutableStateOf("") }
    var kcal by rememberSaveable(accountId) { mutableStateOf("") }
    var protein by rememberSaveable(accountId) { mutableStateOf("") }
    var carbs by rememberSaveable(accountId) { mutableStateOf("") }
    var fat by rememberSaveable(accountId) { mutableStateOf("") }
    // Calories worked out from protein, carbs and fat unless the person enters them (or a label lists others).
    var kcalLocked by rememberSaveable(accountId) { mutableStateOf(true) }
    // What the form started from (a product, a recent food): keeps its other nutrients and serving.
    var base by rememberFoodValue<Payloads.Nutrition>(accountId)
    var barcode by rememberSaveable(accountId) { mutableStateOf<String?>(null) }
    var product by rememberFoodValue<FoodProduct>(accountId)
    var perServing by rememberSaveable(accountId) { mutableStateOf(true) }
    var servings by rememberSaveable(accountId) { mutableStateOf("1") }
    var scanning by remember { mutableStateOf(false) }
    var typed by rememberSaveable(accountId) { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var looking by remember { mutableStateOf(false) }
    var recent by remember { mutableStateOf<List<SyncRecord>>(emptyList()) }
    LaunchedEffect(accountId) { recent = vm.recentFoods(accountId) }
    // Favourites (kept on the server), listed before the recent foods that aren't favourites already.
    var favourites by remember { mutableStateOf<List<SyncRecord>>(emptyList()) }
    LaunchedEffect(accountId) { favourites = vm.favouriteFoods(accountId) }
    // The favourite or recent food the form was filled from (its id), for adding or removing it.
    var chosen by rememberFoodValue<SyncRecord>(accountId)
    var faveBusy by remember { mutableStateOf(false) }
    // The scanned product's package photo, once the server has fetched it into the account's photos.
    var packagePhoto by rememberFoodValue<app.anvilfit.android.net.ProductPhoto>(accountId)
    var fetchingPhoto by remember { mutableStateOf(false) }
    // The followed meal plan's day (needs a connection), and what's been eaten (the phone's copy).
    val accounts by vm.accounts.collectAsState()
    var plan by remember { mutableStateOf<app.anvilfit.android.net.PlanDayOnly?>(null) }
    LaunchedEffect(accountId) { plan = vm.planToday(accountId).getOrNull() }
    // What's been eaten today (the phone's copy, so it works offline), shown first so nothing is
    // entered twice; read again after an entry is written or a sync brings new data.
    val changes by vm.localChanges.collectAsState()
    val syncing by vm.syncing.collectAsState()
    val eatenToday by produceState<DayView?>(null, accountId, changes, syncing) { value = vm.dayAsync(accountId, java.time.LocalDate.now(vm.zoneOf(accountId))) }

    fun fill(n: Payloads.Nutrition) {
        base = n.copy(photos = emptyList(), photoCredits = emptyMap())
        name = n.name.orEmpty(); brand = n.brand.orEmpty()
        kcal = fmt(Math.round(n.kcal).toDouble()); protein = fmt(n.proteinG); carbs = fmt(n.carbsG); fat = fmt(n.fatG)
        kcalLocked = app.anvilfit.core.food.Macros.matches(n.kcal, n.proteinG, n.carbsG, n.fatG)
    }

    // [servings] is a number of servings, or grams (ml) eaten when going by weight.
    fun byServing(p: FoodProduct) = perServing && p.servingAmount != null
    fun applyProduct(p: FoodProduct) {
        val q = num(servings)?.takeIf { it > 0 }
        fill(if (byServing(p)) p.entryFor(p.servingAmount!!, meal, q ?: 1.0) else p.entryFor(q ?: 100.0, meal))
    }

    fun onCode(raw: String) {
        val code = Barcodes.normalize(raw) ?: run { status = res.getString(R.string.food_invalid_barcode); return }
        scanning = false; looking = true; status = null; chosen = null; packagePhoto = null
        scope.launch {
            val result = vm.lookupBarcode(accountId, code)
            looking = false
            barcode = code
            result.onFailure {
                product = null
                status = res.getString(R.string.food_lookup_failed)
            }.onSuccess { r ->
                product = r.product
                val mine = r.mine
                when {
                    mine != null -> {
                        val last = Payloads.json.decodeFromJsonElement(Payloads.Nutrition.serializer(), mine.payload)
                        fill(last)
                        // The amount box shows what that entry was: servings of the product's serving, else grams worked out from its calories.
                        r.product?.let { p ->
                            val sa = p.servingAmount
                            val per = p.per100["kcal"]?.takeIf { it > 0 }
                            if (sa != null && last.servingSize != null && last.servingSize == p.servingSize) { perServing = true; servings = fmt(last.servings ?: 1.0) }
                            else if (per != null) { perServing = false; servings = fmt(Math.round(last.kcal / per * 100).toDouble()) }
                        }
                        status = res.getString(R.string.food_filled_from_last)
                    }
                    r.product != null -> {
                        perServing = r.product!!.servingAmount != null; servings = if (perServing) "1" else "100"
                        applyProduct(r.product!!); status = null
                    }
                    r.lookup == BarcodeResult.NOT_FOUND -> status = res.getString(R.string.food_not_found)
                    r.lookup == BarcodeResult.OFF -> status = res.getString(R.string.food_lookup_off)
                    else -> status = res.getString(R.string.food_database_down)
                }
            }
        }
    }

    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) scanning = true else status = res.getString(R.string.food_no_camera)
    }
    fun startScan() {
        status = null
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) scanning = true
        else cameraPermission.launch(Manifest.permission.CAMERA)
    }

    val worked = app.anvilfit.core.food.Macros.kcal(num(protein), num(carbs), num(fat))
    val kcalValue = if (kcalLocked) worked?.toDouble() else num(kcal)
    // The same limits the server checks, said here rather than leaving Add food greyed out.
    val tooLarge = (kcalValue ?: 0.0) > Payloads.MAX_ENTRY_KCAL || listOf(protein, carbs, fat).any { (num(it) ?: 0.0) > Payloads.MAX_ENTRY_MACRO_G }
    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(R.string.accounts_add_food)) }, navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
            actions = { TextButton(onClick = onPlans) { Text(stringResource(R.string.plans_title)) } })
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                eatenToday?.let { EatenToday(it, onEntry) }
                if (scanning) {
                    CameraScanner(::onCode, Modifier.fillMaxWidth().aspectRatio(4f / 3f))
                    Text(stringResource(R.string.food_point_camera_barcode), style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { scanning = false }) { Text(stringResource(R.string.food_stop_scanning)) }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = ::startScan, enabled = !looking) {
                            Icon(Icons.Outlined.QrCodeScanner, null); Text("  " + stringResource(if (looking) R.string.food_looking_up else if (barcode != null) R.string.food_scan_another else R.string.food_scan_barcode))
                        }
                        barcode?.let { Text(stringResource(R.string.food_barcode, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(typed, { typed = it.filter(Char::isDigit).take(14) }, label = { Text(stringResource(R.string.food_type_barcode)) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                    TextButton(onClick = { onCode(typed) }, enabled = typed.length >= 8 && !looking) { Text(stringResource(R.string.food_look_up)) }
                }
                status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }

                product?.let { p ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(listOfNotNull(p.name ?: stringResource(R.string.food_unnamed_product), p.brand).joinToString(" · "), fontWeight = FontWeight.SemiBold)
                            Text(stringResource(R.string.food_per_100, p.unit, listOfNotNull(
                                p.per100["kcal"]?.let { res.getString(R.string.unit_kcal, Math.round(it).toString()) },
                                p.per100["proteinG"]?.let { res.getString(R.string.food_g_protein, fmt(it)) },
                                p.per100["carbsG"]?.let { res.getString(R.string.food_g_carbs, fmt(it)) },
                                p.per100["fatG"]?.let { res.getString(R.string.food_g_fat, fmt(it)) },
                            ).joinToString(" · ")), style = MaterialTheme.typography.bodySmall)
                            if (p.servingAmount != null) SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                                SegmentedButton(perServing, { perServing = true; servings = "1"; applyProduct(p) }, SegmentedButtonDefaults.itemShape(0, 2)) {
                                    Text(stringResource(R.string.food_one_serving, p.servingSize ?: "${fmt(p.servingAmount)} ${p.unit}"))
                                }
                                SegmentedButton(!perServing, { perServing = false; servings = "100"; applyProduct(p) }, SegmentedButtonDefaults.itemShape(1, 2)) { Text(stringResource(R.string.food_weight)) }
                            }
                            OutlinedTextField(servings, { servings = it; if (num(it)?.let { n -> n > 0 } == true) applyProduct(p) },
                                label = { Text(if (byServing(p)) stringResource(R.string.food_servings) else stringResource(R.string.food_amount, p.unit)) }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                            listOfNotNull(p.nutriScore?.let { "Nutri-Score ${it.uppercase()}" }, p.novaGroup?.let { "NOVA $it" })
                                .takeIf { it.isNotEmpty() }?.let { Text(it.joinToString(" · "), style = MaterialTheme.typography.bodySmall) }
                            if (p.allergens.isNotEmpty()) Text(stringResource(R.string.food_allergens, p.allergens.joinToString(", ")), style = MaterialTheme.typography.bodySmall)
                            val code = barcode
                            if (p.hasPhoto && code != null) {
                                val ph = packagePhoto
                                if (ph != null) Text(stringResource(R.string.food_photo_added, ph.credit), style = MaterialTheme.typography.bodySmall)
                                else TextButton(enabled = !fetchingPhoto, onClick = {
                                    fetchingPhoto = true
                                    scope.launch {
                                        vm.productPhoto(accountId, code).fold({ packagePhoto = it }, { status = res.errorText(it, R.string.food_photo_failed) })
                                        fetchingPhoto = false
                                    }
                                }) { Text(stringResource(if (fetchingPhoto) R.string.food_photo_fetching else R.string.food_add_package_photo)) }
                            }
                            Text(stringResource(R.string.food_from_open_food_facts),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                if (barcode == null && (favourites.isNotEmpty() || recent.isNotEmpty())) {
                    fun nutrition(r: SyncRecord) = runCatching { Payloads.json.decodeFromJsonElement(Payloads.Nutrition.serializer(), r.payload) }.getOrNull()
                    fun keyOf(r: SyncRecord) = nutrition(r)?.let { Favourites.key(it.barcode, it.name) }
                    val faveKeys = favourites.mapNotNull(::keyOf).toSet()
                    @Composable fun chips(list: List<SyncRecord>) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (r in list) {
                            val n = nutrition(r) ?: continue
                            FilterChip(selected = chosen?.id == r.id, onClick = { fill(n); barcode = n.barcode; product = null; chosen = r },
                                label = { Text(listOfNotNull(n.name, n.brand?.let { "($it)" }).joinToString(" ")) })
                        }
                    }
                    if (favourites.isNotEmpty()) {
                        Text(stringResource(R.string.food_favourites), style = MaterialTheme.typography.titleSmall)
                        chips(favourites)
                    }
                    val recentOnly = recent.filter { keyOf(it) !in faveKeys }.take(8)
                    if (recentOnly.isNotEmpty()) {
                        Text(stringResource(R.string.food_recent), style = MaterialTheme.typography.titleSmall)
                        chips(recentOnly)
                    }
                    chosen?.let { c ->
                        val key = keyOf(c)
                        val fave = favourites.firstOrNull { it.id == c.id } ?: favourites.firstOrNull { key != null && keyOf(it) == key }
                        TextButton(enabled = !faveBusy, onClick = {
                            faveBusy = true
                            scope.launch {
                                vm.setFavourite(accountId, c.id, fave).fold({ list ->
                                    favourites = list; status = null
                                    // Stay on the same food: its new favourite, or (removed) its recent entry, which can be added again.
                                    chosen = (list + recent).firstOrNull { key != null && keyOf(it) == key }
                                }, { status = res.errorText(it, R.string.error_save) })
                                faveBusy = false
                            }
                        }) { Text(stringResource(if (fave != null) R.string.food_unfavourite else R.string.food_favourite)) }
                    }
                }

                HorizontalDivider()
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    // Four across: no tick (the fill shows the choice), and words shrink rather than break on small screens or large text.
                    MEALS.forEachIndexed { i, (m, label) ->
                        SegmentedButton(meal == m, { meal = m }, SegmentedButtonDefaults.itemShape(i, MEALS.size), icon = {}) {
                            FitText(stringResource(label))
                        }
                    }
                }
                plan?.let { p ->
                    PlanCard(p, meal, eatenToday, writable = accounts.firstOrNull { it.id == accountId }?.paused != true) { f ->
                        vm.logPlanned(accountId, f, meal)
                    }
                }
                OutlinedTextField(name, { name = it.take(200) }, label = { Text(stringResource(R.string.food_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (barcode != null || brand.isNotEmpty()) OutlinedTextField(brand, { brand = it.take(200) }, label = { Text(stringResource(R.string.food_brand)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (kcalLocked) OutlinedTextField(worked?.let { if (it > Payloads.MAX_ENTRY_KCAL) "> ${res.num(Payloads.MAX_ENTRY_KCAL.toLong())}" else it.toString() }.orEmpty(), {}, readOnly = true, isError = tooLarge, label = { Text(stringResource(R.string.food_calories), maxLines = 1) },
                        suffix = { Text(stringResource(R.string.food_kcal_suffix)) },
                        trailingIcon = { Icon(Icons.Default.Lock, stringResource(R.string.food_kcal_locked)) }, singleLine = true, modifier = Modifier.weight(1f))
                    else NumberField(kcal, { kcal = it }, stringResource(R.string.food_calories_kcal), Modifier.weight(1f))
                    NumberField(protein, { protein = it }, stringResource(R.string.food_protein_g), Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField(carbs, { carbs = it }, stringResource(R.string.food_carbs_g), Modifier.weight(1f))
                    NumberField(fat, { fat = it }, stringResource(R.string.food_fat_g), Modifier.weight(1f))
                }
                if (kcalLocked) Text(stringResource(if (worked == null) R.string.food_kcal_enter_macros else R.string.food_kcal_worked_out),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (tooLarge) Text(stringResource(R.string.food_too_large), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite })
                TextButton(onClick = { if (kcalLocked) kcal = worked?.toString().orEmpty(); kcalLocked = !kcalLocked }) {
                    Text(stringResource(if (kcalLocked) R.string.food_kcal_type_it else R.string.food_kcal_from_macros))
                }
                Button(
                    onClick = {
                        val entry = (base ?: Payloads.Nutrition(kcal = 0.0)).copy(
                            kcal = kcalValue ?: 0.0, proteinG = num(protein), carbsG = num(carbs), fatG = num(fat),
                            name = name.trim().ifEmpty { null }, brand = brand.trim().ifEmpty { null }, mealType = meal, barcode = barcode,
                        ).let { e -> packagePhoto?.takeIf { barcode != null }?.let { ph -> e.copy(photos = listOf(ph.id), photoCredits = mapOf(ph.id to ph.credit)) } ?: e }
                        save({ vm.addFood(accountId, entry) }, onSaved)
                    },
                    enabled = kcalValue != null && !tooLarge && name.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.accounts_add_food)) }
                Text(stringResource(R.string.log_saved_phone_sent_next),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Today's meals so far, each with its foods and calories; says so when nothing's logged yet. */
@Composable
private fun EatenToday(day: DayView, onEntry: (String) -> Unit) {
    val res = LocalResources.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (day.meals.isEmpty()) {
                Text(stringResource(R.string.food_today_none), style = MaterialTheme.typography.bodyMedium)
                return@Column
            }
            Text(stringResource(R.string.food_today_total, res.num(Math.round(day.intakeKcal))), style = MaterialTheme.typography.titleSmall)
            for (m in day.meals) {
                Text(stringResource(R.string.food_today_meal, res.mealLabel(m.type), res.num(Math.round(m.kcal))), style = MaterialTheme.typography.labelLarge)
                // Each food opens its entry, to see everything in it or change it.
                for (f in m.items) Text(
                    res.getString(R.string.food_today_item, f.name ?: res.getString(R.string.day_food), res.num(Math.round(f.kcal))),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().clickable(onClickLabel = res.getString(R.string.food_entry_open), role = androidx.compose.ui.semantics.Role.Button) { onEntry(f.id) }.padding(vertical = 6.dp),
                )
            }
        }
    }
}

/** The followed plan's foods for [meal], each logged with one tap; eaten ones are marked. */
@Composable
private fun PlanCard(p: app.anvilfit.android.net.PlanDayOnly, meal: MealType, today: app.anvilfit.core.day.DayView?, writable: Boolean, onLog: (app.anvilfit.core.food.PlannedFood) -> Unit) {
    val res = LocalResources.current
    val items = p.day.meals.filter { it.meal == meal }
    val names = today?.meals?.firstOrNull { it.type == meal }?.items?.map { it.name }.orEmpty()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.plan_title, p.name), style = MaterialTheme.typography.titleSmall)
            if (p.totals.kcal > 0 && today != null) Text(
                stringResource(R.string.plan_today_kcal, res.num(Math.round(today.intakeKcal)), res.num(Math.round(p.totals.kcal))),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (items.all { it.items.isEmpty() && it.note.isNullOrBlank() }) Text(stringResource(R.string.plan_meal_none), style = MaterialTheme.typography.bodyMedium)
            for (m in items) {
                for (f in m.items) {
                    val label = stringResource(R.string.plan_log_label, f.name)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(f.name, style = MaterialTheme.typography.bodyMedium)
                            listOfNotNull(f.amount, f.kcal?.let { stringResource(R.string.plan_item_kcal, res.num(Math.round(it))) }).takeIf { it.isNotEmpty() }
                                ?.let { Text(it.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                        if (app.anvilfit.core.food.MealPlans.eaten(f, names)) Text(stringResource(R.string.plan_logged), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                        else TextButton(onClick = { onLog(f) }, enabled = writable, modifier = Modifier.semantics { contentDescription = label }) { Text(stringResource(R.string.plan_log)) }
                    }
                }
                m.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            p.day.note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun NumberField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier) =
    OutlinedTextField(value, { onChange(it.take(10)) }, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = modifier)
