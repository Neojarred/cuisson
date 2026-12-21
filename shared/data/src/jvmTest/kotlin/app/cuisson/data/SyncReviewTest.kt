package app.cuisson.data

import app.cuisson.domain.Extraction
import app.cuisson.domain.ExtractionTier
import app.cuisson.domain.IngredientLine
import app.cuisson.domain.Recipe
import app.cuisson.domain.RecipeId
import app.cuisson.domain.Servings
import app.cuisson.domain.Source
import app.cuisson.domain.SourceKind
import app.cuisson.domain.Step
import app.cuisson.domain.Timings
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

internal fun rec(id: String, title: String, at: Long = 1, image: String? = null, ch: String = "unfiled-ch") = Recipe(
    id = RecipeId(id), title = title, rawTitle = "$title as published",
    source = Source(SourceKind.WEB, url = "https://example.com/$id", name = "Example"),
    servings = Servings(4.0), timings = Timings(totalMinutes = 90),
    ingredients = listOf(IngredientLine(id = "$id-i0", position = 0, rawText = "2 onions"), IngredientLine(id = "$id-i1", position = 1, rawText = "300 g beef")),
    steps = listOf(Step(id = "$id-s0", position = 0, sourceText = "Simmer for 20 minutes.")),
    notes = null, sourceNotes = emptyList(), imagePath = image, chapterId = ch,
    extraction = Extraction(ExtractionTier.STRUCTURED, 1f, needsReview = false), language = "en",
    createdAt = Instant.fromEpochMilliseconds(1), updatedAt = Instant.fromEpochMilliseconds(at),
)

/** One test for every way a review found to lose something or to say the wrong thing. */
class SyncReviewTest {
    private val folder = FakeFolder()
    private val a = Device("a").joins(folder)
    private val b = Device("b").joins(folder)
    private val r1 = RecipeId("r1")
    private fun Device.edits(id: String, at: Long, change: (Recipe) -> Recipe) =
        recipes.replace(change(recipes.find(RecipeId(id))!!).copy(updatedAt = Instant.fromEpochMilliseconds(at)))
    private fun settle(vararg d: Device, f: FakeFolder = folder) {
        repeat(12) { val r = d.map { it.syncs(f) }; if (r.all { it.received == 0 && it.sent == 0 && !it.incomplete }) return }
        error("never settled")
    }
    private fun Device.holds(list: String) = shopping.view(list, "en")?.let { v -> v.recipes.map { it.title } + v.own.map { it.text } }

    @Test
    fun `a photo of a recipe saves it from somebody else's deletion`() {
        a.recipes.save(rec("r1", "Soup")); settle(a, b)
        b.pictures["mine"] = byteArrayOf(5); b.recipes.setUserImage(r1, "mine", 9)
        a.recipes.delete(r1); settle(a, b)
        assertContentEquals(byteArrayOf(5), a.pictures[a.recipes.find(r1)!!.userImagePath])
        assertSameKeys()
    }

    @Test
    fun `a picture too large for the server is not waited for elsewhere`() {
        a.pictures["big"] = ByteArray(2_000); a.recipes.save(rec("r1", "Soup", image = "big"))
        folder.largest = 1_500; folder.largestApplies = { "/pictures/" in it }
        assertEquals(1, a.syncs(folder).tooLarge)
        assertEquals(false, b.syncs(folder).incomplete)
        assertEquals(listOf("Soup"), b.titles())
    }

    @Test
    fun `a library arriving in parts arrives whole`() {
        repeat(9) { a.recipes.save(rec("p$it", "Soup $it")); a.recipes.setTags(RecipeId("p$it"), listOf("t$it"), 5) }
        a.syncs(folder)
        val halfway = mutableListOf<Int>()
        b.sync.atOnce = { halfway += b.titles().size; 4 }
        val report = b.syncs(folder)
        assertEquals(false, report.incomplete)
        assertTrue(halfway.size > 3 && halfway == halfway.sorted(), "$halfway")
        assertEquals(a.everything(), b.everything())
        assertEquals(0, b.syncs(folder).received)
    }

