package app.cuisson.data

import app.cuisson.data.db.CuissonDatabase
import app.cuisson.domain.*
import app.cuisson.text.MeasureSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class SharingTest {

    private val recipe = Recipe(
        id = RecipeId("r"),
        title = "Pie & <mash>",
        rawTitle = null,
        source = Source(SourceKind.WEB, "https://example.com/pie", "Example"),
        servings = Servings(4.0),
        timings = Timings(totalMinutes = 60),
        ingredients = listOf(
            IngredientLine("i0", 0, "2 cups flour", groupLabel = "Pastry"),
            IngredientLine("i1", 1, "2 onions", groupLabel = "Filling"),
        ),
        steps = listOf(Step("s0", 0, "Bake at 350°F for 1 hour.")),
        notes = "private thought",
        sourceNotes = listOf(SourceNote("1", "publisher words")),
        imagePath = "publisher.img",
        chapterId = null,
        language = "en",
        extraction = Extraction(ExtractionTier.STRUCTURED, 1f, false),
        createdAt = Instant.fromEpochMilliseconds(1),
        updatedAt = Instant.fromEpochMilliseconds(1),
        tags = listOf("secret tag"),
        userImagePath = "mine.img",
    )

    private val kept = listOf("private thought", "publisher words", "secret tag")

    @Test
    fun `text carries the recipe as it is being read`() {
        val text = recipeAsText(recipe, 2.0, MeasureSystem.METRIC, "fr")
        assertTrue("8 personnes · 60 min" in text)
        assertTrue("- 510 g flour" in text, text)
        assertTrue("- 4 onions" in text)
        assertTrue("1. Bake at 175°C for 1 hour." in text, text)
        assertTrue(text.endsWith("https://example.com/pie"))
        kept.forEach { assertFalse(it in text, "shared $it") }
    }

    @Test
    fun `a page is escaped and keeps the same things back`() {
        val page = recipeAsPage(recipe)
        assertTrue("<h1>Pie &amp; &lt;mash&gt;</h1>" in page)
        assertFalse("<img" in page)
        kept.forEach { assertFalse(it in page, "printed $it") }
    }

    @Test
    fun `one recipe goes to another phone without what is not ours to send`() {
        val here = CuissonDatabase(DatabaseDriverFactory().create())
        val repo = RecipeRepository(here).also { it.ensureUnfiled() }
        repo.save(recipe)
        repo.logCook(recipe.id, 5, "c")
        repo.replace(repo.find(recipe.id)!!.copy(title = "Pie"))
        val zip = LibraryExport(here, repo).exportOne(recipe.id, "t", 1) { byteArrayOf(if (it == "mine.img") 2 else 9) }!!

        val there = CuissonDatabase(DatabaseDriverFactory().create())
        val other = RecipeRepository(there).also { it.ensureUnfiled() }
        val images = mutableListOf<Byte>()
        val report = LibraryExport(there, other).restore(zip, { null }) { name, bytes -> images += bytes.single(); name }
        assertEquals(1, report.added)
        assertEquals(listOf(recipe.id), report.recipes)
        val got = other.find(recipe.id)!!
        assertEquals("Pie", got.title)
        assertEquals(listOf<Byte>(2), images)
        assertEquals(null, got.imagePath)
        assertEquals(null, got.notes)
        assertTrue(got.sourceNotes.isEmpty() && got.tags.isEmpty())
        assertEquals("unfiled-ch", got.chapterId)
        assertEquals(1, other.timeline(recipe.id).size)
    }
}
