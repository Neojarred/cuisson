package app.cuisson.data

import app.cuisson.data.db.CuissonDatabase
import app.cuisson.domain.Recipe
import app.cuisson.domain.RecipeId
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
class SyncThirdReviewMergeTest {
    private val folder = FakeFolder()
    private val r1 = RecipeId("r1")

    private fun named(first: Char): Device {
        var n = 0
        return Device("$first").also { d -> d.sync.newId = { "$first".repeat(31) + (n++ % 16).toString(16) } }.joins(folder)
    }

    private fun settle(vararg d: Device) {
        repeat(15) { val r = d.map { it.syncs(folder) }; if (r.all { it.received == 0 && it.sent == 0 && !it.incomplete }) return }
        error("never settled")
    }

    /** settle() stops early after a deletion, since a deletion sends no bundle and reports sent=0. */
    private fun rounds(vararg d: Device) = repeat(4) { d.forEach { it.syncs(folder) } }

    private fun Device.edits(id: String, at: Long, change: (Recipe) -> Recipe) =
        recipes.replace(change(recipes.find(RecipeId(id))!!).copy(updatedAt = Instant.fromEpochMilliseconds(at)))

    private fun Device.row(key: String) = syncRows().executeAsList().singleOrNull { it.key == key }
        ?.let { "h=${it.hash.take(6)} b=${it.bundle?.take(6)} v=${it.vector} u=${it.used} g=${it.gone} gu=${it.gone_used} t=${it.taken_hash.take(6)} l=${it.local_hash.take(6)}" }

    @Test
    fun deletingATaggedRecipeElsewhereHolds() {
        val a = named('a'); val b = named('b')
        a.recipes.save(rec("r1", "Soup")); settle(a, b)
        a.recipes.setTags(r1, listOf("x"), 5); settle(a, b)
        b.recipes.delete(r1)
        b.syncs(folder)
        val afterOwn = b.titles()
        rounds(a, b)
        assertEquals(listOf(emptyList<String>(), emptyList(), emptyList()), listOf(afterOwn, a.titles(), b.titles()), "b row ${b.row("recipe/r1")}")
    }

    @Test
    fun deletingACookedRecipeWhereItWasCookedHolds() {
        val a = named('a'); val b = named('b')
        a.recipes.save(rec("r1", "Soup")); settle(a, b)
        a.recipes.logCook(r1, 5, "c1"); settle(a, b)
        a.recipes.delete(r1)
        a.syncs(folder)
        val afterOwn = a.titles()
        rounds(a, b)
        assertEquals(listOf(emptyList<String>(), emptyList(), emptyList()), listOf(afterOwn, a.titles(), b.titles()), "a row ${a.row("recipe/r1")}")
    }

    @Test
    fun deletingAListWrittenOnHolds() {
        val a = named('a'); val b = named('b')
        a.shopping.createList("l1", "Sat", 1); settle(a, b)
        b.shopping.addOwnLine("l1", "o1", "milk", 5); settle(a, b)
        a.shopping.deleteList("l1")
        a.syncs(folder)
        val afterOwn = a.shopping.lists().map { it.name }
        rounds(a, b)
        assertEquals(listOf(emptyList<String>(), emptyList(), emptyList()), listOf(afterOwn, a.shopping.lists().map { it.name }, b.shopping.lists().map { it.name }), "a row ${a.row("list/l1")}")
    }

    @Test
    fun deletingATaggedRecipeTwiceStillDoesNotHold() {
        val a = named('a'); val b = named('b')
        a.recipes.save(rec("r1", "Soup")); settle(a, b)
        a.recipes.setTags(r1, listOf("x"), 5); settle(a, b)
        repeat(3) { a.recipes.delete(r1); rounds(a, b) }
        assertEquals(listOf(emptyList<String>(), emptyList()), listOf(a.titles(), b.titles()))
    }

    @Test
    fun controlDeletingAnUntouchedRecipeHolds() {
        val a = named('a'); val b = named('b')
        a.recipes.save(rec("r1", "Soup")); a.recipes.setTags(r1, listOf("x"), 5); settle(a, b)
        b.recipes.delete(r1); rounds(a, b)
        assertEquals(listOf(emptyList<String>(), emptyList()), listOf(a.titles(), b.titles()))
    }