    @Test
    fun `an edit made between two parts still clashes`() {
        repeat(6) { a.recipes.save(rec("p$it", "Soup $it")) }
        a.recipes.save(rec("z", "Pie")); a.syncs(folder); b.syncs(folder)
        repeat(6) { a.recipes.save(rec("q$it", "Stew $it")) }
        a.recipes.replace(rec("z", "Apple pie")); a.syncs(folder)
        var part = 0
        b.sync.atOnce = { if (part++ == 1) b.recipes.replace(rec("z", "Pear pie")); 2 }
        b.syncs(folder); settle(a, b)
        // Seen before it was changed here, so the edit stands, and the other is on the Timeline.
        assertEquals("Pear pie", a.recipes.find(RecipeId("z"))!!.title)
        listOf(a, b).forEach { d ->
            assertTrue(d.database.recipeQueries.selectAllChanges().executeAsList().any { "Apple pie" in it.snapshot })
        }
        assertSameKeys()
    }

    /** A device whose name sorts where the test needs it. */
    private fun named(first: Char): Device {
        var n = 0
        return Device("$first").also { d -> d.sync.newId = { "$first".repeat(31) + (n++).toString(16) } }.joins(folder)
    }

    private val bundles get() = folder.files.keys.filter { "/bundles/" in it }.toSet()

    @Test
    fun `a file cut short is not chosen over a whole one`() {
        val first = named('0'); val second = named('e')
        first.recipes.save(rec("r1", "Soup")); first.syncs(folder); second.syncs(folder)
        val only = bundles.single()
        folder.files[only] = folder.files.getValue(only).copyOf(10)
        // Sent again by the second, with something else, so in a file of another name.
        second.recipes.save(rec("r2", "Stew")); second.syncs(folder)
        val third = named('f')
        settle(third)
        assertEquals(listOf("Soup", "Stew"), third.titles())
    }

    @Test
    fun `something never sent and then dropped is not waited for`() {
        val c = Device("c").joins(folder)
        a.recipes.save(rec("r1", "Soup")); settle(a, b, c)
        c.recipes.logCook(r1, 5, "c1")
        a.recipes.delete(r1); a.syncs(folder)
        b.pictures["late"] = byteArrayOf(7); b.recipes.setImagePath(r1, "late")
        b.syncs(folder)
        settle(a, b, c)
        assertEquals(listOf("Soup"), b.titles())
        assertSameKeys()
    }

    @Test
    fun `what arrives is not taken for an edit made here`() {
        a.recipes.save(rec("r1", "Soup")); a.syncs(folder)
        b.syncs(folder)
        assertEquals(0, b.syncs(folder).sent)
        a.recipes.delete(r1); settle(a, b)
        assertEquals(emptyList(), b.titles())
    }

    @Test
    fun `a list cut short on a server that gives no sizes is sent again`() {
        folder.sizesHidden = true
        a.recipes.save(rec("r1", "Soup"))
        folder.cut = { "/devices/" in it }
        runCatching { a.syncs(folder) }
        a.syncs(folder)
        settle(b)
        assertEquals(listOf("Soup"), b.titles())
    }

    @Test
    fun `a file already there whole is not written again`() {
        a.recipes.save(rec("r1", "Soup")); a.syncs(folder)
        val only = bundles.single()
        // Missing from the listing, so it is sent again, as the very same file.
        folder.hidden = { it == only }
        a.syncs(folder)
        assertEquals(1, folder.writes.count { it == only })
    }

