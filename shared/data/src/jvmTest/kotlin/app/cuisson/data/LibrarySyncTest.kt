package app.cuisson.data

import app.cuisson.data.db.CuissonDatabase
import app.cuisson.domain.Extraction
import app.cuisson.domain.ExtractionTier
import app.cuisson.domain.IngredientLine
import app.cuisson.domain.Recipe
import app.cuisson.domain.RecipeId
import app.cuisson.domain.Servings
import app.cuisson.domain.Source
import app.cuisson.domain.SourceKind
import app.cuisson.domain.SourceNote
import app.cuisson.domain.Step
import app.cuisson.domain.Timings
import app.cuisson.text.Aisle
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** A folder in memory that can be told to misbehave the ways real servers do. */
internal class FakeFolder : SyncFolder {
    val files = mutableMapOf<String, ByteArray>()
    private val folders = mutableSetOf<String>()
    var trouble: Random? = null
    var largest = Int.MAX_VALUE
    var largestApplies: (String) -> Boolean = { true }

    private fun maybeFail(chance: Double = 0.04) {
        if (trouble?.let { it.nextDouble() < chance } == true) throw SyncException(SyncProblem.UNREACHABLE, "fake")
    }

    override suspend fun list(path: String): List<RemoteFile>? {
        maybeFail()
        if (path !in folders) return null
        val inside = files.keys.filter { it.substringBeforeLast('/') == path }
            .map { RemoteFile(it.substringAfterLast('/'), files.getValue(it).size.toLong(), false) } +
            folders.filter { it != path && it.substringBeforeLast('/', "") == path }
                .map { RemoteFile(it.substringAfterLast('/'), null, true) } +
            RemoteFile(".DS_Store", 3, false)
        // What another device has just written may not show up yet. What is this device's own does,
        // which is why nothing is concluded from a name that is absent.
        val random = trouble ?: return inside
        // And some servers do not say how long a file is.
        return inside.filter { random.nextDouble() > 0.03 }.shuffled(random)
            .map { if (random.nextInt(4) == 0) it.copy(size = null) else it }
    }

    override suspend fun read(path: String): ByteArray? {
        maybeFail()
        val bytes = files[path] ?: return null
        // The right length and the wrong contents, once in a while.
        if (trouble?.let { it.nextDouble() < 0.03 } == true && bytes.isNotEmpty()) {
            return bytes.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        }
        return bytes
    }

    override suspend fun write(path: String, bytes: ByteArray) {
        maybeFail()
        if (bytes.size > largest && largestApplies(path)) throw SyncException(SyncProblem.TOO_LARGE, "fake")
        check(path.substringBeforeLast('/') in folders) { "no folder for $path" }
        files[path]?.let { old ->
            check(old.contentEquals(bytes) || old.size < bytes.size) { "wrote other bytes over $path" }
        }
        trouble?.let {
            if (it.nextDouble() < 0.04) {
                // Cut off halfway, under its final name.
                files[path] = bytes.copyOf(bytes.size / 2)
                throw SyncException(SyncProblem.UNREACHABLE, "cut")
            }
        }
        files[path] = bytes
        maybeFail()
    }

    override suspend fun delete(path: String) {
        maybeFail()
        files -= path
    }

    fun sameFoldersAs(other: FakeFolder) {
        folders += other.folders
    }

    override suspend fun makeFolder(path: String) {
        maybeFail()
        folders += path
    }
}

internal class Device(val name: String) {
    val driver = DatabaseDriverFactory().create()
    val database = CuissonDatabase(driver)
    val recipes = RecipeRepository(database).also { it.ensureUnfiled() }
    val shopping = ShoppingRepository(database, recipes)
    val pictures = mutableMapOf<String, ByteArray>()
    private val kept = object : SyncPictures {
        override fun read(path: String) = pictures[path]
        override fun stamp(path: String) = pictures[path]?.let { "${it.size}" }
        override fun write(name: String, bytes: ByteArray) = "$name.img".also { pictures[it] = bytes }
    }

    /** The recipe as it was when its editor opened. */
    var editing: Recipe? = null
    val sync = LibrarySync(database, recipes, kept) { it == editing?.id }

    /** Saves the editor the way the app does, from what it showed when it opened. */
    fun saves(at: Long, change: (Recipe) -> Recipe) {
        val was = editing!!
        val now = recipes.find(was.id) ?: was
        recipes.replace(
            change(was).copy(
                imagePath = now.imagePath, userImagePath = now.userImagePath, chapterId = now.chapterId,
                tags = now.tags, updatedAt = Instant.fromEpochMilliseconds(at),
            )
        )
        editing = null
    }

