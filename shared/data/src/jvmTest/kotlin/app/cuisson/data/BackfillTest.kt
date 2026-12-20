package app.cuisson.data

import app.cuisson.domain.RecipeId
import kotlin.test.Test
import kotlin.test.assertEquals

class BackfillTest {

    private val device = Device("d")
    private val queries = device.database.recipeQueries

    private fun seconds() = device.recipes.stepsFor(RecipeId("r1")).single().durationSeconds?.toLong()

    @Test
    fun `a library is read again only when the reading has changed`() {
        device.recipes.save(rec("r1", "Soup"))
        device.recipes.backfill()
        assertEquals(20L * 60, seconds())

        // Stands in for what an older reading left behind.
        queries.setStepDuration(7, "r1-s0")
        device.recipes.backfill()
        assertEquals(7L, seconds())

        device.database.settingsQueries.putSetting("read_with", "${READING - 1}")
        device.recipes.backfill()
        assertEquals(20L * 60, seconds())
    }

    @Test
    fun `what was never read is read at every launch`() {
        device.recipes.backfill()
        device.recipes.save(rec("r1", "Soup"))
        queries.setStepDuration(null, "r1-s0")
        device.recipes.backfill()
        assertEquals(20L * 60, seconds())
        assertEquals("2", device.recipes.ingredientsFor(RecipeId("r1")).first().quantity?.min?.toInt()?.toString())
    }
}