    @Test
    fun `a recipe whose chapter has not arrived keeps its place`() {
        a.recipes.createCookbook("k1", "Book", 1); a.syncs(folder)
        val first = bundles.single()
        a.recipes.save(rec("r1", "Soup", ch = "k1-ch")); a.syncs(folder)
        val held = folder.files.remove(first)!!
        b.syncs(folder)
        folder.files[first] = held
        settle(a, b)
        assertEquals("k1-ch", b.recipes.find(r1)!!.chapterId)
        assertSameKeys()
    }

    @Test
    fun `new words on a listed recipe keep the ticks and new ingredients do not`() {
        a.recipes.save(rec("r1", "Soup"))
        a.shopping.createList("l1", "Week", 1); a.shopping.addRecipe("l1", r1, null, 1)
        settle(a, b)
        fun ticks() = b.database.shoppingQueries.selectTicks("l1").executeAsList().size
        b.shopping.setTicked("l1", "onion", true); assertEquals(1, ticks())
        a.edits("r1", 5) { it.copy(notes = "Better the next day") }; settle(a, b)
        assertEquals(1, ticks())
        a.edits("r1", 6) { it.copy(ingredients = it.ingredients.take(1)) }; settle(a, b)
        assertEquals(0, ticks())
    }

    @Test
    fun `a chosen chapter wins over Unfiled whichever came later`() {
        a.recipes.createCookbook("k1", "Book", 1); a.recipes.createCookbook("k2", "Other", 1)
        a.recipes.save(rec("r1", "Soup", ch = "k2-ch")); settle(a, b)
        a.recipes.fileRecipe(r1, "k1-ch", 10)
        b.recipes.fileRecipe(r1, "unfiled-ch", 20)
        settle(a, b)
        assertEquals("k1-ch", a.recipes.find(r1)!!.chapterId)
        assertSameKeys()
    }

    @Test
    fun `a file that could not be read is forgotten a month after it stopped mattering`() {
        a.recipes.save(rec("r1", "Soup")); a.syncs(folder)
        val page = folder.files.keys.single { "/p-" in it }
        folder.files[page] = folder.files.getValue(page).copyOf(10)
        runBlocking { b.sync.sync(folder, 1) }
        fun noted() = b.database.settingsQueries.selectSetting("sync_broken").executeAsOneOrNull().orEmpty()
        assertTrue(page.substringAfterLast('/') in noted())
        // Replaced by a new page, so the damaged one is never read again to clear it.
        a.recipes.save(rec("r2", "Stew")); a.syncs(folder); a.recipes.save(rec("r3", "Pie")); a.syncs(folder)
        val month = 31L * 24 * 60 * 60 * 1000
        runBlocking { b.sync.sync(folder, month) }
        assertTrue(page.substringAfterLast('/') !in noted(), noted())
        assertEquals(listOf("Pie", "Soup", "Stew"), b.titles())
    }

    @Test
    fun `an edit made while the newer words cannot be read is not lost`() {
        a.recipes.save(rec("r1", "Soup")); settle(a, b)
        val earlier = bundles
        a.edits("r1", 10) { it.copy(title = "Apple soup") }; a.syncs(folder)
        val newer = (bundles - earlier).single()
        val away = folder.files.remove(newer)!!
        assertTrue(b.syncs(folder).incomplete)
        b.edits("r1", 20) { it.copy(title = "Pear soup") }; b.syncs(folder)
        folder.files[newer] = away
        settle(a, b)
        assertTrue(a.titles().any { "Apple" in it }, "${a.titles()}")
        assertSameKeys()
    }

    @Test
    fun `the same edit made on two phones is one copy`() {
        val x = named('1'); val y = named('2'); val z = named('3')
        x.recipes.save(rec("r1", "Pie")); settle(x, y, z)
        y.edits("r1", 10) { it.copy(title = "Apple pie") }; y.syncs(folder)
        folder.hidden = { "/devices/2222" in it }
        x.edits("r1", 10) { it.copy(title = "Apple pie") }; x.syncs(folder)
        folder.hidden = { false }
        z.edits("r1", 20) { it.copy(title = "Pear pie") }
        assertEquals(1, z.syncs(folder).copies)
        settle(x, y, z)
        assertEquals(listOf("Apple pie (copy)", "Pear pie"), z.titles())
    }

