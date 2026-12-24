package app.cuisson.data

import app.cuisson.domain.Recipe
import app.cuisson.domain.RecipeId
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/**
 * Two and then three devices doing everything the app can do, in any order, through a folder that
 * fails, truncates, garbles and hides things, and with changes made in the middle of exchanges.
 *
 * Afterwards they all hold the same library, and nothing anybody made is gone unless somebody
 * who could see it wrote over it or deleted it.
 */
class SyncAtRandomTest {

    @Test
    fun `random use always ends the same with nothing lost`() {
        val wrong = mutableListOf<String>()
        // Every round has its own phones and its own folder, so they can run beside each other.
        val rounds = System.getenv("CUISSON_SYNC_SEEDS")?.split(',')?.flatMap { seed -> listOf(2 to seed.toInt(), 3 to seed.toInt()) }
            ?: (2..3).flatMap { size -> List(ROUNDS) { seed -> size to seed } }
        val pool = java.util.concurrent.Executors.newFixedThreadPool(6)
        val results = rounds.map { (size, seed) -> pool.submit<List<String>> {
            val found = try { once(seed, size) } catch (error: Throwable) { listOf("$error at ${error.stackTrace.firstOrNull { "LibrarySync" in "$it" || "SyncMerge" in "$it" || "SyncRecords" in "$it" }}") }
            found.map { "$size devices, seed $seed: $it" }
        } }
        results.forEach { wrong += it.get() }
        pool.shutdown()
        val kinds = wrong.groupBy { it.substringAfter(": ").take(14) }.values
        assertEquals("", kinds.joinToString("\n") { "${it.size} times, as in ${it.first()}" })
    }

    private fun once(seed: Int, size: Int): List<String> {
        val random = Random(seed); val folder = FakeFolder()
        val devices = List(size) { n ->
            val ids = Random(seed * 31 + n)
            Device("d$n").also { it.sync.newId = { ids.nextBytes(16).joinToString("") { b -> "%02x".format(b) } } }.joins(folder)
        }
        // Left open, a few thousand rounds of these fill the computer's memory.
        try { return use(seed, random, folder, devices) } finally { devices.forEach { it.driver.close() } }
    }

