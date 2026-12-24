package app.cuisson.data

import app.cuisson.data.db.CuissonDatabase
import app.cuisson.domain.Extraction
import app.cuisson.domain.ExtractionTier
import app.cuisson.domain.IngredientLine
import app.cuisson.domain.PagePhoto
import app.cuisson.domain.Recipe
import app.cuisson.domain.RecipeId
import app.cuisson.domain.Servings
import app.cuisson.domain.Source
import app.cuisson.domain.SourceKind
import app.cuisson.domain.SourceNote
import app.cuisson.domain.Step
import app.cuisson.domain.Timings
import app.cuisson.text.Aisle
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Phase 5's exit condition, as tests: wipe the app, restore from an Export File, lose nothing.
 * And the rule that makes restoring safe to do on a phone that already has recipes on it:
 * nothing is ever overwritten without the other version being kept.
 */
class ExportFileTest {

    private class Images {
        val files = mutableMapOf<String, ByteArray>()
        fun read(path: String): ByteArray? = files[path]
        fun write(id: String, bytes: ByteArray): String = "images/$id.img".also { files[it] = bytes }
    }

    private class Library {
        val database = CuissonDatabase(DatabaseDriverFactory().create())
        val recipes = RecipeRepository(database).also { it.ensureUnfiled() }
        val shopping = ShoppingRepository(database, recipes)
        val exports = LibraryExport(database, recipes)
        val images = Images()
    }

    private fun recipe(
        id: String,
        title: String,
        updatedAt: Long = 1,
        imagePath: String? = null,
    ) = Recipe(
        id = RecipeId(id),
        title = title,
        rawTitle = "$title, The Best Recipe",
        source = Source(SourceKind.WEB, url = "https://example.com/$id", name = "Example"),
        servings = Servings(4.0),
        timings = Timings(totalMinutes = 90),
        ingredients = listOf(
            IngredientLine(id = "$id-i0", position = 0, rawText = "2 onions", amendment = "3 onions", groupLabel = "Paste"),
            IngredientLine(id = "$id-i1", position = 1, rawText = "300 g beef"),
        ),
        steps = listOf(
            Step(id = "$id-s0", position = 0, sourceText = "Simmer for 20 minutes.", amendment = "Simmer for 25 minutes."),
        ),
        notes = "Better the next day.",
        sourceNotes = listOf(SourceNote("1a", "Use dried chillies.")),
        imagePath = imagePath,
        chapterId = null,
        language = "en",
        extraction = Extraction(ExtractionTier.STRUCTURED, 1f, false),
        createdAt = Instant.fromEpochMilliseconds(1),
        updatedAt = Instant.fromEpochMilliseconds(updatedAt),
    )

    @Test
    fun `printed pages survive a restore, and stay behind when one recipe is sent`() {
        val phone = Library()
        val pages = List(3) { PagePhoto(it, phone.images.write(pagePhotoName("r", it), byteArrayOf(9, it.toByte()))) }
        phone.recipes.save(recipe("r", "Gratin").copy(pagePhotos = pages))
        val whole = phone.exports.export("1", 5, phone.images::read)

        val fresh = Library()
        fresh.exports.restore(whole, fresh.images::read, fresh.images::write)
        val back = fresh.recipes.find(RecipeId("r"))!!
        assertEquals(listOf(0, 1, 2), back.pagePhotos.map { it.position })
        back.pagePhotos.forEach { assertContentEquals(byteArrayOf(9, it.position.toByte()), fresh.images.read(it.path)) }

        // Restored over a recipe changed since: both versions have the pages.
        fresh.recipes.replace(back.copy(title = "Gratin dauphinois", updatedAt = Instant.fromEpochMilliseconds(9)))
        fresh.exports.restore(whole, fresh.images::read, fresh.images::write)
        assertEquals(listOf(3, 3), fresh.recipes.all().map { it.pagePhotos.size })
        assertEquals(6, fresh.recipes.all().flatMap { r -> r.pagePhotos.map { it.path } }.toSet().size)

        // A page that never reached a phone is put back beside the others, under its own number.
        val partly = Library()
        partly.recipes.save(phone.recipes.find(RecipeId("r"))!!.copy(pagePhotos = listOf(PagePhoto(1, "here"))))
        partly.exports.restore(whole, partly.images::read, partly.images::write)
        assertEquals(listOf(0, 1, 2), partly.recipes.pagesOf(RecipeId("r")).map { it.position })
        assertEquals("here", partly.recipes.pagesOf(RecipeId("r"))[1].path)
        phone.recipes.save(recipe("lone", "Lone").copy(pagePhotos = listOf(PagePhoto(1, pages[1].path))))
        val third = Library()
        third.exports.restore(phone.exports.export("1", 5, phone.images::read), third.images::read, third.images::write)
        assertEquals(listOf(1), third.recipes.pagesOf(RecipeId("lone")).map { it.position })

        val sent = phone.exports.exportOne(RecipeId("r"), "1", 5, phone.images::read)!!
        assertTrue(StoredZip.read(sent).keys.none { it.startsWith("media/") })
    }