    fun joins(folder: SyncFolder) = apply { runBlocking { sync.connect(folder) } }
    fun syncs(folder: SyncFolder, receive: Boolean = true) = runBlocking { sync.sync(folder, 1, receive) }
    fun titles() = recipes.all().map { it.title }.sorted()

    /** The whole library, with pictures as what is in them rather than where they are. */
    fun everything(): Map<String, String> = SyncRecords(database, recipes).all { path ->
        pictures[path]?.let { "${Sha256.hex(it)}-${it.size}" } ?: "missing"
    }
}

class LibrarySyncTest {

    private val folder = FakeFolder()
    private val a = Device("a").joins(folder)
    private val b = Device("b").joins(folder)

    private fun recipe(id: String, title: String, at: Long = 1, image: String? = null) = Recipe(
        id = RecipeId(id),
        title = title,
        rawTitle = "$title as published",
        source = Source(SourceKind.WEB, url = "https://example.com/$id", name = "Example"),
        servings = Servings(4.0),
        timings = Timings(totalMinutes = 90),
        ingredients = listOf(
            IngredientLine(id = "$id-i0", position = 0, rawText = "2 onions", groupLabel = "Paste"),
            IngredientLine(id = "$id-i1", position = 1, rawText = "300 g beef"),
        ),
        steps = listOf(Step(id = "$id-s0", position = 0, sourceText = "Simmer for 20 minutes.")),
        notes = null,
        sourceNotes = listOf(SourceNote("1a", "Use dried chillies.")),
        imagePath = image,
        chapterId = "unfiled-ch",
        extraction = Extraction(ExtractionTier.STRUCTURED, 1f, needsReview = false),
        language = "en",
        createdAt = Instant.fromEpochMilliseconds(1),
        updatedAt = Instant.fromEpochMilliseconds(at),
    )

    private fun Device.edits(id: String, at: Long, change: (Recipe) -> Recipe) {
        val before = assertNotNull(recipes.find(RecipeId(id)), "$name has no $id")
        recipes.replace(change(before).copy(updatedAt = Instant.fromEpochMilliseconds(at)))
    }

    /** Round after round until nobody has anything left to say. */
    private fun settle(vararg devices: Device) {
        repeat(12) {
            val reports = devices.map { it.syncs(folder) }
            if (reports.all { it.received == 0 && it.sent == 0 && !it.incomplete }) return
        }
        error("never settled")
    }

    private fun assertSame(vararg devices: Device) {
        val first = devices.first().everything()
        devices.drop(1).forEach { other ->
            val theirs = other.everything()
            (first.keys + theirs.keys).forEach {
                assertEquals(first[it], theirs[it], "$it on ${devices.first().name} and ${other.name}")
            }
        }
    }

    @Test
    fun `everything reaches the other device`() {
        a.pictures["onion.img"] = byteArrayOf(1, 2, 3)
        a.pictures["mine.img"] = byteArrayOf(4, 5)
        a.recipes.createCookbook("book", "Winter", 1)
        a.recipes.addChapter("soups", "book", "Soups")
        a.recipes.save(recipe("r1", "Onion soup", image = "onion.img"))
        a.recipes.fileRecipe(RecipeId("r1"), "soups", 2)
        a.recipes.setTags(RecipeId("r1"), listOf("cold nights", "été"), 3)
        a.recipes.setUserImage(RecipeId("r1"), "mine.img", 4)
        a.edits("r1", 5) { it.copy(notes = "More thyme.") }
        a.recipes.logCook(RecipeId("r1"), 6, "c1")
        a.recipes.describeCook("c1", 4, "Good.")
        a.shopping.createList("l1", "Saturday", 7)
        a.shopping.addRecipe("l1", RecipeId("r1"), 8.0, 8)
        a.shopping.addOwnLine("l1", "o1", "candles", 9)
        a.shopping.view("l1", "en")!!.let { view ->
            val item = view.groups.first().items.first()
            a.shopping.moveTo("l1", item, Aisle.entries.last())
            a.shopping.setAmount("l1", item, "a sack")
        }
        settle(a, b)

        assertSame(a, b)
        assertTrue(b.everything().size >= 10, b.everything().keys.toString())
        val there = b.recipes.find(RecipeId("r1"))!!
        assertContentEquals(byteArrayOf(1, 2, 3), b.pictures[there.imagePath])
        assertContentEquals(byteArrayOf(4, 5), b.pictures[there.userImagePath])
        assertEquals(a.recipes.timeline(RecipeId("r1")).size, b.recipes.timeline(RecipeId("r1")).size)
        assertTrue(b.shopping.view("l1", "en")!!.groups.any { group -> group.items.any { it.amount == "a sack" } })
    }

