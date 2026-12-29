// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class NutrientGroup(val label: String) {
    MACROS("Macros"), FATS("Fats"), MINERALS("Minerals"), VITAMINS("Vitamins"), OTHER("Other"),
}

/**
 * One nutrient a food entry can carry. [key] is the field name in the nutrition payload (unit
 * suffix included), [hcField] the matching Health Connect NutritionRecord property (null when HC has
 * no such field and it's entered in AnvilFit only).
 */
@Serializable
data class Nutrient(
    val key: String,
    val label: String,
    val unit: String,
    val group: NutrientGroup,
    val hcField: String?,
)

/** Every nutrient AnvilFit knows, in display order. Energy (kcal) is separate and always present. */
object NutrientCatalog {
    val all: List<Nutrient> = listOf(
        Nutrient("proteinG", "Protein", "g", NutrientGroup.MACROS, "protein"),
        Nutrient("carbsG", "Carbohydrates", "g", NutrientGroup.MACROS, "totalCarbohydrate"),
        Nutrient("fatG", "Fat", "g", NutrientGroup.MACROS, "totalFat"),
        Nutrient("fiberG", "Dietary fibre", "g", NutrientGroup.MACROS, "dietaryFiber"),
        Nutrient("sugarG", "Sugars", "g", NutrientGroup.MACROS, "sugar"),
        Nutrient("saturatedFatG", "Saturated fat", "g", NutrientGroup.FATS, "saturatedFat"),
        Nutrient("transFatG", "Trans fat", "g", NutrientGroup.FATS, "transFat"),
        Nutrient("monounsaturatedFatG", "Monounsaturated fat", "g", NutrientGroup.FATS, "monounsaturatedFat"),
        Nutrient("polyunsaturatedFatG", "Polyunsaturated fat", "g", NutrientGroup.FATS, "polyunsaturatedFat"),
        Nutrient("unsaturatedFatG", "Unsaturated fat", "g", NutrientGroup.FATS, "unsaturatedFat"),
        Nutrient("cholesterolMg", "Cholesterol", "mg", NutrientGroup.FATS, "cholesterol"),
        Nutrient("energyFromFatKcal", "Energy from fat", "kcal", NutrientGroup.FATS, "energyFromFat"),
        Nutrient("sodiumMg", "Sodium", "mg", NutrientGroup.MINERALS, "sodium"),
        Nutrient("potassiumMg", "Potassium", "mg", NutrientGroup.MINERALS, "potassium"),
        Nutrient("calciumMg", "Calcium", "mg", NutrientGroup.MINERALS, "calcium"),
        Nutrient("ironMg", "Iron", "mg", NutrientGroup.MINERALS, "iron"),
        Nutrient("magnesiumMg", "Magnesium", "mg", NutrientGroup.MINERALS, "magnesium"),
        Nutrient("phosphorusMg", "Phosphorus", "mg", NutrientGroup.MINERALS, "phosphorus"),
        Nutrient("zincMg", "Zinc", "mg", NutrientGroup.MINERALS, "zinc"),
        Nutrient("copperMg", "Copper", "mg", NutrientGroup.MINERALS, "copper"),
        Nutrient("manganeseMg", "Manganese", "mg", NutrientGroup.MINERALS, "manganese"),
        Nutrient("seleniumUg", "Selenium", "µg", NutrientGroup.MINERALS, "selenium"),
        Nutrient("chromiumUg", "Chromium", "µg", NutrientGroup.MINERALS, "chromium"),
        Nutrient("molybdenumUg", "Molybdenum", "µg", NutrientGroup.MINERALS, "molybdenum"),
        Nutrient("iodineUg", "Iodine", "µg", NutrientGroup.MINERALS, "iodine"),
        Nutrient("chlorideMg", "Chloride", "mg", NutrientGroup.MINERALS, "chloride"),
        Nutrient("vitaminAUg", "Vitamin A", "µg", NutrientGroup.VITAMINS, "vitaminA"),
        Nutrient("thiaminMg", "Thiamin (B1)", "mg", NutrientGroup.VITAMINS, "thiamin"),
        Nutrient("riboflavinMg", "Riboflavin (B2)", "mg", NutrientGroup.VITAMINS, "riboflavin"),
        Nutrient("niacinMg", "Niacin (B3)", "mg", NutrientGroup.VITAMINS, "niacin"),
        Nutrient("pantothenicAcidMg", "Pantothenic acid (B5)", "mg", NutrientGroup.VITAMINS, "pantothenicAcid"),
        Nutrient("vitaminB6Mg", "Vitamin B6", "mg", NutrientGroup.VITAMINS, "vitaminB6"),
        Nutrient("biotinUg", "Biotin (B7)", "µg", NutrientGroup.VITAMINS, "biotin"),
        Nutrient("folateUg", "Folate (B9)", "µg", NutrientGroup.VITAMINS, "folate"),
        Nutrient("folicAcidUg", "Folic acid", "µg", NutrientGroup.VITAMINS, "folicAcid"),
        Nutrient("vitaminB12Ug", "Vitamin B12", "µg", NutrientGroup.VITAMINS, "vitaminB12"),
        Nutrient("vitaminCMg", "Vitamin C", "mg", NutrientGroup.VITAMINS, "vitaminC"),
        Nutrient("vitaminDUg", "Vitamin D", "µg", NutrientGroup.VITAMINS, "vitaminD"),
        Nutrient("vitaminEMg", "Vitamin E", "mg", NutrientGroup.VITAMINS, "vitaminE"),
        Nutrient("vitaminKUg", "Vitamin K", "µg", NutrientGroup.VITAMINS, "vitaminK"),
        Nutrient("caffeineMg", "Caffeine", "mg", NutrientGroup.OTHER, "caffeine"),
        Nutrient("alcoholG", "Alcohol", "g", NutrientGroup.OTHER, null),
        Nutrient("waterMl", "Water content", "ml", NutrientGroup.OTHER, null),
    )

    val byKey: Map<String, Nutrient> = all.associateBy { it.key }

    /** Shown on every food row and in day totals. */
    val main: List<String> = listOf("proteinG", "carbsG", "fatG", "fiberG", "sugarG")
}