    private fun clash(a: Device, b: Device) {
        a.recipes.save(rec("r1", "Soup")); settle(a, b)
        a.edits("r1", 10) { it.copy(title = "Leeks") }; b.edits("r1", 20) { it.copy(title = "Cream") }
        settle(a, b)
    }

    @Test
    fun twoPhonesDeletingTheSameCopy() {
        val a = named('a'); val b = named('b'); val c = named('c')
        clash(a, b); settle(a, b, c)
        val copy = a.recipes.all().single { it.title.endsWith("(copy)") }.id
        a.recipes.delete(copy); b.recipes.delete(copy)
        rounds(a, b, c)
        assertEquals(List(3) { listOf("Cream") }, listOf(a, b, c).map { it.titles() })
    }

    @Test
    fun deletingACopyWhileAnotherEditsIt() {
        val a = named('a'); val b = named('b'); val c = named('c')
        clash(a, b); settle(a, b, c)
        val copy = a.recipes.all().single { it.title.endsWith("(copy)") }.id
        a.recipes.delete(copy); c.edits(copy.value, 40) { it.copy(title = "Leek soup") }
        settle(a, b, c)
        assertEquals(List(3) { listOf("Cream", "Leek soup") }, listOf(a, b, c).map { it.titles() })
        assertEquals(a.everything(), c.everything())
    }

    @Test
    fun copiesOfCopies() {
        val a = named('a'); val b = named('b'); val c = named('c')
        clash(a, b); settle(a, b, c)
        val copy = a.recipes.all().single { it.title.endsWith("(copy)") }.id
        a.edits(copy.value, 40) { it.copy(title = "L1") }; b.edits(copy.value, 50) { it.copy(title = "L2") }
        c.edits("r1", 60) { it.copy(title = "Cream 2") }
        settle(a, b, c)
        assertEquals(List(3) { listOf("Cream 2", "L1 (copy)", "L2") }, listOf(a, b, c).map { it.titles() })
        assertEquals(a.everything(), c.everything()); assertEquals(a.everything(), b.everything())
    }

    @Test
    fun sameClashSettledOnThreePhonesInParts() {
        val x1 = named('1'); val x2 = named('9')
        x1.recipes.save(rec("r0", "Stew")); x1.recipes.save(rec("r1", "Soup")); x1.recipes.setTags(r1, listOf("t"), 2)
        settle(x1, x2)
        x1.edits("r1", 10) { it.copy(title = "Leeks") }; x1.recipes.setTags(r1, listOf("a"), 11)
        x2.edits("r1", 20) { it.copy(title = "Cream") }; x2.recipes.setTags(r1, listOf("b"), 21)
        folder.hidden = { "/devices/9999" in it }; x1.syncs(folder)
        folder.hidden = { "/devices/1111" in it }; x2.syncs(folder)
        folder.hidden = { false }
        val c = named('5'); c.sync.atOnce = { 1 }
        c.syncs(folder); c.syncs(folder)
        c.sync.atOnce = { 200 }
        settle(x1, x2, c)
        assertEquals(List(3) { listOf("Cream", "Leeks (copy)", "Stew") }, listOf(x1, x2, c).map { it.titles() })
        assertEquals(x1.everything(), c.everything()); assertEquals(x1.everything(), x2.everything())
    }

    @Test
    fun editorOpenAcrossSeveralSyncs() {
        val a = named('a'); val b = named('b'); val c = named('c')
        a.recipes.save(rec("r1", "Soup")); settle(a, b, c)
        a.editing = a.recipes.find(r1)
        b.edits("r1", 10) { it.copy(title = "B1") }; b.syncs(folder); a.syncs(folder); c.syncs(folder)
        b.edits("r1", 11) { it.copy(title = "B2") }; b.syncs(folder); a.syncs(folder); c.syncs(folder)
        c.edits("r1", 12) { it.copy(title = "C1") }; c.syncs(folder); a.syncs(folder); b.syncs(folder)
        a.syncs(folder)
        a.saves(30) { it.copy(title = "Mine") }
        settle(a, b, c)
        assertEquals(List(3) { listOf("C1 (copy)", "Mine") }, listOf(a, b, c).map { it.titles() })
    }