    @Test
    fun `an edit and a deletion travel`() {
        a.recipes.save(recipe("r1", "Soup"))
        a.recipes.save(recipe("r2", "Stew"))
        settle(a, b)
        b.edits("r1", 10) { it.copy(title = "Better soup", sourceNotes = emptyList()) }
        b.recipes.delete(RecipeId("r2"))
        settle(a, b)
        assertEquals(listOf("Better soup"), a.titles())
        assertEquals(emptyList(), a.recipes.notesFor(RecipeId("r1")))
        assertSame(a, b)
    }

    @Test
    fun `two edits to one recipe keep both and only one copy`() {
        a.recipes.save(recipe("r1", "Soup"))
        settle(a, b)
        a.edits("r1", 10) { it.copy(title = "Soup with leeks") }
        b.edits("r1", 20) { it.copy(title = "Soup with cream") }
        settle(a, b)
        assertEquals(listOf("Soup with cream", "Soup with leeks (copy)"), a.titles())
        assertEquals("Soup with cream", a.recipes.find(RecipeId("r1"))!!.title)
        assertSame(a, b)
    }

    @Test
    fun `an edit that arrives while the editor is open is kept beside what is saved`() {
        a.recipes.save(recipe("r1", "Soup"))
        settle(a, b)
        a.editing = a.recipes.find(RecipeId("r1"))
        b.edits("r1", 10) { it.copy(notes = "Their work.") }
        b.syncs(folder)
        assertTrue(a.syncs(folder).incomplete)
        a.saves(20) { it.copy(title = "Soup of mine") }
        settle(a, b)
        assertEquals(listOf("Soup (copy)", "Soup of mine"), b.titles())
        assertTrue(a.recipes.all().any { it.notes == "Their work." })
        assertSame(a, b)
    }

    @Test
    fun `a deletion waits for the editor and loses to what is saved in it`() {
        a.recipes.save(recipe("r1", "Soup"))
        a.recipes.save(recipe("r2", "Stew"))
        settle(a, b)
        a.editing = a.recipes.find(RecipeId("r1"))
        b.recipes.delete(RecipeId("r1"))
        b.recipes.delete(RecipeId("r2"))
        b.syncs(folder)
        a.syncs(folder)
        assertEquals(listOf("Soup"), a.titles())
        a.saves(20) { it.copy(title = "Half an hour of work") }
        settle(a, b)
        assertEquals(listOf("Half an hour of work"), b.titles())
        // And closing it without saving lets the deletion through.
        a.editing = a.recipes.find(RecipeId("r1"))
        b.recipes.delete(RecipeId("r1"))
        b.syncs(folder)
        a.syncs(folder)
        a.editing = null
        settle(a, b)
        assertEquals(emptyList(), a.titles())
    }

    @Test
    fun `filing on one and tagging on the other is not a clash`() {
        a.recipes.createCookbook("book", "Winter", 1)
        a.recipes.save(recipe("r1", "Soup"))
        settle(a, b)
        a.recipes.fileRecipe(RecipeId("r1"), "book-ch", 10)
        b.recipes.setTags(RecipeId("r1"), listOf("quick"), 5)
        settle(a, b)
        assertEquals(listOf("Soup"), a.titles())
        assertEquals("book-ch", b.recipes.find(RecipeId("r1"))!!.chapterId)
        assertEquals(listOf("quick"), a.recipes.tagsOf(RecipeId("r1")))
        assertSame(a, b)
    }

    @Test
    fun `an edit beats a deletion and brings the cooking record back`() {
        a.recipes.save(recipe("r1", "Soup"))
        a.recipes.logCook(RecipeId("r1"), 5, "c1")
        settle(a, b)
        a.recipes.delete(RecipeId("r1"))
        b.edits("r1", 10) { it.copy(title = "Soup for Sunday") }
        settle(a, b)
        assertEquals(listOf("Soup for Sunday"), a.titles())
        assertEquals(1, a.recipes.cookCount(RecipeId("r1")))
        assertEquals(1, b.recipes.cookCount(RecipeId("r1")))
        assertSame(a, b)
    }

