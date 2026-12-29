// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.fake

import app.anvilfit.core.model.MealType

/** Generic, made-up foods for fake data. Values are rough per-serving figures, not brand data. */
internal object FakeFoods {
    data class Food(
        val name: String, val kcal: Double, val proteinG: Double, val carbsG: Double, val fatG: Double,
        val fiberG: Double, val sugarG: Double,
        val sodiumMg: Double = 300.0, val satFatShare: Double = 0.35, val caffeineMg: Double = 0.0,
        val calciumMg: Double = 60.0, val ironMg: Double = 1.2, val potassiumMg: Double = 250.0, val vitaminCMg: Double = 4.0,
    ) {
        /** Rough vitamins/minerals so the demo has something to show. */
        fun micros(): Map<String, Double> = buildMap {
            put("saturatedFatG", fatG * satFatShare)
            put("sodiumMg", sodiumMg)
            put("calciumMg", calciumMg)
            put("ironMg", ironMg)
            put("potassiumMg", potassiumMg)
            put("vitaminCMg", vitaminCMg)
            put("magnesiumMg", kcal * 0.12)
            put("vitaminDUg", if (name.contains("salmon", ignoreCase = true)) 11.0 else 0.2)
            if (caffeineMg > 0) put("caffeineMg", caffeineMg)
        }
    }

    val byMeal: Map<MealType, List<Food>> = mapOf(
        MealType.BREAKFAST to listOf(
            Food("Porridge with milk", 310.0, 12.0, 48.0, 8.0, 5.0, 14.0, calciumMg = 250.0, ironMg = 2.5),
            Food("Scrambled eggs on toast", 380.0, 21.0, 30.0, 19.0, 2.5, 3.0),
            Food("Greek yoghurt and berries", 220.0, 18.0, 22.0, 6.0, 3.0, 17.0, calciumMg = 200.0, vitaminCMg = 25.0),
            Food("Flat white", 120.0, 7.0, 10.0, 6.0, 0.0, 10.0, sodiumMg = 90.0, satFatShare = 0.6, caffeineMg = 130.0),
            Food("Banana", 105.0, 1.3, 27.0, 0.4, 3.1, 14.0, sodiumMg = 1.0, potassiumMg = 420.0, vitaminCMg = 10.0),
        ),
        MealType.LUNCH to listOf(
            Food("Chicken salad wrap", 450.0, 32.0, 42.0, 16.0, 5.0, 4.0),
            Food("Pumpkin soup", 180.0, 3.0, 24.0, 7.0, 5.0, 12.0),
            Food("Garlic naan", 340.0, 10.0, 58.0, 7.0, 3.0, 9.0, sodiumMg = 620.0),
            Food("Tuna sandwich", 410.0, 26.0, 40.0, 15.0, 4.0, 5.0),
            Food("Apple", 95.0, 0.5, 25.0, 0.3, 4.4, 19.0, sodiumMg = 2.0),
        ),
        MealType.DINNER to listOf(
            Food("Beef stir-fry with rice", 620.0, 38.0, 70.0, 18.0, 4.0, 9.0),
            Food("Salmon, potatoes and greens", 560.0, 36.0, 45.0, 24.0, 7.0, 4.0, potassiumMg = 1100.0, vitaminCMg = 40.0, ironMg = 2.0),
            Food("Spaghetti bolognese", 650.0, 33.0, 78.0, 20.0, 6.0, 12.0, sodiumMg = 900.0),
            Food("Vegetable curry", 480.0, 14.0, 60.0, 20.0, 10.0, 14.0),
            Food("Side salad", 90.0, 2.0, 7.0, 6.0, 3.0, 4.0),
        ),
        MealType.SNACK to listOf(
            Food("Protein bar", 210.0, 20.0, 22.0, 7.0, 3.0, 6.0),
            Food("Handful of almonds", 170.0, 6.0, 6.0, 15.0, 3.5, 1.2),
            Food("Cappuccino", 90.0, 5.5, 13.0, 2.0, 0.0, 7.5, sodiumMg = 95.0, satFatShare = 0.6, caffeineMg = 75.0),
            Food("Dark chocolate", 160.0, 2.0, 13.0, 11.0, 3.0, 7.0, sodiumMg = 10.0, satFatShare = 0.6, caffeineMg = 20.0),
        ),
    )
}