    @Test
    fun tagsSettledThenClearedElsewhereLeaveANewPhoneIncomplete() {
        val x1 = named('1'); val x2 = named('2'); val d = named('9')
        x1.recipes.save(rec("r1", "Soup")); settle(x1, x2, d)
        // Two phones tag the recipe without hearing of each other, and then stay away.
        x1.recipes.setTags(r1, listOf("b"), 5); x1.syncs(folder, receive = false)
        x2.recipes.setTags(r1, listOf("c"), 6); x2.syncs(folder, receive = false)
        // A third hears both, and then takes the tags off.
        d.syncs(folder)
        val merged = d.recipes.tagsOf(r1)
        d.recipes.setTags(r1, emptyList(), 7); d.syncs(folder)
        val e = named('5')
        val reports = (1..5).map { e.syncs(folder) }
        assertEquals(listOf("b", "c"), merged)
        assertEquals(emptyList(), e.recipes.tagsOf(r1))
        assertEquals(List(5) { false }, reports.map { it.incomplete }, "e row ${e.row("tags/r1")}")
    }

    @Test
    fun tagsSettledThenClearedElsewhereLeaveAnOldPhoneIncomplete() {
        val x1 = named('1'); val x2 = named('2'); val a = named('5'); val d = named('9')
        x1.recipes.save(rec("r1", "Soup")); settle(x1, x2, a, d)
        x1.recipes.setTags(r1, listOf("b"), 5); x1.syncs(folder, receive = false)
        x2.recipes.setTags(r1, listOf("c"), 6); x2.syncs(folder, receive = false)
        d.syncs(folder)
        d.recipes.setTags(r1, emptyList(), 7); d.syncs(folder)
        val reports = (1..5).map { a.syncs(folder) }
        assertEquals(emptyList(), a.recipes.tagsOf(r1))
        assertEquals(List(5) { false }, reports.map { it.incomplete }, "a row ${a.row("tags/r1")}")
    }

    @Test
    fun aCookEntryMergedThenDeletedLeavesANewPhoneIncomplete() {
        val x1 = named('1'); val x2 = named('2'); val d = named('9')
        x1.recipes.save(rec("r1", "Soup")); x1.recipes.logCook(r1, 3, "c1"); settle(x1, x2, d)
        // Both phones sync at the same moment, so neither sees the other's list. Then they stay away.
        x1.recipes.describeCook("c1", 4, "salt"); x2.recipes.describeCook("c1", 5, "pepper")
        folder.hidden = { "/devices/2222" in it }; x1.syncs(folder)
        folder.hidden = { "/devices/1111" in it }; x2.syncs(folder)
        folder.hidden = { false }
        d.syncs(folder)
        val note = d.database.recipeQueries.selectAllCookEntries().executeAsList().single().note
        d.recipes.deleteCook("c1"); d.syncs(folder)
        val e = named('5')
        val reports = (1..5).map { e.syncs(folder) }
        assertTrue(note != null && "salt" in note && "pepper" in note, "$note")
        assertEquals(0, e.recipes.cookCount(r1))
        assertEquals(List(5) { false }, reports.map { it.incomplete })
    }

    @Test
    fun controlTheSameOnceTheTwoPhonesSyncAgain() {
        val x1 = named('1'); val x2 = named('2'); val d = named('9')
        x1.recipes.save(rec("r1", "Soup")); x1.recipes.logCook(r1, 3, "c1"); settle(x1, x2, d)
        x1.recipes.describeCook("c1", 4, "salt"); x2.recipes.describeCook("c1", 5, "pepper")
        folder.hidden = { "/devices/2222" in it }; x1.syncs(folder)
        folder.hidden = { "/devices/1111" in it }; x2.syncs(folder)
        folder.hidden = { false }
        d.syncs(folder)
        d.recipes.deleteCook("c1"); d.syncs(folder)
        x1.syncs(folder); x2.syncs(folder)
        val e = named('5')
        val reports = (1..5).map { e.syncs(folder) }
        assertEquals(0, e.recipes.cookCount(r1))
        assertEquals(List(5) { false }, reports.map { it.incomplete })
    }