    @Test
    fun `a folder with two markers goes on with the one this phone was using`() {
        val low = "0".repeat(32); val high = "f".repeat(32)
        val first = FakeFolder(); val second = FakeFolder()
        first.files["cuisson-sync/library-1-$low"] = low.encodeToByteArray()
        second.files["cuisson-sync/library-1-$high"] = high.encodeToByteArray()
        val p = Device("p").joins(first)
        p.recipes.save(rec("r9", "Old")); p.syncs(first)
        val q = Device("q").joins(second); p.joins(second)
        p.recipes.save(rec("r1", "Soup")); settle(p, q, f = second)
        q.recipes.delete(r1); q.syncs(second)
        // The other library's marker turns up beside it, as when two folders are put together.
        second.files["cuisson-sync/library-1-$low"] = low.encodeToByteArray()
        p.joins(second)
        settle(p, q, f = second)
        assertEquals(listOf("Old"), p.titles())
    }

    @Test
    fun `tags settled while their recipe waits arrive in the same sync`() {
        val x1 = named('1'); val x2 = named('9')
        x1.recipes.save(rec("r1", "Soup")); repeat(6) { x1.recipes.save(rec("p$it", "Stew $it")) }
        settle(x1, x2)
        x1.recipes.setTags(r1, listOf("a"), 5); x2.recipes.setTags(r1, listOf("b"), 6)
        folder.hidden = { "/devices/9999" in it }; x1.syncs(folder)
        folder.hidden = { "/devices/1111" in it }; x2.syncs(folder)
        folder.hidden = { false }
        val d = named('5'); d.sync.atOnce = { 1 }
        assertEquals(false, d.syncs(folder).incomplete)
        assertEquals(listOf("a", "b"), d.recipes.tagsOf(r1).sorted())
    }

    @Test
    fun `tags settled on a phone that could not read their recipe are kept when the others never come back`() {
        val x1 = named('1'); val x2 = named('9')
        x1.recipes.save(rec("r1", "Soup")); x1.syncs(folder)
        val recipeFile = bundles.single()
        x2.syncs(folder)
        x1.recipes.setTags(r1, listOf("a"), 5); x2.recipes.setTags(r1, listOf("b"), 6)
        folder.hidden = { "/devices/9999" in it }; x1.syncs(folder)
        folder.hidden = { "/devices/1111" in it }; x2.syncs(folder)
        folder.hidden = { false }
        // Neither phone syncs again. Only the third can bring the two together.
        val c = named('5')
        val away = folder.files.remove(recipeFile)!!
        assertTrue(c.syncs(folder).incomplete)
        folder.files[recipeFile] = away
        settle(c)
        assertEquals(listOf("a", "b"), c.recipes.tagsOf(r1).sorted())
        val later = named('7'); settle(later)
        assertEquals(listOf("a", "b"), later.recipes.tagsOf(r1).sorted())
    }

    /** Reads one file wrong, once. */
    private class Misreading(val inner: FakeFolder) : SyncFolder by inner {
        var path: String? = null
        override suspend fun read(path: String): ByteArray? {
            val bytes = inner.read(path)
            if (path == this.path && bytes != null) { this.path = null; return bytes.copyOf().also { it[0] = (it[0] + 1).toByte() } }
            return bytes
        }
    }

    @Test
    fun `one wrong read is no reason to write a file again`() {
        val misreading = Misreading(folder)
        val p = Device("p").joins(misreading)
        p.recipes.save(rec("r1", "Soup")); p.syncs(misreading)
        val only = bundles.single()
        // Missing from the listing, so it is sent again, and the first look at it comes back wrong.
        folder.hidden = { it == only }; misreading.path = only
        p.syncs(misreading)
        assertEquals(1, folder.writes.count { it == only })
    }