    @Test
    fun `a newer version with one page of two does not take the other away`() {
        val one = Library(); val two = Library()
        val pages = List(2) { PagePhoto(it, one.images.write(pagePhotoName("r", it), byteArrayOf(9, it.toByte()))) }
        one.recipes.save(recipe("r", "Gratin").copy(pagePhotos = pages))
        two.recipes.save(recipe("r", "Gratin dauphinois").copy(
            updatedAt = Instant.fromEpochMilliseconds(9_000_000_000_000), pagePhotos = listOf(PagePhoto(0, two.images.write("r-page0", byteArrayOf(9, 0)))),
        ))
        one.exports.restore(two.exports.export("1", 5, two.images::read), one.images::read, one.images::write)
        assertEquals("Gratin dauphinois", one.recipes.find(RecipeId("r"))!!.title)
        assertEquals(listOf(0, 1), one.recipes.pagesOf(RecipeId("r")).map { it.position })
    }

    @Test
    fun `a picture that goes during an export is taken from elsewhere, or the export says it failed`() {
        val phone = Library()
        phone.recipes.save(recipe("a", "A").copy(imagePath = phone.images.write("a", byteArrayOf(1, 2, 3))))
        phone.recipes.save(recipe("b", "B").copy(imagePath = phone.images.write("b", byteArrayOf(1, 2, 3))))
        val gone = phone.recipes.find(RecipeId("b"))!!.imagePath!!
        var reads = 0
        val zip = phone.exports.export("1", 5) { path -> if (path == gone && ++reads > 1) null else phone.images.read(path) }
        val fresh = Library()
        fresh.exports.restore(zip, fresh.images::read, fresh.images::write)
        fresh.recipes.all().forEach { assertContentEquals(byteArrayOf(1, 2, 3), fresh.images.read(it.imagePath!!)) }
        var all = 0
        assertFailsWith<IllegalStateException> { phone.exports.export("1", 5) { path -> if (++all > 2) null else phone.images.read(path) } }
    }

    @Test
    fun `restoring reads a large file in pieces`() {
        val phone = Library()
        repeat(30) { n -> phone.recipes.save(recipe("r$n", "Recipe $n").copy(imagePath = phone.images.write("r$n", ByteArray(60_000) { b -> (b * (n + 1)).toByte() }))) }
        val zip = phone.exports.export("1", 5, phone.images::read)
        var largest = 0
        val file = object : FileBytes {
            override val size = zip.size.toLong()
            override fun read(from: Long, length: Int) = zip.copyOfRange(from.toInt(), from.toInt() + length).also { largest = maxOf(largest, length) }
        }
        val fresh = Library()
        assertTrue(fresh.exports.isExport(file))
        fresh.exports.restore(file, fresh.images::read, fresh.images::write)
        assertEquals(30, fresh.recipes.all().size)
        assertTrue(largest < 200_000, "$largest at once of ${zip.size}")
    }