    @Test
    fun aCookEntryMergedThenDeletedNeverFinishesAnywhere() {
        val x1 = named('1'); val x2 = named('2'); val d = named('9')
        x1.recipes.save(rec("r1", "Soup")); x1.recipes.logCook(r1, 3, "c1"); settle(x1, x2, d)
        x1.recipes.describeCook("c1", 4, "salt"); x2.recipes.describeCook("c1", 5, "pepper")
        // The two phones sync at the same moment, so neither sees the other's list yet.
        folder.hidden = { "/devices/2222" in it }; x1.syncs(folder)
        folder.hidden = { "/devices/1111" in it }; x2.syncs(folder)
        folder.hidden = { false }
        d.syncs(folder)
        d.recipes.deleteCook("c1"); d.syncs(folder)
        val last = (1..10).map { listOf(x1, x2, d).map { it.syncs(folder).incomplete } }.last()
        println("PROBE rows x1 ${x1.row("cook/r1/c1")} | x2 ${x2.row("cook/r1/c1")} | d ${d.row("cook/r1/c1")}")
        assertEquals(listOf(0, 0, 0), listOf(x1, x2, d).map { it.recipes.cookCount(r1) })
        assertEquals(listOf(false, false, false), last, "after ten rounds")
    }

    @Test
    fun tagsMergedThenClearedNeverFinishAnywhere() {
        val x1 = named('1'); val x2 = named('2'); val d = named('9')
        x1.recipes.save(rec("r1", "Soup")); settle(x1, x2, d)
        x1.recipes.setTags(r1, listOf("b"), 5); x2.recipes.setTags(r1, listOf("c"), 6)
        folder.hidden = { "/devices/2222" in it }; x1.syncs(folder)
        folder.hidden = { "/devices/1111" in it }; x2.syncs(folder)
        folder.hidden = { false }
        d.syncs(folder)
        d.recipes.setTags(r1, emptyList(), 7); d.syncs(folder)
        val last = (1..10).map { listOf(x1, x2, d).map { it.syncs(folder).incomplete } }.last()
        assertEquals(listOf(emptyList<String>(), emptyList(), emptyList()), listOf(x1, x2, d).map { it.recipes.tagsOf(r1) })
        assertEquals(listOf(false, false, false), last, "after ten rounds")
    }

    private fun Device.photo() = recipes.find(r1)?.userImagePath?.let { pictures[it]?.toList() }

    @Test
    fun contentlessPhotoThenALaterRealOneFromAThirdPhone() {
        val a = named('a'); val b = named('b'); val c = named('c')
        a.recipes.save(rec("r1", "Soup")); a.pictures["p1"] = byteArrayOf(1); a.recipes.setUserImage(r1, "p1", 2); settle(a, b, c)
        folder.largest = 100; folder.largestApplies = { "/pictures/" in it }
        a.pictures["big"] = ByteArray(500) { it.toByte() }; a.recipes.setUserImage(r1, "big", 50); a.syncs(folder)
        b.syncs(folder)
        b.pictures["p3"] = byteArrayOf(3); b.recipes.setUserImage(r1, "p3", 60); b.syncs(folder)
        rounds(a, b, c)
        assertEquals(List(3) { listOf<Byte>(3) }, listOf(a, b, c).map { it.photo() })
        assertEquals(a.everything(), c.everything())
    }

    @Test
    fun contentlessPhotoMeetsARemovalThenANewOne() {
        val a = named('a'); val b = named('b'); val c = named('c')
        a.recipes.save(rec("r1", "Soup")); a.pictures["p1"] = byteArrayOf(1); a.recipes.setUserImage(r1, "p1", 2); settle(a, b, c)
        folder.largest = 100; folder.largestApplies = { "/pictures/" in it }
        a.pictures["big"] = ByteArray(500) { it.toByte() }; a.recipes.setUserImage(r1, "big", 50); a.syncs(folder)
        c.syncs(folder); c.recipes.setUserImage(r1, null, 55); c.syncs(folder)
        b.syncs(folder); b.pictures["p3"] = byteArrayOf(3); b.recipes.setUserImage(r1, "p3", 60); b.syncs(folder)
        rounds(a, b, c)
        assertEquals(List(3) { listOf<Byte>(3) }, listOf(a, b, c).map { it.photo() })
        assertEquals(a.everything(), c.everything()); assertEquals(b.everything(), c.everything())
    }

    @Test
    fun contentlessPhotoRemovedWhereItWasTaken() {
        val a = named('a'); val b = named('b')
        a.recipes.save(rec("r1", "Soup")); a.pictures["p1"] = byteArrayOf(1); a.recipes.setUserImage(r1, "p1", 2); settle(a, b)
        folder.largest = 100; folder.largestApplies = { "/pictures/" in it }
        a.pictures["big"] = ByteArray(500) { it.toByte() }; a.recipes.setUserImage(r1, "big", 50); a.syncs(folder)
        b.syncs(folder)
        a.recipes.setUserImage(r1, null, 60); a.syncs(folder)
        rounds(a, b)
        assertEquals(listOf(null, null), listOf(a.photo(), b.photo()))
        assertEquals(a.everything(), b.everything())
    }
}