    @Test
    fun `every list left in the folder can be read whole`() {
        a.recipes.save(rec("r1", "Soup")); a.syncs(folder)
        a.edits("r1", 5) { it.copy(title = "Better soup") }; a.syncs(folder)
        a.edits("r1", 6) { it.copy(title = "Best soup") }; a.syncs(folder)
        val heads = folder.files.filterKeys { Regex("/devices/[0-9a-f]{32}/[0-9]{10}-").containsMatchIn(it) }
        assertEquals(2, heads.size)
        heads.forEach { (path, bytes) ->
            val head = SyncRecords.JSON.decodeFromString(SyncHead.serializer(), bytes.decodeToString())
            head.pages.forEach { page -> assertTrue("${path.substringBeforeLast('/')}/$page" in folder.files, "$page of $path") }
        }
    }

    @Test
    fun `a list this version cannot read does not stop the others`() {
        a.recipes.save(rec("r1", "Soup")); a.syncs(folder)
        val stranger = "e".repeat(32)
        val junk = "{\"format\":1,\"something\":\"else\"}".encodeToByteArray()
        runBlocking { folder.makeFolder("cuisson-sync/devices/$stranger") }
        folder.files["cuisson-sync/devices/$stranger/0000000001-${Sha256.hex(junk)}-${junk.size}.json"] = junk
        val report = b.syncs(folder)
        assertTrue(report.incomplete)
        assertEquals(listOf("Soup"), b.titles())
    }

    @Test
    fun `a chapter added to Unfiled travels`() {
        a.recipes.save(rec("r1", "Soup")); settle(a, b)
        a.recipes.addChapter("quick", "unfiled", "Quick"); a.recipes.fileRecipe(r1, "quick", 5); settle(a, b)
        val ch = b.recipes.find(r1)!!.chapterId
        assertTrue(b.recipes.cookbooks().any { k -> b.recipes.chaptersOf(k.id).any { it.id == ch } }, "r1 on b is in $ch, b has ${b.recipes.chaptersOf("unfiled")}, counts ${b.recipes.cookbooks()}")
    }

    @Test
    fun `writing on a list saves all of it from somebody else's deletion`() {
        a.shopping.createList("l1", "Saturday", 1); a.shopping.addOwnLine("l1", "o1", "candles", 3); settle(a, b)
        a.shopping.deleteList("l1"); b.shopping.addOwnLine("l1", "o2", "milk", 10); settle(a, b)
        assertEquals(listOf("candles", "milk"), b.holds("l1")); assertSameKeys()
    }

    @Test
    fun `looking at a list does not undo its renaming`() {
        a.shopping.createList("l1", "Saturday", 1); settle(a, b)
        a.shopping.renameList("l1", "Christmas"); b.shopping.touchList("l1", 10); settle(a, b)
        assertEquals(listOf("Christmas"), a.shopping.lists().map { it.name })
    }

    @Test
    fun `looking at a list does not undo its archiving`() {
        a.shopping.createList("l1", "Saturday", 1); settle(a, b)
        a.shopping.archiveList("l1", 20); b.shopping.touchList("l1", 10); settle(a, b)
        assertTrue(a.shopping.lists().single().archived)
    }

    @Test
    fun `tagging a recipe elsewhere leaves the ticks alone`() {
        a.recipes.save(rec("r1", "Soup")); a.shopping.createList("l1", "Saturday", 1); a.shopping.addRecipe("l1", r1, 4.0, 2); settle(a, b)
        val item = a.shopping.view("l1", "en")!!.groups.first().items.first()
        a.shopping.setTicked("l1", item.key, true)
        a.recipes.setTags(r1, listOf("x"), 5)
        assertEquals(1, a.database.shoppingQueries.selectTicks("l1").executeAsList().size, "own tagging keeps ticks")
        a.syncs(folder); b.syncs(folder); a.syncs(folder)
        assertEquals(1, a.database.shoppingQueries.selectTicks("l1").executeAsList().size, "still there")
        b.recipes.setTags(r1, listOf("y"), 9); b.syncs(folder); a.syncs(folder)
        assertEquals(1, a.database.shoppingQueries.selectTicks("l1").executeAsList().size)
    }