    @Test
    fun `an export never holds more than one picture`() {
        val phone = Library()
        repeat(40) { n ->
            phone.recipes.save(recipe("r$n", "Recipe $n").copy(pagePhotos = List(2) { PagePhoto(it, phone.images.write("r$n-$it", ByteArray(50_000) { b -> (b * (n * 2 + it + 1)).toByte() })) }))
        }
        var largest = 0
        var total = 0L
        phone.exports.exportTo("1", 5, phone.images::read) { largest = maxOf(largest, it.size); total += it.size }
        assertTrue(total > 4_000_000, "$total")
        assertTrue(largest < 200_000, "$largest at once")
    }

    @Test
    fun `sha256 agrees with the platform at every length the padding cares about`() {
        listOf(0, 1, 3, 55, 56, 57, 63, 64, 65, 119, 120, 1000).forEach { length ->
            val bytes = ByteArray(length) { (it * 31 + 7).toByte() }
            val expected = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
            assertEquals(expected, Sha256.hex(bytes), "length $length")
        }
    }

    @Test
    fun `crc32 agrees with the platform`() {
        val bytes = "The data belongs to the person who saved it.".encodeToByteArray()
        val platform = CRC32().apply { update(bytes) }.value.toInt()
        assertEquals(platform, Crc32.of(bytes))
    }