    @Test
    fun `cooked on one device while another deletes the recipe`() {
        val c = Device("c").joins(folder)
        a.recipes.save(recipe("r1", "Soup"))
        settle(a, b, c)
        b.recipes.logCook(RecipeId("r1"), 5, "c1")
        c.recipes.delete(RecipeId("r1"))
        b.syncs(folder)
        c.syncs(folder)
        // Hears of both at once, in whichever order the devices are named.
        settle(a, b, c)
        assertSame(a, b, c)
        assertEquals(emptyList(), a.titles())
    }

    @Test
    fun `a cooking record from a phone that never comes back`() {
        // Devices are heard in the order of their random names, so more than once.
        repeat(8) {
            val folder = FakeFolder()
            val a = Device("a").joins(folder)
            val lost = Device("lost").joins(folder)
            val c = Device("c").joins(folder)
            a.recipes.save(recipe("r1", "Soup"))
            listOf(a, lost, c, a).forEach { it.syncs(folder) }
            lost.recipes.logCook(RecipeId("r1"), 5, "c1")
            lost.syncs(folder)
            c.recipes.delete(RecipeId("r1"))
            c.syncs(folder)
            repeat(4) { a.syncs(folder); c.syncs(folder) }
            assertSame(a, c)
            assertEquals(emptyList(), a.titles())
        }
    }

    @Test
    fun `an empty folder is never read as everything deleted`() {
        a.recipes.save(recipe("r1", "Soup"))
        settle(a, b)
        val unmounted = FakeFolder()
        assertEquals(SyncProblem.ANOTHER_FOLDER, assertFailsWith<SyncException> { b.syncs(unmounted) }.problem)
        val others = FakeFolder()
        Device("c").joins(others)
        assertEquals(SyncProblem.ANOTHER_FOLDER, assertFailsWith<SyncException> { b.syncs(others) }.problem)
        assertEquals(listOf("Soup"), b.titles())
    }

    @Test
    fun `a folder that lost files is filled again`() {
        a.recipes.save(recipe("r1", "Soup"))
        settle(a, b)
        a.edits("r1", 10) { it.copy(title = "Better soup") }
        settle(a, b)
        folder.files.keys.filter { "/bundles/" in it }.forEach { folder.files -= it }
        a.syncs(folder)
        val c = Device("c").joins(folder)
        settle(a, b, c)
        assertEquals(listOf("Better soup"), c.titles())
        assertSame(a, b, c)
    }

    @Test
    fun `news that arrived in part is asked for again`() {
        a.recipes.save(recipe("r1", "Soup"))
        a.syncs(folder)
        val (path, bytes) = folder.files.entries.first { "/bundles/" in it.key }.toPair()
        // Right length, wrong contents, so only reading it can tell.
        folder.files[path] = ByteArray(bytes.size)
        assertTrue(b.syncs(folder).incomplete)
        assertEquals(emptyList(), b.titles())
        folder.files[path] = bytes
        b.syncs(folder)
        assertEquals(listOf("Soup"), b.titles())
    }

    @Test
    fun `a missing picture does not hold up the recipe and arrives later`() {
        a.pictures["p.img"] = byteArrayOf(9, 9, 9)
        a.recipes.save(recipe("r1", "Soup", image = "p.img"))
        a.syncs(folder)
        val (path, bytes) = folder.files.entries.first { "/pictures/" in it.key }.toPair()
        folder.files -= path
        assertTrue(b.syncs(folder).incomplete)
        assertEquals(listOf("Soup"), b.titles())
        assertNull(b.recipes.find(RecipeId("r1"))!!.imagePath)
        // Not knowing the picture yet must not read as having removed it, and the device that
        // has it puts it back without being asked.
        a.syncs(folder)
        assertEquals("p.img", a.recipes.find(RecipeId("r1"))!!.imagePath)
        assertContentEquals(bytes, folder.files[path])
        settle(a, b)
        assertContentEquals(bytes, b.pictures[b.recipes.find(RecipeId("r1"))!!.imagePath])
        assertSame(a, b)
    }

    @Test
    fun `a picture too large for the server does not hold up the recipes`() {
        a.pictures["big.img"] = ByteArray(2_000)
        a.recipes.save(recipe("r1", "Soup", image = "big.img"))
        a.recipes.save(recipe("r2", "Stew"))
        folder.largest = 1_500
        // Only the picture is over the limit here, so the lists have to fit under it.
        folder.largestApplies = { "/pictures/" in it }
        assertEquals(1, a.syncs(folder).tooLarge)
        b.syncs(folder)
        assertEquals(listOf("Soup", "Stew"), b.titles())
        folder.largest = Int.MAX_VALUE
        assertEquals(0, a.syncs(folder).tooLarge)
        settle(a, b)
        assertSame(a, b)
    }