    private fun use(seed: Int, random: Random, folder: FakeFolder, devices: List<Device>): List<String> {
        val wrong = mutableListOf<String>()
        var count = 0; var clock = 100L
        // Walking back by hand can land on the very words that were kept as a copy.
        var walkedBack = false
        val written = mutableSetOf<String>(); val gone = mutableSetOf<String>()
        fun word() = "w${seed}x${count++}z".also { written += it }
        val W = Regex("w\\d+x\\d+z")
        fun wordsIn(r: Recipe) = W.findAll(r.title + " " + r.notes.orEmpty()).map { it.value }
        fun photo(d: Device, r: Recipe) = r.userImagePath?.let { d.pictures[it] }?.decodeToString()
        val cooks = mutableMapOf<String, String>(); val cookGone = mutableSetOf<String>(); val madeBy = mutableMapOf<String, String>()
        val lines = mutableMapOf<String, String>(); val lineGone = mutableSetOf<String>(); val deletedBy = mutableSetOf<Pair<String?, String>>()
        val photos = mutableMapOf<String, String>(); val photoGone = mutableSetOf<String>()
        val paged = mutableMapOf<String, Int>(); val unpaged = mutableSetOf<String>()
        fun act(device: Device) {
            clock += random.nextLong(-20, 40)
            val one = device.recipes.all().filter { it.id != device.editing?.id }.sortedBy { it.id.value }.randomOrNull(random)
            when (random.nextInt(24)) {
                0, 1 -> {
                    val image = if (random.nextBoolean()) "p${random.nextInt(4)}.img" else null
                    image?.let { device.pictures[it] = it.encodeToByteArray() }
                    val id = "r$seed-${count++}"
                    val pages = List(if (random.nextInt(3) == 0) 1 + random.nextInt(3) else 0) { n ->
                        app.cuisson.domain.PagePhoto(n, pagePhotoName(id, n)).also { device.pictures[it.path] = "page-$n-${random.nextInt(4)}".encodeToByteArray() }
                    }
                    if (pages.isNotEmpty()) paged[id] = pages.size
                    device.recipes.save(rec(id, word(), clock, image).copy(pagePhotos = pages))
                }
                2 -> one?.let { gone += W.findAll(it.title).map { m -> m.value }; device.recipes.replace(it.copy(title = word(), updatedAt = Instant.fromEpochMilliseconds(clock))) }
                3 -> one?.let { gone += W.findAll(it.notes.orEmpty()).map { m -> m.value }; device.recipes.replace(it.copy(notes = word(), updatedAt = Instant.fromEpochMilliseconds(clock))) }
                4 -> one?.let { if (random.nextInt(3) == 0) { gone += wordsIn(it); photo(device, it)?.let { p -> photoGone += p }
                    // Deleted by its maker before the pages were sent, so nobody else can have them.
                    if (device.syncRows().executeAsList().filter { r -> r.key.startsWith("page/${it.id.value}/") }.let { rows -> rows.isEmpty() || rows.any { r -> r.bundle == null } }) { paged -= it.id.value; unpaged += it.id.value }
                    deletedBy += device.name to it.id.value; device.recipes.delete(it.id)
                    device.pictures.keys.filter { k -> k.startsWith(it.id.value + "-") }.forEach { k -> device.pictures -= k } } }
                5 -> one?.let { device.recipes.setTags(it.id, listOf("t${random.nextInt(3)}", "T${random.nextInt(3)}"), clock) }
                6 -> one?.let { val c = "c$seed-${count++}"; cooks[c] = it.id.value; madeBy[c] = device.name; device.recipes.logCook(it.id, clock, c) }
                7 -> { val books = device.recipes.cookbooks()
                    if (books.size < 4) device.recipes.createCookbook("k$seed-${count++}", "Book", clock) else device.recipes.deleteCookbook(books.last { !it.isUnfiled }.id) }
                8 -> one?.let { r -> val ch = device.recipes.chaptersOf(device.recipes.cookbooks().random(random).id); if (ch.isNotEmpty()) device.recipes.fileRecipe(r.id, ch.random(random).id, clock) }
                9 -> { val list = device.shopping.lists().firstOrNull()?.id ?: "l$seed-${count++}".also { device.shopping.createList(it, "List", clock) }
                    one?.let { device.shopping.addRecipe(list, it.id, random.nextInt(1, 9).toDouble(), clock) } }
                10 -> device.shopping.lists().randomOrNull(random)?.let { l -> val o = "o$seed-${count++}"; lines[o] = l.id; madeBy[o] = device.name; device.shopping.addOwnLine(l.id, o, "milk", clock) }
                11 -> device.recipes.cookbooks().filter { !it.isUnfiled }.randomOrNull(random)?.let { device.recipes.addChapter("h$seed-${count++}", it.id, "Ch") }
                12 -> device.recipes.cookbooks().filter { !it.isUnfiled }.flatMap { device.recipes.chaptersOf(it.id) }.filter { !it.isDefault }.randomOrNull(random)?.let {
                    if (random.nextBoolean()) device.recipes.renameChapter(it.id, "N${count++}") else device.recipes.deleteChapter(it.id, it.cookbookId) }
                13 -> device.recipes.cookbooks().filter { !it.isUnfiled }.randomOrNull(random)?.let { device.recipes.renameCookbook(it.id, "K${count++}") }
                14 -> device.shopping.lists().randomOrNull(random)?.let { l -> when (random.nextInt(6)) {
                    0 -> { deletedBy += device.name to l.id; device.shopping.deleteList(l.id) }
                    1 -> device.shopping.renameList(l.id, "L${count++}")
                    2 -> device.shopping.archiveList(l.id, clock)
                    3 -> device.shopping.touchList(l.id, clock)
                    4 -> device.database.shoppingQueries.selectOwnItems(l.id).executeAsList().firstOrNull()?.let { lineGone += it.id; device.shopping.removeOwnLine(l.id, it.id) }
                    else -> device.shopping.view(l.id, "en")?.groups?.firstOrNull()?.items?.firstOrNull()?.let { device.shopping.setAmount(l.id, it, "a ${count++}") } } }
                15 -> one?.let { r -> device.recipes.timeline(r.id).filterIsInstance<TimelineEvent.Changed>().randomOrNull(random)?.let { gone += wordsIn(r); walkedBack = true; device.recipes.walkBack(r.id, it.id, clock) } }
                16 -> one?.let { r -> val bytes = "photo-$seed-${count++}"; photos[bytes] = r.id.value; photo(device, r)?.let { photoGone += it }
                    device.pictures.keys.filter { it.startsWith(r.id.value + "-mine") }.forEach { device.pictures -= it }
                    val path = r.id.value + "-mine-${count++}"; device.pictures[path] = bytes.encodeToByteArray(); device.recipes.setUserImage(r.id, path, clock) }
                17 -> one?.let { r -> val c = device.database.recipeQueries.cookEntriesFor(r.id.value).executeAsList().firstOrNull(); if (c != null) { if (random.nextBoolean()) { cookGone += c.id; device.recipes.deleteCook(c.id) } else device.recipes.describeCook(c.id, random.nextInt(1, 6), "n${count++}") } }
                18 -> one?.let { r -> if (r.imagePath == null) { device.pictures["late$count"] = "late$count".encodeToByteArray(); device.recipes.setImagePath(r.id, "late${count++}") } }
                19 -> one?.let { r -> if (random.nextInt(3) == 0) { paged -= r.id.value; unpaged += r.id.value; device.recipes.deletePages(r.id, clock) } }
                22, 23 -> { val open = device.editing
                    if (open == null) device.editing = one
                    else { if (random.nextInt(3) != 0) { gone += W.findAll(open.title).map { m -> m.value }; val w = word(); device.saves(clock) { it.copy(title = w) } }; device.editing = null } }
                else -> Unit
            }
        }
        folder.trouble = random
        repeat(70) {
            val device = devices.random(random)
            if (random.nextInt(4) != 0) act(device) else {
                // Small parts, with changes made here between one and the next.
                device.sync.atOnce = { if (random.nextInt(4) == 0) act(device); 1 + random.nextInt(6) }
                folder.during = if (random.nextBoolean()) { { if (random.nextInt(6) == 0) act(device) } } else null
                runCatching { device.syncs(folder, receive = random.nextInt(8) != 0) }.onFailure { if (it !is SyncException) throw it }
                folder.during = null
                device.sync.atOnce = { 3 }
            }
        }
        folder.trouble = null
        devices.forEach { it.editing = null }
        val quiet = (0 until 20).any {
            val before = folder.files.keys.toSet()
            val reports = devices.map { d -> d.syncs(folder) }
            // A list that went out in this round has not been heard by the others yet.
            folder.files.keys == before && reports.all { it.received == 0 && it.sent == 0 && !it.incomplete }
        }
        if (!quiet) return listOf("never settled") + devices.flatMap { d ->
            val rows = d.syncRows().executeAsList()
            rows.filter { it.hash != it.taken_hash }.map { row ->
                val others = devices.joinToString { o ->
                    "${o.name} " + o.syncRows().executeAsList().firstOrNull { it.key == row.key }
                }
                "stuck on ${row.key} at ${d.name}, file there: ${folder.files.containsKey("cuisson-sync/bundles/${row.bundle}")}, $others"
            }
        }
        val first = devices.first(); val all = devices.map { it.everything() }
        all.drop(1).forEach { o -> (all[0].keys + o.keys).filter { all[0][it] != o[it] }.forEach { wrong += "$it differs: ${all[0][it]} and ${o[it]}. " + devices.joinToString { d -> "${d.name} knows ${d.syncRows().executeAsList().firstOrNull { r -> r.key == it }}, has heard ${d.database.syncQueries.syncSeen(d.database.settingsQueries.selectSetting("sync_library").executeAsOneOrNull().orEmpty()).executeAsList()}" } + " folder ${folder.files.filterKeys { f -> "/devices/" in f }.map { (f, b) -> f.substringAfter("/devices/") + " holds ${b.size}" }}" } }
        val left = first.recipes.all()
        val lost = written - gone - left.flatMap { wordsIn(it) }.toSet()
        if (lost.isNotEmpty()) wrong += "words lost: $lost"
        // A phone that used something and then deleted it before ever syncing told nobody.
        val ownDoing = { maker: String?, thing: String -> (maker to thing) in deletedBy }
        // Of two photos of one recipe the later stays, so what matters is that there is one.
        val lostPhotos = photos.filter { (it, recipe) -> it !in photoGone && left.any { r -> r.id.value == recipe && r.userImagePath == null } }
        if (lostPhotos.isNotEmpty()) wrong += "photo lost: $lostPhotos"
        devices.forEach { d -> d.recipes.all().forEach { r ->
            if (r.imagePath != null && d.pictures[r.imagePath!!] == null) wrong += "publisher file missing"
            if (r.pagePhotos.any { d.pictures[it.path] == null }) wrong += "page file missing"
            if (r.id.value !in unpaged && r.pagePhotos.size != (paged[r.id.value] ?: r.pagePhotos.size)) wrong += "page lost: ${r.id} has ${r.pagePhotos.size} of ${paged[r.id.value]}"
            if (r.userImagePath != null && d.pictures[r.userImagePath!!] == null) wrong += "own file missing"
            if (d.recipes.cookbooks().none { k -> d.recipes.chaptersOf(k.id).any { it.id == r.chapterId } }) wrong += "filed nowhere"
        } }
        val ids = left.map { it.id.value }.toSet()
        val haveCooks = first.database.recipeQueries.selectAllCookEntries().executeAsList().map { it.id }.toSet()
        cooks.filter { (c, r) -> r in ids && c !in haveCooks && c !in cookGone && !ownDoing(madeBy[c], r) }.let { m -> if (m.isNotEmpty()) wrong += "cooking lost: $m" }
        val haveLines = first.database.shoppingQueries.selectAllOwnItems().executeAsList().map { it.id }.toSet()
        val lists = first.shopping.lists().map { it.id }.toSet()
        lines.filter { (o, l) -> l in lists && o !in haveLines && o !in lineGone && !ownDoing(madeBy[o], l) }.let { m -> if (m.isNotEmpty()) wrong += "line lost: $m" }
        val copies = left.filter { it.title.endsWith("(copy)") }.groupBy { Triple(it.title, it.notes, it.userImagePath?.let { p -> first.pictures[p]?.decodeToString() }) }.filter { it.value.size > 1 }
        if (copies.isNotEmpty()) wrong += "same copy twice: ${copies.keys}"
        if (!walkedBack) left.filter { it.title.endsWith("(copy)") }.forEach { c -> if (left.any { it.id != c.id && it.title + " (copy)" == c.title && it.notes == c.notes && it.ingredients.map { i -> i.text } == c.ingredients.map { i -> i.text } && photo(first, it) == photo(first, c) }) { wrong += "a copy that says the same as the original: ${c.title}" } }
        return wrong
    }

    private companion object {
        /** More of them with CUISSON_SYNC_ROUNDS set, after changing how things merge. CUISSON_SYNC_SEEDS runs only those. */
        val ROUNDS = System.getenv("CUISSON_SYNC_ROUNDS")?.toInt() ?: 100
    }
}