/** Delegates, counts, and can give wrong bytes for chosen reads. */
internal class CountingFolder(val inner: FakeFolder) : SyncFolder by inner {
    var reads = 0; var readBytes = 0L; var writes = 0; var writeBytes = 0L; var lists = 0; var deletes = 0
    val written = mutableListOf<String>()
    /** Reads of matching paths come back with one byte changed. */
    var garble: (String) -> Boolean = { false }
    fun reset() { reads = 0; readBytes = 0; writes = 0; writeBytes = 0; lists = 0; deletes = 0; written.clear() }
    override suspend fun list(path: String): List<RemoteFile>? { lists++; return inner.list(path) }
    override suspend fun read(path: String): ByteArray? {
        reads++
        val bytes = inner.read(path) ?: return null
        readBytes += bytes.size
        if (garble(path) && bytes.isNotEmpty()) return bytes.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        return bytes
    }
    override suspend fun write(path: String, bytes: ByteArray) { writes++; writeBytes += bytes.size; written += path; inner.write(path, bytes) }
    override suspend fun delete(path: String) { deletes++; inner.delete(path) }
    fun summary() = "lists=$lists reads=$reads (${readBytes / 1024} KB) writes=$writes (${writeBytes / 1024} KB) deletes=$deletes"
}

class SyncThirdReviewPagesTest {
    private fun Device.id() = database.settingsQueries.selectSetting("sync_device").executeAsOne()
    private fun Device.setting(name: String) = database.settingsQueries.selectSetting(name).executeAsOneOrNull()
    /** Names noted in a setting, each kept with when it was noted. */
    private fun Device.names(name: String): List<String> = setting(name)?.let {
        SyncRecords.JSON.decodeFromString(kotlinx.serialization.builtins.MapSerializer(String.serializer(), Long.serializer()), it).keys.sorted()
    }.orEmpty()

    private fun settle(f: SyncFolder, vararg d: Device) {
        repeat(30) { val r = d.map { it.syncs(f) }; if (r.all { it.received == 0 && it.sent == 0 && !it.incomplete }) return }
        error("never settled")
    }

    private fun Device.edits(id: String, at: Long, change: (app.cuisson.domain.Recipe) -> app.cuisson.domain.Recipe) =
        recipes.replace(change(recipes.find(RecipeId(id))!!).copy(updatedAt = Instant.fromEpochMilliseconds(at)))

    private fun fill(d: Device, n: Int) {
        d.recipes.saveAll((0 until n).map { rec("r$it", "Soupe $it") })
        (0 until n).forEach { i ->
            if (i % 2 == 0) d.recipes.setTags(RecipeId("r$i"), listOf("t$i"), 4)
            if (i % 3 == 0) d.recipes.logCook(RecipeId("r$i"), 5, "c$i")
        }
    }

    @Test
    fun measureTwoThousandRecipes() {
        val raw = FakeFolder(); val f = CountingFolder(raw)
        val a = Device("a").joins(f); val b = Device("b").joins(f)
        fill(a, 2000)
        f.reset(); a.syncs(f); println("PROBE3 first send a: ${f.summary()}")
        f.reset(); settle(f, a, b); println("PROBE3 settle a b: ${f.summary()}")
        val pages = raw.files.filterKeys { "/p-" in it }.values.map { it.size }
        val heads = raw.files.filterKeys { Regex("/[0-9]{10}-").containsMatchIn(it) }.values.map { it.size }
        println("PROBE3 records=${a.syncRows().executeAsList().size} pages=${pages.size} largest page=${pages.max()} heads=$heads bundles=${raw.files.keys.count { "/bundles/" in it }}")
        f.reset(); a.syncs(f); println("PROBE3 quiet a: ${f.summary()}")
        f.reset(); b.syncs(f); println("PROBE3 quiet b: ${f.summary()}")
        a.edits("r7", 99) { it.copy(title = "Better") }
        f.reset(); a.syncs(f); println("PROBE3 one edit a: ${f.summary()} ${f.written}")
        f.reset(); b.syncs(f); println("PROBE3 one edit b: ${f.summary()}")
        f.reset(); a.syncs(f); println("PROBE3 after a: ${f.summary()} ${f.written}")
        f.reset(); b.syncs(f); println("PROBE3 after b: ${f.summary()} ${f.written}")
        assertTrue("Better" in b.titles())
    }