    @Test
    fun `read only sends and does not receive`() {
        a.recipes.save(recipe("r1", "Soup"))
        b.recipes.save(recipe("r2", "Stew"))
        b.syncs(folder)
        a.syncs(folder, receive = false)
        assertEquals(listOf("Soup"), a.titles())
        b.syncs(folder)
        assertEquals(listOf("Soup", "Stew"), b.titles())
        settle(a, b)
        assertSame(a, b)
    }

    @Test
    fun `a library put back from an older copy loses nothing made since`() {
        a.recipes.save(recipe("r1", "Soup"))
        settle(a, b)
        // Everything a database file holds, as a phone restored from its own copy would have it.
        val old = a.snapshot()
        a.edits("r1", 10) { it.copy(title = "Better soup") }
        a.recipes.save(recipe("r2", "Stew"))
        settle(a, b)
        val restored = Device("restored").also { it.load(old) }
        restored.recipes.save(recipe("r3", "Pie"))
        // Changed more often than before, which must not look like being further along.
        restored.edits("r1", 11) { it.copy(title = "Other soup") }
        restored.syncs(FakeFolder().also { other -> other.files += folder.files; other.sameFoldersAs(folder) }, receive = false)
        restored.edits("r1", 12) { it.copy(title = "Another soup") }
        settle(restored, b)
        assertEquals(listOf("Another soup", "Better soup (copy)", "Pie", "Stew"), b.titles())
        assertSame(restored, b)
    }

    @Test
    fun `deleting a cookbook leaves no chapter behind`() {
        a.recipes.createCookbook("book", "Winter", 1)
        a.recipes.addChapter("soups", "book", "Soups")
        a.recipes.deleteCookbook("book")
        assertEquals(listOf("unfiled-ch"), a.database.recipeQueries.selectAllChapters().executeAsList().map { it.id })
    }

    @Test
    fun `nothing is written when nothing changed`() {
        a.recipes.save(recipe("r1", "Soup"))
        settle(a, b)
        val before = folder.files.keys.toSet()
        repeat(3) { a.syncs(folder); b.syncs(folder) }
        assertEquals(before, folder.files.keys.toSet())
    }

    /**
     * Three devices doing whatever they like through a folder that fails, truncates and hides
     * things. Afterwards all three hold the same library, and nothing anybody wrote is gone
     * unless somebody who could see it wrote over it or deleted it.
     */
    @Test
    fun `random use by three devices always ends the same with nothing lost`() {
        repeat(ROUNDS) { seed ->
            try {
                randomUse(seed)
            } catch (error: Throwable) {
                throw AssertionError("seed $seed: ${error.message}", error)
            }
        }
    }