    @Test
    fun `a new photo is not replaced by an older one that arrives late`() {
        a.pictures["old.img"] = byteArrayOf(1); a.recipes.save(rec("r1", "Soup")); a.recipes.setUserImage(r1, "old.img", 2); a.syncs(folder)
        val (path, bytes) = folder.files.entries.first { "/pictures/" in it.key }.toPair()
        folder.files -= path; b.syncs(folder); folder.files[path] = bytes
        b.pictures["new.img"] = byteArrayOf(7, 7); b.recipes.setUserImage(r1, "new.img", 50)
        b.syncs(folder)
        assertContentEquals(byteArrayOf(7, 7), b.pictures[b.recipes.find(r1)!!.userImagePath])
    }

    @Test
    fun `a recipe deleted and edited elsewhere keeps its cooking record`() {
        var bad = 0
        repeat(20) {
            val f = FakeFolder(); val a = Device("a").joins(f); val b = Device("b").joins(f); val c = Device("c").joins(f)
            a.recipes.save(rec("r1", "Soup")); settle(a, b, c, f = f)
            b.recipes.logCook(r1, 5, "c1"); b.syncs(f); c.syncs(f)
            a.recipes.delete(r1)
            b.edits("r1", 10) { it.copy(title = "Better") }; b.syncs(f)
            a.syncs(f, receive = false)
            c.syncs(f); settle(a, b, c, f = f)
            assertEquals(listOf("Better"), b.titles())
            if (b.recipes.cookCount(r1) == 0) bad++
        }
        assertEquals(0, bad, "of 20, cooking record lost on every device")
    }

    @Test
    fun `a recipe saved from deletion stays on its list`() {
        a.recipes.save(rec("r1", "Soup")); b.syncs(folder); a.syncs(folder); b.syncs(folder)
        b.shopping.createList("l1", "Saturday", 1); b.shopping.addRecipe("l1", r1, 4.0, 2); settle(a, b)
        a.recipes.delete(r1); b.edits("r1", 10) { it.copy(title = "Better") }; settle(a, b)
        assertEquals(listOf("Better"), b.titles()); assertEquals(listOf("Better"), b.holds("l1"))
    }

    @Test
    fun `deleting a cookbook does not clash with an edit`() {
        a.recipes.createCookbook("k", "Winter", 1); a.recipes.save(rec("r1", "Soup", ch = "k-ch")); settle(a, b)
        a.recipes.deleteCookbook("k"); b.edits("r1", 10) { it.copy(notes = "thyme") }; settle(a, b)
        assertEquals(listOf("Soup"), a.titles())
    }

    @Test
    fun `a later tag does not push aside an edit`() {
        a.recipes.save(rec("r1", "Soup")); settle(a, b)
        b.edits("r1", 10) { it.copy(notes = "thyme") }; a.recipes.setTags(r1, listOf("q"), 20); settle(a, b)
        assertEquals("thyme", a.recipes.find(r1)!!.notes, "titles ${a.titles()}")
    }

    @Test
    fun `a picture finishing its download does not clash with an edit`() {
        a.recipes.save(rec("r1", "Soup")); settle(a, b)
        a.pictures["p"] = byteArrayOf(3); a.recipes.setImagePath(r1, "p")
        b.edits("r1", 10) { it.copy(notes = "thyme") }; settle(a, b)
        assertEquals(listOf("Soup"), a.titles())
    }