    /**
     * A reader misses one page of another device's newest list, and that device writes twice more
     * before the reader's next sync, so the page is never read again. Its name stays in the
     * reader's broken list for good.
     */
    private fun staleBroken(w: Device, r: Device, f: CountingFolder, times: Int) {
        val wId = w.id()
        var at = 1000L
        repeat(times) {
            w.edits("r0", at++) { it.copy(title = "Soup $at") }; w.syncs(f)
            f.garble = { "/devices/$wId/p-" in it }
            r.syncs(f)
            f.garble = { false }
            w.edits("r0", at++) { it.copy(title = "Soup $at") }; w.syncs(f)
            w.edits("r0", at++) { it.copy(title = "Soup $at") }; w.syncs(f)
            r.syncs(f)
        }
    }

    private fun damagedNewBundle(stale: Int): Pair<List<String>, Int> {
        val raw = FakeFolder(); raw.sizesHidden = true
        val f = CountingFolder(raw)
        val w = Device("w").joins(f); val r = Device("r").joins(f)
        w.recipes.save(rec("r0", "Soup")); settle(f, w, r)
        staleBroken(w, r, f, stale)
        val broken = r.names("sync_broken")
        println("PROBE3 stale broken on r after $stale: ${broken.size}")
        // The NAS damages a bundle after it was written whole; the listing gives no sizes.
        val before = raw.files.keys.filter { "/bundles/" in it }.toSet()
        w.recipes.save(rec("new", "Last one")); w.syncs(f)
        val bundle = raw.files.keys.single { "/bundles/" in it && it !in before }
        raw.files[bundle] = raw.files.getValue(bundle).copyOf(10)
        val reports = (1..8).map { r.syncs(f).incomplete.also { w.syncs(f) } }
        val name = bundle.substringAfterLast('/')
        println("PROBE3 incomplete $reports damaged named in r's broken: ${name in r.names("sync_broken")} smallest kept ${r.names("sync_broken").firstOrNull()?.take(12)}")
        return r.titles() to broken.size
    }

    @Test
    fun damagedBundleIsSentAgainWithFewStaleBrokenNames() {
        val (titles, _) = damagedNewBundle(3)
        assertTrue("Last one" in titles, "$titles")
    }

    @Test
    fun damagedBundleIsSentAgainAfterManyStaleBrokenNames() {
        val (titles, stale) = damagedNewBundle(540)
        assertTrue("Last one" in titles, "$titles with $stale stale broken names")
    }

    /**
     * A bundle is damaged on a server that gives no sizes. The device that has its records hears
     * of it and sends them again, together with something new it has to send anyway, so under
     * another name. The reader still believes the old name is there.
     */
    @Test
    fun aDamagedBundleSentAgainUnderAnotherNameArrives() {
        val raw = FakeFolder(); raw.sizesHidden = true
        val w = Device("w").joins(raw); val r = Device("r").joins(raw)
        w.recipes.save(rec("r1", "Soup")); w.syncs(raw)
        val bundle = raw.files.keys.single { "/bundles/" in it }
        raw.files[bundle] = raw.files.getValue(bundle).copyOf(10)
        println("PROBE3 r first ${r.syncs(raw)}")
        w.recipes.save(rec("r2", "Stew"))
        val reports = (1..8).map { w.syncs(raw); r.syncs(raw) }
        println("PROBE3 bundles ${raw.files.keys.filter { "/bundles/" in it }.map { it.substringAfterLast('/') to raw.files.getValue(it).size }}")
        println("PROBE3 r rows ${r.syncRows().executeAsList().map { it.key to it.bundle?.take(8) }}")
        assertEquals(listOf("Soup", "Stew"), r.titles(), "incomplete ${reports.map { it.incomplete }}")
    }

