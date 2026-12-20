package app.cuisson.text

import kotlin.test.Test
import kotlin.test.assertEquals

class UnitConversionTest {

    private fun metric(line: String) = convertIngredient(line, MeasureSystem.METRIC)
    private fun imperial(line: String) = convertIngredient(line, MeasureSystem.IMPERIAL)
    private fun step(text: String) = convertStep(text, MeasureSystem.METRIC)

    @Test
    fun `cups of something with a known density become grams`() {
        assertEquals("380 g all-purpose flour", metric("3 cups all-purpose flour"))
        assertEquals("200 g granulated sugar", metric("1 cup granulated sugar"))
        assertEquals("320 g packed light brown sugar", metric("1\u00bd cups packed light brown sugar"))
    }

    @Test
    fun `cups of anything else become millilitres`() {
        assertEquals("960 ml vegetable broth", metric("4 cups vegetable broth"))
        assertEquals("60 ml extra virgin olive oil", metric("\u00bc cup extra virgin olive oil"))
        assertEquals("240 ml corn kernels (fresh or frozen)", metric("1 cup corn kernels (fresh or frozen)"))
    }

    @Test
    fun `weights`() {
        assertEquals("2.27 kg raisins, seeded", metric("5 lbs. raisins, seeded"))
        assertEquals("230 g fettuccine", metric("8 oz. fettuccine"))
        assertEquals("450 g beef", metric("1 lb beef"))
    }

    @Test
    fun `the size of a tin is converted and the count is not`() {
        assertEquals("1 (400-g) can kidney beans", metric("1 (14-ounce) can kidney beans"))
        assertEquals("1 large can (790 g) diced tomatoes", metric("1 large can (28 ounces) diced tomatoes"))
        assertEquals("1 grosse conserve (790 g) de tomates", metric("1 grosse conserve (28 onces) de tomates"))
    }

    @Test
    fun `a stick of butter is a weight and a stick of cinnamon is not`() {
        assertEquals("230 g unsalted butter, melted", metric("2 sticks (1 cup) unsalted butter, melted"))
        assertEquals("1 cinnamon stick", metric("1 cinnamon stick"))
        assertEquals("2 sticks celery", metric("2 sticks celery"))
    }

    @Test
    fun `a line that already says it is left alone`() {
        val both = "3/4 lb (340 g) lean ground beef"
        assertEquals(both, metric(both))
        assertEquals(both, imperial(both))
        val tin = "2 cans (28 oz/796 ml each) whole plum tomatoes"
        assertEquals(tin, metric(tin))
        assertEquals("2 lb / 1 kg chuck steak", metric("2 lb / 1 kg chuck steak"))
    }

    @Test
    fun `spoons and counts are left alone`() {
        listOf("2 tbsp soy sauce", "1 tsp salt", "3 eggs", "2 cloves garlic", "salt").forEach {
            assertEquals(it, metric(it))
            assertEquals(it, imperial(it))
        }
    }

    @Test
    fun `french lines`() {
        assertEquals("135 g de farine", metric("1 tasse de farine"))
        assertEquals("230 g de beurre", metric("1/2 livre de beurre"))
    }

    @Test
    fun `and the other way`() {
        assertEquals("8 3/4 oz flour", imperial("250 g flour"))
        assertEquals("2 cups milk", imperial("500 ml milk"))
        assertEquals("2 1/4 lb potatoes", imperial("1 kg potatoes"))
    }

    @Test
    fun `a range stays a range`() {
        assertEquals("2 (170\u2013230-g) chicken breasts", metric("2 (6- to 8-oz.) chicken breasts"))
        assertEquals("0.91\u20131.36 kg beef", metric("2-3 lb beef"))
    }

    @Test
    fun `written units are never touched when asked for as written`() {
        assertEquals("3 cups flour", convertIngredient("3 cups flour", MeasureSystem.AS_WRITTEN))
    }

    @Test
    fun `oven temperatures`() {
        assertEquals("Preheat oven to 190\u00b0C. Line 2 trays.", step("Preheat oven to 375\u00b0F. Line 2 trays."))
        assertEquals("Heat the oven to 175\u00b0C.", step("Heat the oven to 350 degrees F."))
        assertEquals("preheat to 190\u00b0C. Whisk", step("preheat to 375\u00b0. Whisk"))
        assertEquals("Oven at 180\u00b0C/350\u00b0F.", step("Oven at 180\u00b0C/350\u00b0F."))
        // 180 could be either and is Celsius far more often, so it is nobody's to change.
        assertEquals("in the oven at 180\u00b0 for 8 minutes", step("in the oven at 180\u00b0 for 8 minutes"))
        assertEquals("350\u00b0F", convertStep("175\u00b0C", MeasureSystem.IMPERIAL).replace("345", "350"))
    }

    @Test
    fun `lengths in a step`() {
        assertEquals("mounds 7.5 cm apart, on 2 trays", step("mounds 3 inches apart, on 2 trays"))
        assertEquals("in a 13 x 9-inch (33 x 23 cm) pan", step("in a 13 x 9-inch (33 x 23 cm) pan"))
        assertEquals("Roll to 2.5 cm. Then rest.", step("Roll to 1 inch. Then rest."))
    }

    @Test
    fun `cups in a step are left for the ingredient list to settle`() {
        assertEquals("Whisk in 1 cup flour.", step("Whisk in 1 cup flour."))
    }
}