    private fun randomUse(seed: Int) {
        val random = Random(seed)
        val folder = FakeFolder()
        val devices = List(3) { Device("d$it").joins(folder) }
        var count = 0
        var clock = 100L
        val written = mutableSetOf<String>()
        val replaced = mutableSetOf<String>()
        fun word() = "w${seed}x${count++}".also { written += it }
        fun wordsIn(recipe: Recipe) = WORD.findAll(recipe.title + " " + recipe.notes.orEmpty()).map { it.value }

        folder.trouble = random
        repeat(60) {
            val device = devices.random(random)
            clock += random.nextLong(-20, 40)
            val all = device.recipes.all().sortedBy { it.id.value }
            val one = all.randomOrNull(random)
            when (random.nextInt(14)) {
                0, 1 -> {
                    val image = if (random.nextBoolean()) "p${random.nextInt(4)}.img" else null
                    image?.let { device.pictures[it] = it.encodeToByteArray() }
                    device.recipes.save(recipe("r$seed-${count++}", word(), clock, image))
                }
                2 -> one?.takeIf { it.id != device.editing?.id }?.let { was ->
                    replaced += WORD.findAll(was.title).map { it.value }
                    device.recipes.replace(was.copy(title = word(), updatedAt = Instant.fromEpochMilliseconds(clock)))
                }
                3 -> one?.takeIf { it.id != device.editing?.id }?.let { was ->
                    replaced += WORD.findAll(was.notes.orEmpty()).map { it.value }
                    device.recipes.replace(was.copy(notes = word(), updatedAt = Instant.fromEpochMilliseconds(clock)))
                }
                4 -> one?.takeIf { it.id != device.editing?.id }?.let {
                    if (random.nextInt(3) == 0) { replaced += wordsIn(it); device.recipes.delete(it.id) }
                }
                5 -> one?.let { device.recipes.setTags(it.id, listOf("t${random.nextInt(3)}"), clock) }
                6 -> one?.let { device.recipes.logCook(it.id, clock, "c$seed-${count++}") }
                7 -> {
                    val books = device.recipes.cookbooks()
                    if (books.size < 4) device.recipes.createCookbook("k$seed-${count++}", "Book", clock)
                    else device.recipes.deleteCookbook(books.last { !it.isUnfiled }.id)
                }
                8 -> one?.let { recipe ->
                    val book = device.recipes.cookbooks().random(random)
                    device.recipes.defaultChapterOf(book.id)?.let { device.recipes.fileRecipe(recipe.id, it, clock) }
                }
                9 -> {
                    val list = device.shopping.lists().firstOrNull()?.id
                        ?: "l$seed-${count++}".also { device.shopping.createList(it, "List", clock) }
                    one?.let { device.shopping.addRecipe(list, it.id, random.nextInt(1, 9).toDouble(), clock) }
                    device.shopping.addOwnLine(list, "o$seed-${count++}", "milk", clock)
                }
                10, 11 -> if (device.editing == null) device.editing = one else {
                    replaced += WORD.findAll(device.editing!!.title).map { it.value }
                    device.saves(clock) { it.copy(title = word()) }
                }
                else -> runCatching { device.syncs(folder) }
                    .onFailure { if (it !is SyncException) throw it }
            }
        }
        folder.trouble = null
        devices.forEach { it.editing = null }

        var quiet = false
        for (round in 0 until 20) {
            val reports = devices.map { it.syncs(folder) }
            if (reports.all { it.received == 0 && it.sent == 0 && !it.incomplete }) { quiet = true; break }
        }
        assertTrue(quiet, "never settled")
        assertSame(*devices.toTypedArray())
        val left = devices.first().recipes.all().flatMap { wordsIn(it) }.toSet()
        assertEquals(emptySet(), written - replaced - left, "lost")
        devices.forEach { device ->
            device.recipes.all().forEach { recipe ->
                recipe.imagePath?.let { assertNotNull(device.pictures[it], "no picture at $it") }
                val chapter = assertNotNull(recipe.chapterId, "homeless")
                assertTrue(
                    device.recipes.cookbooks().any { book -> device.recipes.chaptersOf(book.id).any { it.id == chapter } },
                    "filed nowhere",
                )
            }
        }
    }

    private companion object {
        /** More of them with CUISSON_SYNC_ROUNDS set, after changing how things merge. */
        val ROUNDS = System.getenv("CUISSON_SYNC_ROUNDS")?.toInt() ?: 100
        val WORD = Regex("w\\d+x\\d+")
    }
}

private fun tables(device: Device): List<String> = device.driver.executeQuery(
    null, "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'",
    { cursor ->
        val names = mutableListOf<String>()
        while (cursor.next().value) names += cursor.getString(0)!!
        app.cash.sqldelight.db.QueryResult.Value(names.toList())
    }, 0,
).value

/** Every row of every table, as literals. */
internal fun Device.snapshot(): List<Pair<String, String>> = tables(this).flatMap { table ->
    val columns = driver.executeQuery(null, "SELECT name FROM pragma_table_info('$table')", { cursor ->
        val names = mutableListOf<String>()
        while (cursor.next().value) names += cursor.getString(0)!!
        app.cash.sqldelight.db.QueryResult.Value(names.toList())
    }, 0).value
    val quoted = columns.joinToString(" || ',' || ") { "quote($it)" }
    driver.executeQuery(null, "SELECT $quoted FROM $table", { cursor ->
        val rows = mutableListOf<Pair<String, String>>()
        while (cursor.next().value) rows += table to cursor.getString(0)!!
        app.cash.sqldelight.db.QueryResult.Value(rows.toList())
    }, 0).value
}

internal fun Device.load(rows: List<Pair<String, String>>) {
    tables(this).forEach { driver.execute(null, "DELETE FROM $it", 0) }
    rows.forEach { (table, values) -> driver.execute(null, "INSERT INTO $table VALUES ($values)", 0) }
}