    /** The same, with the reader having heard of the records only after the damage was reported. */
    @Test
    fun aDamagedBundleSentAgainUnderAnotherNameAfterAnEdit() {
        val raw = FakeFolder(); raw.sizesHidden = true
        val w = Device("w").joins(raw); val r = Device("r").joins(raw)
        w.recipes.save(rec("r1", "Soup")); w.recipes.save(rec("r2", "Stew")); w.syncs(raw)
        val bundle = raw.files.keys.single { "/bundles/" in it }
        raw.files[bundle] = raw.files.getValue(bundle).copyOf(10)
        w.edits("r2", 50) { it.copy(title = "Better stew") }; w.syncs(raw)
        val reports = (1..8).map { r.syncs(raw).also { w.syncs(raw) } }
        assertEquals(listOf("Better stew", "Soup"), r.titles(), "incomplete ${reports.map { it.incomplete }}")
    }

    /** Right length and wrong contents, on a server that does give sizes. */
    @Test
    fun aBundleDamagedInPlaceSentAgainUnderAnotherNameArrives() {
        val raw = FakeFolder()
        val w = Device("w").joins(raw); val r = Device("r").joins(raw)
        w.recipes.save(rec("r1", "Soup")); w.syncs(raw)
        val bundle = raw.files.keys.single { "/bundles/" in it }
        raw.files[bundle] = ByteArray(raw.files.getValue(bundle).size)
        r.syncs(raw)
        w.recipes.save(rec("r2", "Stew"))
        val reports = (1..8).map { w.syncs(raw); r.syncs(raw) }
        val whole = raw.files.filter { (k, v) -> "/bundles/" in k && k.substringAfterLast('/').removeSuffix(".json") == "${Sha256.hex(v)}-${v.size}" }
        println("PROBE3 in place: whole bundles holding Soup ${whole.count { String(it.value).contains("Soup") }}, r rows ${r.syncRows().executeAsList().map { it.key to it.bundle?.take(8) }}")
        assertEquals(listOf("Soup", "Stew"), r.titles(), "incomplete ${reports.map { it.incomplete }}")
    }


    /** The number of pages doubles while a reader takes the library in parts and misreads a page. */
    @Test
    fun pagesDoublingWhileAReaderTakesInParts() {
        val raw = FakeFolder(); val f = CountingFolder(raw)
        val w = Device("w").joins(f); val r = Device("r").joins(f)
        w.recipes.saveAll((0 until 495).map { rec("r$it", "S$it") })
        settle(f, w, r)
        val wId = w.id()
        w.recipes.saveAll((495 until 530).map { rec("r$it", "S$it") }); w.edits("r3", 77) { it.copy(title = "Changed") }; w.syncs(f)
        println("PROBE3 doubling: w pages ${raw.files.keys.count { "/devices/$wId/p-" in it }}")
        var once = true
        f.garble = { p -> "/devices/$wId/p-" in p && once.also { once = false } }
        r.sync.atOnce = { 7 }
        r.syncs(f); f.garble = { false }
        w.recipes.saveAll((530 until 540).map { rec("r$it", "S$it") }); w.syncs(f)
        settle(f, w, r)
        assertEquals(w.titles(), r.titles())
        assertEquals(w.everything(), r.everything())
    }
}

class SyncThirdReviewLibraryTest {
    private fun settle(f: FakeFolder, vararg d: Device) {
        repeat(12) { val r = d.map { it.syncs(f) }; if (r.all { it.received == 0 && it.sent == 0 && !it.incomplete }) return }
        error("never settled")
    }

    private fun Device.edits(id: String, at: Long, change: (Recipe) -> Recipe) =
        recipes.replace(change(recipes.find(RecipeId(id))!!).copy(updatedAt = Instant.fromEpochMilliseconds(at)))

    private fun lib(d: Device) = d.database.settingsQueries.selectSetting("sync_library").executeAsOneOrNull()

    private fun awayAndBack(extraMarker: Boolean): List<String> {
        val f = FakeFolder()
        val a = Device("a").joins(f)
        val b = Device("b").joins(f)
        a.recipes.save(rec("r1", "Soup")); a.recipes.save(rec("r2", "Stew"))
        settle(f, a, b)
        // A second marker, as two devices starting at once leave, sorting before the one in use.
        if (extraMarker) f.files["cuisson-sync/library-1-" + "0".repeat(32)] = byteArrayOf(1)
        val before = lib(a)
        // The phone goes to another folder for a while.
        val g = FakeFolder()
        a.joins(g); a.syncs(g)
        // Meanwhile on the first folder.
        b.recipes.delete(RecipeId("r1"))
        b.edits("r2", 10) { it.copy(title = "Better stew") }
        b.syncs(f)
        a.joins(f)
        println("library before ${before} after ${lib(a)} rows ${a.syncRows().executeAsList().size}")
        settle(f, a, b)
        return b.titles()
    }

