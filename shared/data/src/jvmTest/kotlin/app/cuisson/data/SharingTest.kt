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

    private fun markdown(recipes: List<Recipe>, language: String, readImage: (String) -> ByteArray?): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        libraryAsMarkdown(recipes, language, readImage, out::write)
        return out.toByteArray()
    }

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
    fun `a recipe called after another one's second picture keeps its own`() {
        val twice = recipe.copy(title = "Crêpes")
        val zip = StoredZip.read(markdown(listOf(twice, recipe.copy(title = "Crêpes 2", userImagePath = null)), "fr") { byteArrayOf(-1, -40, it.length.toByte()) })
        assertEquals(5, zip.keys.size, zip.keys.toString())
        assertEquals(5, zip.keys.map { it.lowercase() }.toSet().size)
    }

    @Test
    fun `text carries the recipe as it is being read`() {
        val text = recipeAsText(recipe, 2.0, MeasureSystem.METRIC, "fr")
        assertTrue("8 portions · 60 min" in text)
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

    @Test
    fun `the library as text files that anything can open`() {
        val jpeg = byteArrayOf(-1, -40, 1)
        val zip = markdown(
            listOf(recipe, recipe.copy(title = "pie & <MASH>", userImagePath = null), recipe.copy(title = "1/2 *: ?")),
            "fr",
        ) { path -> jpeg.takeIf { path == "mine.img" } }
        val files = mutableMapOf<String, ByteArray>()
        java.util.zip.ZipInputStream(zip.inputStream()).use { open ->
            generateSequence { open.nextEntry }.forEach { files[it.name] = open.readBytes() }
        }
        assertEquals(
            setOf("images/Pie & mash.jpg", "Pie & mash.md", "pie & MASH (2).md", "images/1 2.jpg", "1 2.md"),
            files.keys,
        )
        val text = files.getValue("Pie & mash.md").decodeToString()
        assertTrue(text.startsWith("# Pie & \\<mash>\n"), text)
        // The user's own copy keeps everything, and leaves amounts as they were written.
        (kept + listOf("![](<images/Pie & mash.jpg>)", "### Pastry\n\n- 2 cups flour", "## Préparation", "1. Bake at 350°F"))
            .forEach { assertTrue(it in text, "missing $it in $text") }
        assertTrue("# 1/2 \\*: ?" in files.getValue("1 2.md").decodeToString())
    }

    @Test
    fun `names with accents are marked so that every unzip reads them`() {
        val zip = markdown(listOf(recipe.copy(title = "Gâteau", userImagePath = null)), "fr") { null }
        val central = (0..zip.size - 4).first { at ->
            zip[at] == 'P'.code.toByte() && zip[at + 1] == 'K'.code.toByte() && zip[at + 2] == 1.toByte() && zip[at + 3] == 2.toByte()
        }
        assertEquals(3, zip[central + 5].toInt(), "made on Unix")
        assertEquals(0x08, zip[central + 9].toInt() and 0x08, "names in UTF-8")
        // 100644 in octal, without which unzip creates files nobody may open.
        assertEquals(0x81A4, (zip[central + 40].toInt() and 0xff) or ((zip[central + 41].toInt() and 0xff) shl 8))
    }
}
