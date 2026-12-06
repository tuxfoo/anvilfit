// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.food

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FoodLookupTest {
    @Test
    fun `barcodes are checked and written one way`() {
        assertEquals("4006381333931", Barcodes.normalize("4006381333931"), "EAN-13")
        assertEquals("4006381333931", Barcodes.normalize("400 6381 33393-1"), "spaces and dashes are ignored")
        assertNull(Barcodes.normalize("4006381333932"), "wrong check digit")
        assertEquals("0036000291452", Barcodes.normalize("036000291452"), "UPC-A becomes EAN-13")
        assertEquals("96385074", Barcodes.normalize("96385074"), "EAN-8")
        assertEquals("04252614", Barcodes.normalize("04252614"), "UPC-E")
        assertNull(Barcodes.normalize("12345"))
        assertNull(Barcodes.normalize("40063813339x1"))
        assertNull(Barcodes.normalize(""))
    }

    private val response = Json.parseToJsonElement(
        """
        {"status":1,"code":"4006381333931","product":{
          "product_name":"Fake hazelnut spread","brands":"Fake Brand, Other Brand","quantity":"400 g e",
          "serving_size":"15 g","serving_quantity":15,"product_quantity_unit":"g",
          "nutriscore_grade":"E","nova_group":4,"allergens_tags":["en:nuts","en:milk"],
          "image_front_url":"https://images.openfoodfacts.org/images/products/400/638/133/3931/front_en.3.400.jpg",
          "nutriments":{"energy-kcal_100g":539,"proteins_100g":6.3,"carbohydrates_100g":57.5,"fat_100g":30.9,
            "sugars_100g":56.3,"saturated-fat_100g":10.6,"salt_100g":0.1075,"calcium_100g":0.12,"vitamin-d_100g":0.0000025,
            "fiber_100g":"3.4","bogus_100g":5}}}
        """,
    ) as JsonObject

    @Test
    fun `a product is read into the nutrient catalog's keys and units`() {
        val p = OpenFoodFacts.parse("4006381333931", response)!!
        assertEquals("Fake hazelnut spread", p.name)
        assertEquals("Fake Brand", p.brand, "the first brand")
        assertEquals("400 g", p.quantity, "the ℮ sign is dropped")
        assertEquals("15 g", p.servingSize)
        assertEquals(15.0, p.servingAmount)
        assertEquals("g", p.unit)
        assertEquals(539.0, p.per100["kcal"])
        assertEquals(6.3, p.per100["proteinG"])
        assertEquals(43.0, p.per100["sodiumMg"], "from salt: 0.1075 g ÷ 2.5 = 43 mg")
        assertEquals(120.0, p.per100["calciumMg"], "grams to mg")
        assertEquals(2.5, p.per100["vitaminDUg"], "grams to µg")
        assertEquals(3.4, p.per100["fiberG"], "numbers sent as text are read too")
        assertFalse("bogus" in p.per100.keys.joinToString())
        assertEquals("e", p.nutriScore)
        assertEquals(4, p.novaGroup)
        assertEquals(listOf("nuts", "milk"), p.allergens)
        assertTrue(p.hasPhoto)
    }

    @Test
    fun `a product becomes a food entry for a serving or any amount`() {
        val p = OpenFoodFacts.parse("4006381333931", response)!!
        val serving = p.entryFor(15.0, app.anvilfit.core.model.MealType.SNACK)
        assertEquals(81.0, serving.kcal, "539 kcal per 100 g × 0.15")
        assertEquals(0.95, serving.proteinG)
        assertEquals(8.63, serving.carbsG)
        assertEquals(18.0, serving.calciumMg)
        assertEquals("15 g", serving.servingSize, "the label's own wording for one serving")
        assertEquals("4006381333931", serving.barcode)
        assertEquals("Fake Brand", serving.brand)
        assertEquals(app.anvilfit.core.model.MealType.SNACK, serving.mealType)
        val two = p.entryFor(100.0, servings = 2.0)
        assertEquals(1078.0, two.kcal)
        assertEquals("100 g", two.servingSize)
        assertEquals(2.0, two.servings)
        assertEquals(null, app.anvilfit.core.sync.Payloads.validate(app.anvilfit.core.sync.RecordKinds.NUTRITION,
            app.anvilfit.core.sync.Payloads.encode(app.anvilfit.core.sync.Payloads.Nutrition.serializer(), serving)), "it passes the server's checks")
    }

    @Test
    fun `energy in kJ is converted, impossible values dropped, and not-found is null`() {
        val r = Json.parseToJsonElement("""{"status":1,"product":{"nutriments":{"energy_100g":418.4,"fat_100g":250}}}""") as JsonObject
        val p = OpenFoodFacts.parse("96385074", r)!!
        assertEquals(100.0, p.per100["kcal"])
        assertNull(p.per100["fatG"], "more than 100 g per 100 g is a data error")
        assertFalse(p.hasPhoto)
        assertNull(OpenFoodFacts.parse("96385074", Json.parseToJsonElement("""{"status":0,"status_verbose":"product not found"}""") as JsonObject))
    }

    @Test
    fun `photos are only taken from the database's own image hosts`() {
        fun withImage(url: String) = Json.parseToJsonElement("""{"status":1,"product":{"image_front_url":"$url"}}""") as JsonObject
        assertEquals("https://images.openfoodfacts.org/x.jpg", OpenFoodFacts.photoUrl(withImage("https://images.openfoodfacts.org/x.jpg")))
        assertNull(OpenFoodFacts.photoUrl(withImage("https://evil.example/x.jpg")))
        assertNull(OpenFoodFacts.photoUrl(withImage("https://openfoodfacts.org.evil.example/x.jpg")))
        assertNull(OpenFoodFacts.photoUrl(withImage("http://images.openfoodfacts.org/x.jpg")), "https only")
        assertNull(OpenFoodFacts.photoUrl(withImage("https://user@169.254.169.254/x.jpg")))
    }
}