    @Test
    fun `back to a folder with one marker after another folder`() {
        assertEquals(listOf("Better stew"), awayAndBack(false))
    }

    @Test
    fun `back to a folder with two markers after another folder`() {
        assertEquals(listOf("Better stew"), awayAndBack(true))
    }

    /** Verifier's control: restoring the same Export File on the phone that deleted and edited gives the same result, by design. */
    @Test
    fun `restoring the old Export File on the deleting phone itself brings the same back`() {
        val f = FakeFolder()
        val a = Device("a").joins(f)
        val b = Device("b").joins(f)
        a.recipes.save(rec("r1", "Soup")); a.recipes.save(rec("r2", "Stew"))
        settle(f, a, b)
        val zip = LibraryExport(a.database, a.recipes).export("t", 5) { a.pictures[it] }
        b.recipes.delete(RecipeId("r1"))
        b.edits("r2", 10) { it.copy(title = "Better stew") }
        settle(f, a, b)
        LibraryExport(b.database, b.recipes).restore(zip, { b.pictures[it] }) { id, bytes -> "$id.img".also { b.pictures[it] = bytes } }
        println("VERIFY restore on b: ${b.titles()}")
        val t = b.titles()
        assertTrue("Soup" in t && "Better stew" in t && t.size == 3, "$t")
    }

    private fun columns(driver: JdbcSqliteDriver, table: String): List<String> = driver.executeQuery(
        null, "SELECT name || ' ' || type || ' ' || \"notnull\" || ' ' || ifnull(dflt_value,'') || ' ' || pk FROM pragma_table_info('$table')", { cursor ->
            val names = mutableListOf<String>()
            while (cursor.next().value) names += cursor.getString(0)!!
            app.cash.sqldelight.db.QueryResult.Value(names.toList())
        }, 0,
    ).value

    private fun index(driver: JdbcSqliteDriver): List<String> = driver.executeQuery(
        null, "SELECT name FROM sqlite_master WHERE type = 'index' AND name NOT LIKE 'sqlite_%' ORDER BY name", { cursor ->
            val names = mutableListOf<String>()
            while (cursor.next().value) names += cursor.getString(0)!!
            app.cash.sqldelight.db.QueryResult.Value(names.toList())
        }, 0,
    ).value

    @Test
    fun `fresh and migrated sync tables agree`() {
        val fresh = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { CuissonDatabase.Schema.create(it) }
        val fromNine = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        // Built at version 9 by migrating from 1, then on to now.
        listOf(
            "CREATE TABLE recipe (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, source_kind TEXT NOT NULL, source_url TEXT, source_name TEXT, servings_count REAL, servings_unit TEXT, prep_minutes INTEGER, cook_minutes INTEGER, total_minutes INTEGER, notes TEXT, image_path TEXT, language TEXT NOT NULL DEFAULT 'en', extraction_tier TEXT NOT NULL, extraction_conf REAL NOT NULL DEFAULT 0.0, needs_review INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)",
            "CREATE TABLE ingredient_line (id TEXT NOT NULL PRIMARY KEY, recipe_id TEXT NOT NULL, position INTEGER NOT NULL, raw_text TEXT NOT NULL, group_label TEXT, quantity_min REAL, quantity_max REAL, unit_canonical TEXT, unit_system TEXT, unit_alt_canonical TEXT, unit_alt_system TEXT, item_text TEXT, preparation TEXT, optional INTEGER NOT NULL DEFAULT 0, canonical_item_id TEXT, parse_confidence REAL NOT NULL DEFAULT 0.0)",
            "CREATE TABLE step (id TEXT NOT NULL PRIMARY KEY, recipe_id TEXT NOT NULL, position INTEGER NOT NULL, text TEXT NOT NULL, duration_seconds INTEGER, unresolved_refs TEXT)",
        ).forEach { fromNine.execute(null, it, 0) }
        CuissonDatabase.Schema.migrate(fromNine, 1L, CuissonDatabase.Schema.version)
        listOf("sync_record", "sync_seen", "sync_picture").forEach {
            assertEquals(columns(fresh, it), columns(fromNine, it), it)
        }
        assertEquals(index(fresh).filter { it.startsWith("sync") }, index(fromNine).filter { it.startsWith("sync") })
    }
}