    @Test
    fun `a picture finishing its download does not undo a deletion`() {
        a.recipes.save(rec("r1", "Soup")); settle(a, b)
        a.pictures["p"] = byteArrayOf(3); a.recipes.setImagePath(r1, "p")
        b.recipes.delete(r1); settle(a, b)
        assertEquals(emptyList(), b.titles())
    }

    @Test
    fun `connecting again goes on with the same library`() {
        a.recipes.save(rec("r1", "Soup")); settle(a, b)
        val mine = a.database.settingsQueries.selectSetting("sync_library").executeAsOne()
        folder.files["cuisson-sync/library-1-" + "0".repeat(32)] = byteArrayOf(1)
        b.recipes.delete(r1); b.syncs(folder)
        a.joins(folder); settle(a, b)
        assertEquals(emptyList(), b.titles(), "was $mine")
    }

    @Test
    fun `two tags and an edit on three devices make one recipe`() {
        val seen = mutableMapOf<Int, Int>()
        var sample = ""
        repeat(20) {
            val f = FakeFolder(); val a = Device("a").joins(f); val b = Device("b").joins(f); val c = Device("c").joins(f)
            a.recipes.save(rec("r1", "Soup")); settle(a, b, c, f = f)
            a.recipes.setTags(r1, listOf("x"), 5); b.recipes.setTags(r1, listOf("y"), 6); c.edits("r1", 10) { it.copy(notes = "thyme") }
            settle(a, b, c, f = f)
            seen[a.titles().size] = (seen[a.titles().size] ?: 0) + 1; if (a.titles().size > 1) sample = a.titles().toString()
        }
        assertEquals(mapOf(1 to 20), seen, sample)
    }

    @Test
    fun `a deletion in the middle of an exchange`() {
        val lost = (1..12).filter { at ->
            val f = FakeFolder(); val a = Device("a").joins(f); val b = Device("b").joins(f)
            a.recipes.save(rec("r1", "Soup")); a.recipes.logCook(r1, 5, "c1"); settle(a, b, f = f)
            b.edits("r1", 10) { it.copy(title = "Better") }; b.syncs(f)
            var n = 0
            f.during = { if (++n == at) a.recipes.delete(r1) }
            a.syncs(f); f.during = null
            settle(a, b, f = f)
            b.titles() == listOf("Better") && b.recipes.cookCount(r1) == 0
        }
        assertEquals(emptyList(), lost)
    }

    @Test
    fun `filing a recipe elsewhere leaves the ticks alone`() {
        b.recipes.save(rec("r1", "Soup")); settle(a, b)
        a.shopping.createList("l1", "Saturday", 1); a.shopping.addRecipe("l1", r1, 4.0, 2); settle(a, b)
        a.shopping.setTicked("l1", a.shopping.view("l1", "en")!!.groups.first().items.first().key, true)
        b.recipes.createCookbook("k", "Winter", 1); b.recipes.fileRecipe(r1, "k-ch", 9); b.syncs(folder); a.syncs(folder)
        assertEquals(1, a.database.shoppingQueries.selectTicks("l1").executeAsList().size)
    }

    @Test
    fun `deleted here and then heard to be edited there`() {
        a.recipes.save(rec("r1", "Soup")); a.recipes.logCook(r1, 5, "c1"); settle(a, b)
        a.recipes.delete(r1)
        b.edits("r1", 10) { it.copy(title = "Better") }; b.syncs(folder)
        settle(a, b)
        assertEquals(listOf("Better"), b.titles()); assertEquals(1, b.recipes.cookCount(r1))
    }

    @Test
    fun `a tag after a clash makes no second copy`() {
        a.recipes.save(rec("r1", "Soup")); settle(a, b)
        b.edits("r1", 10) { it.copy(title = "Soup with leeks") }; b.syncs(folder)
        a.edits("r1", 20) { it.copy(title = "Soup with cream") }; a.syncs(folder)
        b.recipes.setTags(r1, listOf("quick"), 15); settle(a, b)
        assertEquals(listOf("Soup with cream", "Soup with leeks (copy)"), a.titles())
    }