    /** An Export File that only Cuisson can open would not be much of a promise. */
    @Test
    fun `an Export File is an ordinary zip that any unzip tool opens`() {
        val entries = listOf("manifest.json" to "{}".encodeToByteArray(), "media/abc" to ByteArray(300) { it.toByte() })
        val zip = StoredZip.write(entries)

        val seen = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(zip)).use { zip ->
            generateSequence { zip.nextEntry }.forEach { seen[it.name] = zip.readBytes() }
        }
        assertEquals(entries.map { it.first }.toSet(), seen.keys)
        entries.forEach { (name, bytes) -> assertContentEquals(bytes, seen[name]) }
        assertEquals(seen.keys, StoredZip.read(zip).keys)
    }

    @Test
    fun `wiping the phone and restoring loses nothing`() {
        val before = Library()
        before.images.files["images/rendang.img"] = byteArrayOf(1, 2, 3, 4)
        before.recipes.save(recipe("rendang", "Beef Rendang", imagePath = "images/rendang.img"))
        before.recipes.createCookbook("b", "Weeknights", now = 1)
        before.recipes.addChapter("b-soups", "b", "Soups")
        before.recipes.fileRecipe(RecipeId("rendang"), "b-soups", now = 1)
        before.recipes.logCook(RecipeId("rendang"), at = 5, entryId = "c1")
        before.shopping.createList("week", "This week", now = 1)
        before.shopping.addRecipe("week", RecipeId("rendang"), 8.0, now = 2)
        before.shopping.addOwnLine("week", "o1", "1 lemon", now = 3)
        val onions = before.shopping.view("week", "en")!!.groups.flatMap { it.items }.single { it.name == "Onion" }
        before.shopping.setAmount("week", onions, "a big bag")
        before.database.shoppingQueries.upsertAlias("yuzu kosho", "chilli-flakes", 1)
        before.database.shoppingQueries.upsertAisle("lemon", Aisle.OTHER.name)
        // The recipe was filed after saving, so compare against what is actually stored.
        val original = before.recipes.find(RecipeId("rendang"))!!

        val zip = before.exports.export("0.1.0", now = 10, readImage = before.images::read)

        val after = Library()
        val report = after.exports.restore(zip, after.images::read, after.images::write)
        assertEquals(1, report.added)

        val restored = after.recipes.find(RecipeId("rendang"))
        assertNotNull(restored)
        assertEquals(original.title, restored.title)
        assertEquals(original.rawTitle, restored.rawTitle)
        assertEquals(original.notes, restored.notes)
        assertEquals(original.servings, restored.servings)
        assertEquals(original.sourceNotes, restored.sourceNotes)
        assertEquals(listOf("3 onions", "300 g beef"), restored.ingredients.map { it.text })
        assertEquals("2 onions", restored.ingredients.first().rawText, "the publisher's line survived")
        assertEquals("Paste", restored.ingredients.first().groupLabel)
        assertEquals("Simmer for 25 minutes.", restored.steps.single().text)
        assertEquals(1500, restored.steps.single().durationSeconds, "timers are rebuilt, not lost")
        assertEquals("b-soups", restored.chapterId)
        assertContentEquals(byteArrayOf(1, 2, 3, 4), after.images.read(restored.imagePath!!))
        assertEquals(1, after.recipes.cookCount(RecipeId("rendang")))
        assertTrue(after.recipes.chaptersOf("b").any { it.name == "Soups" })

        val list = after.shopping.view("week", "en")!!
        assertEquals(8.0, list.recipes.single().servings)
        assertEquals(listOf("1 lemon"), list.own.map { it.text })
        val items = list.groups.flatMap { it.items }
        assertEquals("a big bag", items.single { it.name == "Onion" }.amount)
        assertEquals(Aisle.OTHER, items.single { it.name == "Lemon" }.aisle)
        assertEquals(1, after.database.shoppingQueries.selectAliases().executeAsList().size)
    }

    @Test
    fun `a newer recipe in the Export File wins and the phone's version is kept as a copy`() {
        val source = Library()
        source.recipes.save(recipe("r", "Newer", updatedAt = 5))
        val zip = source.exports.export("0.1.0", now = 10, readImage = source.images::read)

        val phone = Library()
        phone.recipes.save(recipe("r", "Older", updatedAt = 1))
        val report = phone.exports.restore(zip, phone.images::read, phone.images::write)

        assertEquals("Newer", phone.recipes.find(RecipeId("r"))!!.title)
        assertEquals(setOf("Newer", "Older (copy)"), phone.recipes.all().map { it.title }.toSet())
        assertEquals(1, report.updated)
        assertEquals(1, report.keptAsCopies)
    }

    @Test
    fun `an older recipe in the Export File is kept as a copy beside the phone's newer one`() {
        val source = Library()
        source.recipes.save(recipe("r", "Older", updatedAt = 1))
        val zip = source.exports.export("0.1.0", now = 10, readImage = source.images::read)

        val phone = Library()
        phone.recipes.save(recipe("r", "Newer", updatedAt = 5))
        phone.exports.restore(zip, phone.images::read, phone.images::write)

        assertEquals("Newer", phone.recipes.find(RecipeId("r"))!!.title)
        assertEquals(setOf("Newer", "Older (copy)"), phone.recipes.all().map { it.title }.toSet())
    }

    @Test
    fun `restoring the same Export File twice changes nothing the second time`() {
        val source = Library()
        source.recipes.save(recipe("r", "Rendang"))
        val zip = source.exports.export("0.1.0", now = 10, readImage = source.images::read)

        val phone = Library()
        phone.exports.restore(zip, phone.images::read, phone.images::write)
        val second = phone.exports.restore(zip, phone.images::read, phone.images::write)

        assertEquals(0, second.added)
        assertEquals(1, second.unchanged)
        assertEquals(1, phone.recipes.count())
    }

    @Test
    fun `an Export File from a newer version of the format is refused rather than half read`() {
        val manifest = """{"format":"cuisson","formatVersion":99,"appVersion":"9","exportedAt":1,
            "recipes":0,"images":0,"cookbooks":0,"shoppingLists":0}"""
        val zip = StoredZip.write(listOf("manifest.json" to manifest.encodeToByteArray()))
        val phone = Library()
        val error = assertFailsWith<ExportException> {
            phone.exports.restore(zip, phone.images::read, phone.images::write)
        }
        assertEquals(ExportProblem.NEWER, error.problem)
    }

    @Test
    fun `something that is not an Export File is refused`() {
        val phone = Library()
        assertFailsWith<ExportException> {
            phone.exports.restore("not a zip at all".encodeToByteArray(), phone.images::read, phone.images::write)
        }
        assertEquals(0, phone.recipes.count())
    }

    @Test
    fun `a damaged Export File is refused`() {
        val source = Library()
        source.recipes.save(recipe("r", "Rendang"))
        val zip = source.exports.export("0.1.0", now = 10, readImage = source.images::read)
        // Flip a byte inside the stored JSON.
        val damaged = zip.copyOf().also { it[200] = (it[200] + 1).toByte() }
        val phone = Library()
        assertFailsWith<ExportException> {
            phone.exports.restore(damaged, phone.images::read, phone.images::write)
        }
        assertEquals(0, phone.recipes.count())
    }
}
