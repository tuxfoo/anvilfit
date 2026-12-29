// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.food

import app.anvilfit.core.roundToLongOrZero
import app.anvilfit.core.model.MealType
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.SyncRecord
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * A packaged food as found by its barcode, with nutrients per 100 g (or 100 ml for drinks) keyed
 * like the nutrient catalog ([app.anvilfit.core.model.NutrientCatalog]) plus "kcal".
 */
@Serializable
data class FoodProduct(
    val barcode: String,
    val name: String? = null,
    val brand: String? = null,
    /** Package size as printed, e.g. "400 g". */
    val quantity: String? = null,
    /** One serving as printed, e.g. "15 g", and in grams (or ml) when known. */
    val servingSize: String? = null,
    val servingAmount: Double? = null,
    /** "g" or "ml": what the per-100 values are per. */
    val unit: String = "g",
    val per100: Map<String, Double> = emptyMap(),
    /** Nutri-Score grade a–e and NOVA processing group 1–4, when the database has them. */
    val nutriScore: String? = null,
    val novaGroup: Int? = null,
    val allergens: List<String> = emptyList(),
    /** Whether there's a front-of-pack photo (fetched by the server on request, never hot-linked). */
    val hasPhoto: Boolean = false,
    val source: String = "Open Food Facts",
)

/** The answer to a barcode lookup (`GET /api/v1/food/barcode/{code}`). */
@Serializable
data class BarcodeResult(
    val barcode: String,
    /** [FOUND], [NOT_FOUND], [OFF] (the admin turned lookups off) or [UNAVAILABLE] (the database can't be reached). */
    val lookup: String,
    val product: FoodProduct? = null,
    /** The member's own latest entry with this barcode, if any. */
    val mine: SyncRecord? = null,
) {
    companion object {
        const val FOUND = "found"
        const val NOT_FOUND = "not_found"
        const val OFF = "off"
        const val UNAVAILABLE = "unavailable"
    }
}

/** A product's front photo, stored as the member's own (`POST /api/v1/food/barcode/{code}/photo`). */
@Serializable
data class FoodPhoto(val id: String, val credit: String)

/**
 * A food entry for [amount] grams (or ml) of the product: per-100 values scaled, rounded sensibly,
 * with the name, brand, barcode and serving description filled in.
 */
fun FoodProduct.entryFor(amount: Double, mealType: MealType = MealType.UNKNOWN, servings: Double = 1.0): Payloads.Nutrition {
    val f = amount / 100.0 * servings
    fun r(v: Double) = if (v >= 10) (v * 10).roundToLongOrZero() / 10.0 else (v * 100).roundToLongOrZero() / 100.0
    val fields = buildJsonObject {
        put("kcal", ((per100["kcal"] ?: 0.0) * f).roundToLongOrZero().toDouble())
        for ((k, v) in per100) if (k != "kcal") put(k, r(v * f))
        name?.let { put("name", it) }
        brand?.let { put("brand", it) }
        put("barcode", barcode)
        put("servings", servings)
        put("servingSize", if (amount == servingAmount && servingSize != null) servingSize else "${formatAmount(amount)} $unit")
        put("mealType", mealType.name)
    }
    return Payloads.json.decodeFromJsonElement(Payloads.Nutrition.serializer(), fields)
}

private fun formatAmount(v: Double) = if (v == kotlin.math.floor(v)) v.toLong().toString() else v.toString()

/**
 * Reads products from the Open Food Facts API (v2, `GET /api/v2/product/{barcode}`), whose data is
 * under the Open Database License and whose images are CC BY-SA. Mapping written from the public API
 * documentation: `nutriments.<name>_100g` values are in grams for nutrients measured by mass, kcal for
 * `energy-kcal_100g`, kJ for `energy_100g`.
 */
object OpenFoodFacts {
    /** The fields asked for, to keep responses small. */
    const val FIELDS = "code,product_name,generic_name,brands,quantity,product_quantity_unit,serving_size,serving_quantity," +
        "nutriments,nutriscore_grade,nova_group,allergens_tags,image_front_url"

    /** Credit line for photos from the database. */
    const val PHOTO_CREDIT = "Photo: Open Food Facts contributors, CC BY-SA"