    @Test
    fun `a later tag after a clash makes no second copy`() {
        a.recipes.save(rec("r1", "Soup")); settle(a, b)
        b.edits("r1", 10) { it.copy(title = "Soup with leeks") }; b.syncs(folder)
        a.edits("r1", 20) { it.copy(title = "Soup with cream") }; a.syncs(folder)
        b.recipes.setTags(r1, listOf("quick"), 30); settle(a, b)
        assertEquals(2, a.titles().size, a.titles().toString())
    }

    @Test
    fun `adding a recipe to a list saves all of it from somebody else's deletion`() {
        a.recipes.save(rec("r1", "Soup")); a.recipes.save(rec("r2", "Stew"))
        a.shopping.createList("l1", "Saturday", 1); a.shopping.addRecipe("l1", r1, 4.0, 2); a.shopping.addOwnLine("l1", "o1", "candles", 3); settle(a, b)
        a.shopping.deleteList("l1"); b.shopping.addRecipe("l1", RecipeId("r2"), 4.0, 10); settle(a, b)
        assertEquals(listOf("Soup", "Stew", "candles"), b.holds("l1"))
    }

    @Test
    fun `renaming a list while a recipe is added to it`() {
        a.recipes.save(rec("r1", "Soup")); a.shopping.createList("l1", "Saturday", 1); settle(a, b)
        b.shopping.addRecipe("l1", r1, 4.0, 10); a.shopping.renameList("l1", "Christmas"); settle(a, b)
        assertEquals(listOf("Christmas"), a.shopping.lists().map { it.name })
    }

    @Test
    fun `a tagged recipe survives a deletion with its Timeline`() {
        a.recipes.save(rec("r1", "Soup")); a.edits("r1", 5) { it.copy(title = "Mine") }; settle(a, b)
        a.recipes.delete(r1); b.recipes.setTags(r1, listOf("x"), 10); b.syncs(folder); settle(a, b)
        assertEquals(1, b.recipes.timeline(r1).count { it is TimelineEvent.Changed })
    }

    @Test
    fun `a recipe deleted elsewhere while in the editor keeps its history`() {
        a.recipes.save(rec("r1", "Soup")); a.recipes.logCook(r1, 5, "c1"); a.edits("r1", 6) { it.copy(notes = "n") }; settle(a, b)
        a.editing = a.recipes.find(r1)!!
        b.recipes.delete(r1); b.syncs(folder)
        a.syncs(folder)
        a.saves(20) { it.copy(title = "Better") }; a.editing = null
        settle(a, b)
        assertEquals(listOf("Better"), b.titles())
        assertEquals(1 to 2, a.recipes.cookCount(r1) to a.recipes.timeline(r1).count { it is TimelineEvent.Changed })
    }

    @Test
    fun `the same with the editor closed unsaved`() {
        a.recipes.save(rec("r1", "Soup")); a.recipes.logCook(r1, 5, "c1"); settle(a, b)
        a.editing = a.recipes.find(r1)!!
        b.recipes.delete(r1); b.syncs(folder); a.syncs(folder); a.editing = null
        settle(a, b); assertEquals(emptyList(), a.titles()); assertSameKeys()
    }
    private fun assertSameKeys() = assertEquals(a.everything(), b.everything())
    @Test
    fun `servings changed on a list that was only looked at elsewhere`() {
        a.recipes.save(rec("r1", "Soup")); a.shopping.createList("l1", "S", 1); a.shopping.addRecipe("l1", r1, 4.0, 2); settle(a, b)
        b.shopping.touchList("l1", 99); a.shopping.setServings("l1", r1, 8.0); settle(a, b)
        assertEquals(8.0, b.shopping.view("l1", "en")!!.recipes.single().servings)
    }
}