    /** Open Food Facts nutrient name → catalog key and the factor from grams to the catalog's unit. */
    private val NUTRIENTS: List<Triple<String, String, Double>> = listOf(
        Triple("proteins", "proteinG", 1.0),
        Triple("carbohydrates", "carbsG", 1.0),
        Triple("fat", "fatG", 1.0),
        Triple("fiber", "fiberG", 1.0),
        Triple("sugars", "sugarG", 1.0),
        Triple("saturated-fat", "saturatedFatG", 1.0),
        Triple("trans-fat", "transFatG", 1.0),
        Triple("monounsaturated-fat", "monounsaturatedFatG", 1.0),
        Triple("polyunsaturated-fat", "polyunsaturatedFatG", 1.0),
        Triple("cholesterol", "cholesterolMg", 1e3),
        Triple("sodium", "sodiumMg", 1e3),
        Triple("potassium", "potassiumMg", 1e3),
        Triple("calcium", "calciumMg", 1e3),
        Triple("iron", "ironMg", 1e3),
        Triple("magnesium", "magnesiumMg", 1e3),
        Triple("phosphorus", "phosphorusMg", 1e3),
        Triple("zinc", "zincMg", 1e3),
        Triple("copper", "copperMg", 1e3),
        Triple("manganese", "manganeseMg", 1e3),
        Triple("selenium", "seleniumUg", 1e6),
        Triple("chromium", "chromiumUg", 1e6),
        Triple("molybdenum", "molybdenumUg", 1e6),
        Triple("iodine", "iodineUg", 1e6),
        Triple("chloride", "chlorideMg", 1e3),
        Triple("vitamin-a", "vitaminAUg", 1e6),
        Triple("vitamin-b1", "thiaminMg", 1e3),
        Triple("vitamin-b2", "riboflavinMg", 1e3),
        Triple("vitamin-pp", "niacinMg", 1e3),
        Triple("pantothenic-acid", "pantothenicAcidMg", 1e3),
        Triple("vitamin-b6", "vitaminB6Mg", 1e3),
        Triple("biotin", "biotinUg", 1e6),
        Triple("vitamin-b9", "folateUg", 1e6),
        Triple("folates", "folateUg", 1e6),
        Triple("vitamin-b12", "vitaminB12Ug", 1e6),
        Triple("vitamin-c", "vitaminCMg", 1e3),
        Triple("vitamin-d", "vitaminDUg", 1e6),
        Triple("vitamin-e", "vitaminEMg", 1e3),
        Triple("vitamin-k", "vitaminKUg", 1e6),
        Triple("caffeine", "caffeineMg", 1e3),
    )

    /** The product in an API response, or null if the response says it wasn't found. */
    fun parse(barcode: String, response: JsonObject): FoodProduct? {
        if ((response["status"] as? JsonPrimitive)?.intOrNull != 1) return null
        val p = response["product"] as? JsonObject ?: return null
        val n = p["nutriments"] as? JsonObject ?: JsonObject(emptyMap())
        fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
        fun num(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.content.toDoubleOrNull() }?.takeIf { it.isFinite() && it >= 0 }

        val per100 = LinkedHashMap<String, Double>()
        (num(n, "energy-kcal_100g") ?: num(n, "energy_100g")?.let { it / 4.184 })?.let { per100["kcal"] = round(it) }
        for ((off, key, factor) in NUTRIENTS) {
            if (key in per100) continue
            num(n, "${off}_100g")?.let { per100[key] = round(it * factor) }
        }
        // Many labels give salt rather than sodium (salt = sodium × 2.5).
        if ("sodiumMg" !in per100) num(n, "salt_100g")?.let { per100["sodiumMg"] = round(it / 2.5 * 1e3) }
        // A per-100 g value above 100 g of anything (or a nonsense energy) is a data error: drop it.
        per100.entries.removeAll { (k, v) -> (k.endsWith("G") && v > 100) || (k == "kcal" && v > 900) }

        val servingSize = str(p, "serving_size")?.take(100)
        val unit = when {
            str(p, "product_quantity_unit")?.lowercase() == "ml" -> "ml"
            servingSize?.lowercase()?.contains("ml") == true && servingSize.lowercase().contains(Regex("\\bg\\b")).not() -> "ml"
            else -> "g"
        }
        return FoodProduct(
            barcode = barcode,
            name = (str(p, "product_name") ?: str(p, "generic_name"))?.take(200),
            brand = str(p, "brands")?.split(',')?.first()?.trim()?.take(200),
            // Labels often carry the ℮ (estimated quantity) sign, which the database writes as a trailing "e".
            quantity = str(p, "quantity")?.replace(Regex("\\s*(℮|\\be)$"), "")?.take(60),
            servingSize = servingSize,
            servingAmount = num(p, "serving_quantity")?.takeIf { it > 0 && it < 10_000 },
            unit = unit,
            per100 = per100,
            nutriScore = str(p, "nutriscore_grade")?.lowercase()?.takeIf { it.length == 1 && it[0] in 'a'..'e' },
            novaGroup = (p["nova_group"] as? JsonPrimitive)?.let { it.intOrNull ?: it.content.toIntOrNull() }?.takeIf { it in 1..4 },
            allergens = (p["allergens_tags"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
                .map { it.substringAfter(':').replace('-', ' ') }.filter { it.isNotBlank() }.take(20),
            hasPhoto = photoUrl(response) != null,
        )
    }

    /** The front-of-pack image URL in a response, only if it's on the database's own image hosts. */
    fun photoUrl(response: JsonObject): String? {
        val p = response["product"] as? JsonObject ?: return null
        val url = (p["image_front_url"] as? JsonPrimitive)?.content ?: return null
        val host = Regex("^https://([^/:?#]+)/").find(url)?.groupValues?.get(1) ?: return null
        return url.takeIf { host == "openfoodfacts.org" || host.endsWith(".openfoodfacts.org") }
    }

    private fun round(v: Double) = (v * 1000).roundToLongOrZero() / 1000.0
}
