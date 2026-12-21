package app.cuisson.data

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
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking



class SyncProbeMergeTest {
    private val r1 = RecipeId("r1")
    private val r2 = RecipeId("r2")

    private fun settle(f: FakeFolder, vararg d: Device) {
        repeat(12) { val r = d.map { it.syncs(f) }; if (r.all { it.received == 0 && it.sent == 0 && !it.incomplete }) return }
        error("never settled")
    }

    private fun Device.edits(id: String, at: Long, change: (Recipe) -> Recipe) =
        recipes.replace(change(recipes.find(RecipeId(id))!!).copy(updatedAt = Instant.fromEpochMilliseconds(at)))

    /** A device whose id sorts by [first]. */
    private fun named(f: FakeFolder, first: Char): Device {
        var n = 0
        return Device("$first").also { d -> d.sync.newId = { "$first".repeat(31) + (n++ % 16).toString(16) } }.joins(f)
    }

    private fun Device.id() = database.settingsQueries.selectSetting("sync_device").executeAsOne()

    // 1. A replacement photo too large for the server.

    @Test
    fun largeNewPhotoIsNotReplacedByTheOlderOne() {
        val lostFor = (0 until 8).filter { n ->
            val f = FakeFolder(); val a = Device("a").joins(f); val b = Device("b").joins(f)
            a.recipes.save(rec("r1", "Soup")); a.pictures["old"] = byteArrayOf(1, 2); a.recipes.setUserImage(r1, "old", 2)
            settle(f, a, b)
            f.largest = 100; f.largestApplies = { "/pictures/" in it }
            val big = ByteArray(500 + n) { (it * 7 + n).toByte() }
            a.pictures["new$n"] = big; a.recipes.setUserImage(r1, "new$n", 50)
            repeat(3) { a.syncs(f); b.syncs(f) }
            !big.contentEquals(a.pictures[a.recipes.find(r1)!!.userImagePath])
        }
        assertEquals(emptyList(), lostFor, "the newer own photo was replaced on the phone that took it")
    }

    @Test
    fun laterLargePhotoLosesToEarlierSmallOne() {
        val f = FakeFolder(); val a = Device("a").joins(f); val b = Device("b").joins(f)
        a.recipes.save(rec("r1", "Soup")); settle(f, a, b)
        f.largest = 100; f.largestApplies = { "/pictures/" in it }
        val big = ByteArray(500) { it.toByte() }
        b.pictures["small"] = byteArrayOf(4); b.recipes.setUserImage(r1, "small", 10)
        a.pictures["big"] = big; a.recipes.setUserImage(r1, "big", 50)
        repeat(3) { a.syncs(f); b.syncs(f) }
        assertContentEquals(big, a.pictures[a.recipes.find(r1)!!.userImagePath], "later photo on a")
    }

    // 2. A union of tags that could not be written in the same part.

    @Test
    fun twoTagsMadeAtOnceSurviveALargeArrivalElsewhere() {
        val f = FakeFolder()
        val b = named(f, '2'); val c = named(f, '9')
        b.recipes.save(rec("r1", "Soup")); b.recipes.save(rec("r2", "Stew")); settle(f, b, c)
        b.recipes.setTags(r2, listOf("x"), 5); c.recipes.setTags(r2, listOf("y"), 6)
        b.syncs(f)
        val bId = b.id()
        f.hidden = { "/devices/$bId/" in it }; c.syncs(f); f.hidden = { false }
        val d = named(f, '5'); d.sync.atOnce = { 1 }; d.syncs(f); d.sync.atOnce = { 200 }
        settle(f, b, c, d)
        val tags = listOf(b, c, d).map { it.name to it.recipes.tagsOf(r2) }
        assertEquals(listOf("2" to listOf("x", "y"), "9" to listOf("x", "y"), "5" to listOf("x", "y")), tags)
    }

    @Test
    fun twoNotesOnOneCookEntrySurviveALargeArrivalElsewhere() {
        val f = FakeFolder()
        val b = named(f, '2'); val c = named(f, '9')
        b.recipes.save(rec("r1", "Soup")); b.recipes.save(rec("r2", "Stew")); b.recipes.logCook(r2, 3, "c1"); settle(f, b, c)
        b.recipes.describeCook("c1", 4, "salt"); c.recipes.describeCook("c1", 5, "pepper")
        b.syncs(f)
        val bId = b.id()
        f.hidden = { "/devices/$bId/" in it }; c.syncs(f); f.hidden = { false }
        val d = named(f, '5'); d.sync.atOnce = { 1 }; d.syncs(f); d.sync.atOnce = { 200 }
        settle(f, b, c, d)
        val notes = listOf(b, c, d).map { dev -> dev.name to dev.database.recipeQueries.selectAllCookEntries().executeAsList().single().note }
        notes.forEach { (n, note) -> assertTrue(note != null && "salt" in note && "pepper" in note, "$notes on $n") }
    }

    // 3. Copies made on two devices.

    @Test
    fun aCopyDeletedWhereItWasMadeStaysDeleted() {
        val f = FakeFolder()
        val a = named(f, '1'); val b = named(f, '3'); val c = named(f, '7')
        a.recipes.save(rec("r1", "Soup")); settle(f, a, b, c)
        a.edits("r1", 10) { it.copy(title = "Soup with leeks") }; b.edits("r1", 20) { it.copy(title = "Soup with cream") }
        a.syncs(f)
        val aId = a.id()
        // The two phones sync at the same moment, so neither sees the other's list yet.
        f.hidden = { "/devices/$aId/" in it }; b.syncs(f); f.hidden = { false }
        c.syncs(f)
        val copy = c.recipes.all().single { it.title.endsWith("(copy)") }
        c.recipes.delete(copy.id); c.syncs(f)
        settle(f, a, b, c)
        assertEquals(listOf(listOf("Soup with cream"), listOf("Soup with cream"), listOf("Soup with cream")), listOf(a, b, c).map { it.titles() })
    }

    @Test
    fun aCopyRenamedWhereItWasMadeIsNotCopiedAgain() {
        val f = FakeFolder()
        val a = named(f, '1'); val b = named(f, '3'); val c = named(f, '7')
        a.recipes.save(rec("r1", "Soup")); settle(f, a, b, c)
        a.edits("r1", 10) { it.copy(title = "Soup with leeks") }; b.edits("r1", 20) { it.copy(title = "Soup with cream") }
        a.syncs(f)
        val aId = a.id()
        f.hidden = { "/devices/$aId/" in it }; b.syncs(f); f.hidden = { false }
        c.syncs(f)
        val copy = c.recipes.all().single { it.title.endsWith("(copy)") }
        c.edits(copy.id.value, 30) { it.copy(title = "Leek soup") }; c.syncs(f)
        settle(f, a, b, c)
        assertEquals(listOf("Leek soup", "Soup with cream"), a.titles())
    }

    // 4. A use whose record never arrived.

    @Test
    fun aDeletionDoesNotCoverACookingRecordThatNeverArrived() {
        val f = FakeFolder(); val a = Device("a").joins(f); val b = Device("b").joins(f)
        a.recipes.save(rec("r1", "Soup")); settle(f, a, b)
        val before = f.files.keys.filter { "/bundles/" in it }.toSet()
        b.recipes.logCook(r1, 5, "c1"); b.syncs(f)
        val path = f.files.keys.filter { "/bundles/" in it }.single { it !in before }
        val bytes = f.files.getValue(path); f.files[path] = ByteArray(bytes.size)
        assertTrue(a.syncs(f).incomplete)
        assertEquals(0, a.recipes.cookCount(r1))
        a.recipes.delete(r1); a.syncs(f)
        f.files[path] = bytes
        settle(f, a, b)
        assertEquals(listOf("Soup") to 1, b.titles() to b.recipes.cookCount(r1))
    }

    @Test
    fun aDeletionDoesNotCoverAPhotoThatNeverArrived() {
        val f = FakeFolder(); val a = Device("a").joins(f); val b = Device("b").joins(f)
        a.recipes.save(rec("r1", "Soup")); settle(f, a, b)
        f.largest = 100; f.largestApplies = { "/pictures/" in it }
        val big = ByteArray(500) { it.toByte() }
        b.pictures["mine"] = big; b.recipes.setUserImage(r1, "mine", 9); b.syncs(f)
        a.syncs(f)
        assertEquals(null, a.recipes.find(r1)!!.userImagePath)
        a.recipes.delete(r1)
        repeat(3) { a.syncs(f); b.syncs(f) }
        assertEquals(listOf("Soup"), b.titles())
    }

    // 5. What should hold.

    @Test
    fun everythingHangingOffARecipeComesBackWithIt() {
        val f = FakeFolder(); val a = Device("a").joins(f); val b = Device("b").joins(f)
        a.recipes.createCookbook("k", "Winter", 1); a.recipes.addChapter("ch", "k", "Soups")
        a.recipes.save(rec("r1", "Soup", ch = "ch")); a.pictures["p"] = byteArrayOf(1, 2, 3); a.recipes.setImagePath(r1, "p")
        a.pictures["m"] = byteArrayOf(4); a.recipes.setUserImage(r1, "m", 2); a.recipes.setTags(r1, listOf("t"), 3)
        a.recipes.logCook(r1, 4, "c1"); a.edits("r1", 5) { it.copy(notes = "thyme") }
        a.shopping.createList("l1", "Sat", 6); a.shopping.addRecipe("l1", r1, 8.0, 7); a.shopping.addOwnLine("l1", "o1", "milk", 8)
        settle(f, a, b)
        val whole = a.everything()
        a.recipes.delete(r1); a.syncs(f)
        b.recipes.logCook(r1, 9, "c2")
        settle(f, a, b)
        val now = a.everything()
        assertEquals(whole.keys + "cook/r1/c2", now.keys)
        whole.forEach { (k, v) -> assertEquals(v, now[k], k) }
        assertEquals(a.everything(), b.everything())
    }

    @Test
    fun aListDeletedWhileItsRecipeIsDeletedElsewhereThenWrittenOn() {
        val f = FakeFolder(); val a = Device("a").joins(f); val b = Device("b").joins(f); val c = Device("c").joins(f)
        a.recipes.save(rec("r1", "Soup")); a.recipes.save(rec("r2", "Stew"))
        a.shopping.createList("l1", "Sat", 1); a.shopping.addRecipe("l1", r1, 4.0, 2); a.shopping.addOwnLine("l1", "o1", "milk", 3)
        settle(f, a, b, c)
        a.shopping.deleteList("l1"); b.recipes.delete(r1); c.shopping.addOwnLine("l1", "o2", "eggs", 9)
        a.syncs(f); b.syncs(f); c.syncs(f)
        settle(f, a, b, c)
        listOf(a, b, c).forEach { d ->
            assertEquals(listOf("Stew"), d.titles(), d.name)
            val v = d.shopping.view("l1", "en")!!
            assertEquals(listOf("eggs", "milk"), v.own.map { it.text }.sorted(), d.name)
            assertEquals(emptyList(), v.recipes.map { it.title }, d.name)
        }
    }

    @Test
    fun threeEditsMakeTwoCopiesEverywhere() {
        val f = FakeFolder(); val a = Device("a").joins(f); val b = Device("b").joins(f); val c = Device("c").joins(f)
        a.recipes.save(rec("r1", "Soup")); settle(f, a, b, c)
        a.edits("r1", 10) { it.copy(title = "A") }; b.edits("r1", 30) { it.copy(title = "B") }; c.edits("r1", 20) { it.copy(title = "C") }
        a.syncs(f); b.syncs(f); c.syncs(f)
        settle(f, a, b, c)
        listOf(a, b, c).forEach { assertEquals(listOf("A (copy)", "B", "C (copy)"), it.titles(), it.name) }
        assertEquals(a.everything(), c.everything())
    }

    @Test
    fun deletingASimpleCopyHolds() {
        val f = FakeFolder(); val a = Device("a").joins(f); val b = Device("b").joins(f)
        a.recipes.save(rec("r1", "Soup")); settle(f, a, b)
        a.edits("r1", 10) { it.copy(title = "A") }; b.edits("r1", 20) { it.copy(title = "B") }
        settle(f, a, b)
        val copy = a.recipes.all().single { it.title.endsWith("(copy)") }
        a.recipes.delete(copy.id); settle(f, a, b)
        assertEquals(listOf("B"), b.titles())
    }

    @Test
    fun anEditorOpenDuringAClashMakesOneCopyPerOtherEdit() {
        val f = FakeFolder(); val a = Device("a").joins(f); val b = Device("b").joins(f)
        a.recipes.save(rec("r1", "Soup")); settle(f, a, b)
        a.edits("r1", 10) { it.copy(title = "Mine first") }
        b.edits("r1", 20) { it.copy(title = "Theirs") }; b.syncs(f)
        a.editing = a.recipes.find(r1)
        a.syncs(f)
        a.saves(30) { it.copy(title = "Mine second") }
        settle(f, a, b)
        assertEquals(listOf("Mine second", "Theirs (copy)"), a.titles())
    }

    // Controls: the same with nothing too large, and with the arrival in one part.

    @Test
    fun controlNewPhotoWithoutLimit() {
        val lostFor = (0 until 8).filter { n ->
            val f = FakeFolder(); val a = Device("a").joins(f); val b = Device("b").joins(f)
            a.recipes.save(rec("r1", "Soup")); a.pictures["old"] = byteArrayOf(1, 2); a.recipes.setUserImage(r1, "old", 2)
            settle(f, a, b)
            val big = ByteArray(500 + n) { (it * 7 + n).toByte() }
            a.pictures["new$n"] = big; a.recipes.setUserImage(r1, "new$n", 50)
            repeat(3) { a.syncs(f); b.syncs(f) }
            !big.contentEquals(a.pictures[a.recipes.find(r1)!!.userImagePath])
        }
        assertEquals(emptyList(), lostFor)
    }

    @Test
    fun controlLaterPhotoWithoutLimit() {
        val f = FakeFolder(); val a = Device("a").joins(f); val b = Device("b").joins(f)
        a.recipes.save(rec("r1", "Soup")); settle(f, a, b)
        val big = ByteArray(500) { it.toByte() }
        b.pictures["small"] = byteArrayOf(4); b.recipes.setUserImage(r1, "small", 10)
        a.pictures["big"] = big; a.recipes.setUserImage(r1, "big", 50)
        repeat(3) { a.syncs(f); b.syncs(f) }
        assertContentEquals(big, a.pictures[a.recipes.find(r1)!!.userImagePath])
        assertContentEquals(big, b.pictures[b.recipes.find(r1)!!.userImagePath])
    }

    @Test
    fun controlTwoTagsInOnePart() {
        val f = FakeFolder()
        val b = named(f, '2'); val c = named(f, '9')
        b.recipes.save(rec("r1", "Soup")); b.recipes.save(rec("r2", "Stew")); settle(f, b, c)
        b.recipes.setTags(r2, listOf("x"), 5); c.recipes.setTags(r2, listOf("y"), 6)
        b.syncs(f)
        val bId = b.id()
        f.hidden = { "/devices/$bId/" in it }; c.syncs(f); f.hidden = { false }
        val d = named(f, '5'); d.syncs(f)
        settle(f, b, c, d)
        assertEquals(listOf(listOf("x", "y"), listOf("x", "y"), listOf("x", "y")), listOf(b, c, d).map { it.recipes.tagsOf(r2) })
    }
}


class SyncProbeTransportTest {

    private fun rich(id: String, title: String, image: String? = null, ch: String = "unfiled-ch") = Recipe(
        id = RecipeId(id), title = title, rawTitle = "$title as published",
        source = Source(SourceKind.WEB, url = "https://example.com/$id", name = "Example"),
        servings = Servings(4.0), timings = Timings(totalMinutes = 90),
        ingredients = listOf(
            IngredientLine(id = "$id-i0", position = 0, rawText = "2 oignons jaunes, émincés", groupLabel = "Pâte"),
            IngredientLine(id = "$id-i1", position = 1, rawText = "300 g de bœuf haché"),
            IngredientLine(id = "$id-i2", position = 2, rawText = "1 1/2 cups plus 1 Tbsp. (200 g) flour"),
        ),
        steps = listOf(
            Step(id = "$id-s0", position = 0, sourceText = "Faire revenir les oignons 10 minutes."),
            Step(id = "$id-s1", position = 1, sourceText = "Simmer for 20 minutes, then rest."),
        ),
        notes = "Meilleur le lendemain.", sourceNotes = listOf(SourceNote("1a", "Use dried chillies.")),
        imagePath = image, chapterId = ch,
        extraction = Extraction(ExtractionTier.STRUCTURED, 1f, needsReview = false), language = "fr",
        createdAt = Instant.fromEpochMilliseconds(1), updatedAt = Instant.fromEpochMilliseconds(1),
    )

    private fun settle(f: FakeFolder, vararg d: Device) {
        repeat(15) { val r = d.map { it.syncs(f) }; if (r.all { it.received == 0 && it.sent == 0 && !it.incomplete }) return }
        error("never settled")
    }

    private fun diff(x: Device, y: Device): List<String> {
        val a = x.everything(); val b = y.everything()
        return (a.keys + b.keys).filter { a[it] != b[it] }.map { "$it: ${a[it]?.take(60)} | ${b[it]?.take(60)}" }
    }

    /** A library with something of every kind. */
    private fun fill(d: Device, n: Int, prefix: String = "r") {
        d.recipes.createCookbook("k1", "Hiver", 1); d.recipes.addChapter("soups", "k1", "Soupes")
        d.shopping.createList("l1", "Samedi", 2)
        repeat(n) { i ->
            val id = "$prefix$i"
            d.pictures["$id.img"] = "pic-$id".encodeToByteArray()
            d.recipes.save(rich(id, "Soupe $i", image = "$id.img"))
            if (i % 2 == 0) d.recipes.fileRecipe(RecipeId(id), "soups", 3)
            d.recipes.setTags(RecipeId(id), listOf("été", "Quick", "t$i"), 4)
            d.recipes.logCook(RecipeId(id), 5, "c-$id"); d.recipes.describeCook("c-$id", 4, "Très bon")
            if (i % 3 == 0) { d.pictures["$id-own"] = "own-$id".encodeToByteArray(); d.recipes.setUserImage(RecipeId(id), "$id-own", 6) }
            if (i % 4 == 0) d.recipes.replace(d.recipes.find(RecipeId(id))!!.copy(notes = "Edited $i", updatedAt = Instant.fromEpochMilliseconds(7)))
            if (i % 5 == 0) d.shopping.addRecipe("l1", RecipeId(id), 6.0, 8)
        }
        d.shopping.addOwnLine("l1", "o1", "bougies", 9)
    }

    @Test
    fun headSizeForBigLibrary() {
        val folder = FakeFolder()
        val a = Device("a").joins(folder)
        val n = 300
        a.recipes.createCookbook("k1", "Hiver", 1); a.recipes.addChapter("soups", "k1", "Soupes")
        repeat(n) { i ->
            val id = UUID.randomUUID().toString()
            a.pictures["$id.img"] = "pic-$id".encodeToByteArray()
            a.recipes.save(rich(id, "Soupe $i", image = "$id.img", ch = "soups"))
            a.recipes.setTags(RecipeId(id), listOf("été", "t${i % 10}"), 4)
            repeat(2) { c -> a.recipes.logCook(RecipeId(id), 5L + c, UUID.randomUUID().toString()) }
            a.recipes.replace(a.recipes.find(RecipeId(id))!!.copy(notes = "Edited $i", updatedAt = Instant.fromEpochMilliseconds(7)))
        }
        a.syncs(folder)
        val head = folder.files.filterKeys { "/devices/" in it }.values.maxOf { it.size }
        val recordsPer = a.syncRows().executeAsList().size.toDouble() / n
        println("PROBE head bytes for $n recipes: $head, per recipe ${head / n}, records per recipe $recordsPer, recipes under 1MB: ${1_000_000 / (head / n)}")
    }

    @Test
    fun takenTextMatchesAgreedHash() {
        val folder = FakeFolder()
        val a = Device("a").joins(folder); val b = Device("b").joins(folder)
        fill(a, 12)
        settle(folder, a, b)
        val off = listOf(a, b).flatMap { d ->
            val lib = d.everything()
            d.syncRows().executeAsList()
                .filter { it.local_hash != "" && it.hash != it.local_hash }
                .map { "${d.name} ${it.key} hash=${it.hash} local=${it.local_hash} text=${lib[it.key]?.take(80)}" }
        }
        assertEquals(emptyList(), off)
    }

    @Test
    fun dieBetweenTwoParts() {
        for (dieAt in 1..6) {
            val folder = FakeFolder()
            val a = Device("a").joins(folder); val b = Device("b").joins(folder)
            fill(a, 10)
            a.syncs(folder)
            var calls = 0
            b.sync.atOnce = { if (++calls == dieAt) throw SyncException(SyncProblem.UNREACHABLE, "died"); 5 }
            runCatching { b.syncs(folder) }
            b.sync.atOnce = { 5 }
            settle(folder, a, b)
            assertEquals(emptyList(), diff(a, b), "died at part $dieAt")
        }
    }

    @Test
    fun receiverCutAtEveryRequest() {
        val bad = mutableListOf<String>()
        for (k in 1..120) {
            val folder = FakeFolder()
            val a = Device("a").joins(folder); val b = Device("b").joins(folder)
            fill(a, 8)
            a.syncs(folder)
            var n = 0
            b.sync.atOnce = { 4 }
            folder.during = { if (++n == k) throw SyncException(SyncProblem.UNREACHABLE, "cut") }
            runCatching { b.syncs(folder) }
            folder.during = null
            try { settle(folder, a, b) } catch (e: Throwable) { bad += "k=$k $e"; continue }
            diff(a, b).takeIf { it.isNotEmpty() }?.let { bad += "k=$k $it" }
            if (n < k) break
        }
        assertEquals(emptyList(), bad)
    }

    @Test
    fun senderCutAtEveryRequestWithChanges() {
        val bad = mutableListOf<String>()
        for (k in 1..120) {
            val folder = FakeFolder()
            val a = Device("a").joins(folder); val b = Device("b").joins(folder)
            fill(a, 6)
            settle(folder, a, b)
            a.recipes.replace(a.recipes.find(RecipeId("r1"))!!.copy(title = "Better", updatedAt = Instant.fromEpochMilliseconds(50)))
            a.recipes.delete(RecipeId("r2"))
            a.recipes.setTags(RecipeId("r3"), listOf("x"), 51)
            a.shopping.addOwnLine("l1", "o2", "lait", 52)
            a.pictures["new-own"] = "new-own".encodeToByteArray(); a.recipes.setUserImage(RecipeId("r4"), "new-own", 53)
            b.recipes.logCook(RecipeId("r5"), 60, "cb")
            var n = 0
            folder.during = { if (++n == k) throw SyncException(SyncProblem.UNREACHABLE, "cut") }
            runCatching { a.syncs(folder) }
            folder.during = null
            try { settle(folder, a, b) } catch (e: Throwable) { bad += "k=$k $e"; continue }
            diff(a, b).takeIf { it.isNotEmpty() }?.let { bad += "k=$k $it" }
            val t = b.titles()
            if ("Better" !in t || t.any { it == "Soupe 2" }) bad += "k=$k titles $t"
            if (b.recipes.cookCount(RecipeId("r5")) != 2) bad += "k=$k cook"
            if (n < k) break
        }
        assertEquals(emptyList(), bad)
    }

    @Test
    fun writeCutShortAtEveryWrite() {
        val bad = mutableListOf<String>()
        for (sizes in listOf(false, true)) for (k in 1..40) {
            val folder = FakeFolder(); folder.sizesHidden = sizes
            val a = Device("a").joins(folder); val b = Device("b").joins(folder)
            fill(a, 6)
            settle(folder, a, b)
            a.recipes.replace(a.recipes.find(RecipeId("r1"))!!.copy(title = "Better", updatedAt = Instant.fromEpochMilliseconds(50)))
            a.pictures["new-own"] = "new-own".encodeToByteArray(); a.recipes.setUserImage(RecipeId("r4"), "new-own", 53)
            a.recipes.save(rich("z", "Nouveau", image = "zz")); a.pictures["zz"] = "zz".encodeToByteArray()
            var w = 0
            folder.cut = { ++w == k }
            runCatching { a.syncs(folder) }
            folder.cut = { false }
            try { settle(folder, a, b) } catch (e: Throwable) { bad += "sizes=$sizes k=$k $e"; continue }
            diff(a, b).takeIf { it.isNotEmpty() }?.let { bad += "sizes=$sizes k=$k $it" }
            if (w < k) break
        }
        assertEquals(emptyList(), bad)
    }

    @Test
    fun manyQuietSyncsGrowNothing() {
        val folder = FakeFolder()
        val a = Device("a").joins(folder); val b = Device("b").joins(folder)
        fill(a, 5)
        settle(folder, a, b)
        val files = folder.files.mapValues { it.value.size }
        val rows = a.snapshot().map { "${it.first} ${it.second}" }.sorted() to b.snapshot().map { "${it.first} ${it.second}" }.sorted()
        repeat(30) { a.syncs(folder); b.syncs(folder) }
        assertEquals(files, folder.files.mapValues { it.value.size })
        val after = a.snapshot().map { "${it.first} ${it.second}" }.sorted() to b.snapshot().map { "${it.first} ${it.second}" }.sorted()
        assertEquals(rows.first.filter { "sync_last" !in it }, after.first.filter { "sync_last" !in it })
        assertEquals(rows.second.filter { "sync_last" !in it }, after.second.filter { "sync_last" !in it })
    }

    private fun bigLibrary(a: Device, n: Int, used: Boolean) {
        a.recipes.createCookbook("k1", "Hiver", 1); a.recipes.addChapter("soups", "k1", "Soupes")
        a.database.transaction {
            repeat(n) { i ->
                val id = UUID.nameUUIDFromBytes("r$i".encodeToByteArray()).toString()
                a.pictures["$id.img"] = "pic-$id".encodeToByteArray()
                a.recipes.save(rich(id, "Soupe $i", image = "$id.img", ch = "soups"))
                a.recipes.setTags(RecipeId(id), listOf("été", "t${i % 10}"), 4)
                if (used) {
                    repeat(2) { c -> a.recipes.logCook(RecipeId(id), 5L + c, UUID.nameUUIDFromBytes("c$i-$c".encodeToByteArray()).toString()) }
                    a.recipes.replace(a.recipes.find(RecipeId(id))!!.copy(notes = "Edited $i", updatedAt = Instant.fromEpochMilliseconds(7)))
                }
            }
        }
    }

    @Test
    fun headOverOneMegabyteStopsEverything() {
        val folder = FakeFolder()
        val a = Device("a").joins(folder); val b = Device("b").joins(folder)
        bigLibrary(a, 1300, used = true)
        folder.largest = 1_048_576
        folder.largestApplies = { "/devices/" in it }
        val first = runCatching { a.syncs(folder) }
        println("PROBE a first sync: ${first.exceptionOrNull()} heads ${folder.files.filterKeys { "/devices/" in it }.mapValues { it.value.size }}")
        repeat(3) { runCatching { a.syncs(folder) } }
        runCatching { b.syncs(folder) }
        assertEquals(1300, b.titles().size, "a: ${runCatching { a.syncs(folder) }.exceptionOrNull()}")
    }

    @Test
    fun importOnlyHeadSize() {
        val folder = FakeFolder()
        val a = Device("a").joins(folder)
        bigLibrary(a, 2000, used = false)
        a.syncs(folder)
        val head = folder.files.filterKeys { "/devices/" in it }.values.maxOf { it.size }
        println("PROBE import-only 2000 recipes head bytes $head")
    }

    @Test
    fun tombstoneCost() {
        val folder = FakeFolder()
        val a = Device("a").joins(folder)
        a.shopping.createList("l1", "Samedi", 2)
        a.syncs(folder)
        fun head() = folder.files.filterKeys { "/devices/" in it }.entries.maxBy { it.key }.value.size
        val before = head()
        repeat(100) { w ->
            repeat(10) { i -> a.shopping.addOwnLine("l1", UUID.nameUUIDFromBytes("o$w-$i".encodeToByteArray()).toString(), "lait", 10L + w) }
            a.syncs(folder)
            a.database.shoppingQueries.selectOwnItems("l1").executeAsList().forEach { a.shopping.removeOwnLine("l1", it.id) }
            a.syncs(folder)
        }
        println("PROBE 1000 removed list lines add ${head() - before} bytes to the head, rows ${a.syncRows().executeAsList().size}")
    }

    @Test
    fun clashTextsMatchAgreedHash() {
        val folder = FakeFolder()
        val a = Device("a").joins(folder); val b = Device("b").joins(folder)
        a.recipes.save(rich("r1", "Soupe")); a.recipes.logCook(RecipeId("r1"), 5, "c1"); settle(folder, a, b)
        a.recipes.setTags(RecipeId("r1"), listOf("Quick", "été"), 10); b.recipes.setTags(RecipeId("r1"), listOf("quick", "Été", "hiver"), 11)
        a.recipes.describeCook("c1", 3, "Bon"); b.recipes.describeCook("c1", 5, "Bon, plus de sel")
        a.recipes.replace(a.recipes.find(RecipeId("r1"))!!.copy(title = "A", updatedAt = Instant.fromEpochMilliseconds(12)))
        b.recipes.replace(b.recipes.find(RecipeId("r1"))!!.copy(title = "B", updatedAt = Instant.fromEpochMilliseconds(13)))
        settle(folder, a, b)
        assertEquals(emptyList(), diff(a, b))
        val off = listOf(a, b).flatMap { d ->
            val lib = d.everything()
            d.syncRows().executeAsList()
                .filter { it.local_hash != "" && it.hash != it.local_hash }
                .map { "${d.name} ${it.key} text=${lib[it.key]?.take(80)}" }
        }
        assertEquals(emptyList(), off)
    }

    @Test
    fun readOnlyDeviceDoesNotUndoDeletions() {
        val folder = FakeFolder()
        val a = Device("a").joins(folder); val b = Device("b").joins(folder)
        fill(a, 4); settle(folder, a, b)
        a.recipes.delete(RecipeId("r1"))
        a.recipes.replace(a.recipes.find(RecipeId("r2"))!!.copy(title = "Better", updatedAt = Instant.fromEpochMilliseconds(50)))
        a.syncs(folder)
        repeat(3) { b.syncs(folder, receive = false); a.syncs(folder) }
        assertTrue("Soupe 1" !in a.titles() && "Better" in a.titles(), "${a.titles()}")
        settle(folder, a, b)
        assertEquals(emptyList(), diff(a, b))
        assertTrue("Soupe 1" !in b.titles() && "Better" in b.titles() && b.titles().none { "(copy)" in it }, "${b.titles()}")
    }

    @Test
    fun rejoiningAfterAnotherFolderMakesNoCopiesAndRevivesNothing() {
        val folder = FakeFolder()
        val a = Device("a").joins(folder); val b = Device("b").joins(folder)
        fill(a, 4); settle(folder, a, b)
        a.recipes.delete(RecipeId("r1"))
        a.recipes.replace(a.recipes.find(RecipeId("r2"))!!.copy(title = "Better", updatedAt = Instant.fromEpochMilliseconds(50)))
        a.syncs(folder)
        // b is pointed at an empty share (a disk that did not mount), then back at the real one.
        b.joins(FakeFolder())
        b.joins(folder)
        settle(folder, a, b)
        assertEquals(emptyList(), diff(a, b))
        assertEquals(listOf("Better", "Soupe 0", "Soupe 3"), a.titles())
    }

    @Test
    fun partsHoldTheLibraryAsLongAsTheWhole() {
        val folder = FakeFolder()
        val a = Device("a").joins(folder)
        bigLibrary(a, 1500, used = false)
        a.syncs(folder)
        val whole = Device("w").joins(folder)
        whole.sync.atOnce = { Int.MAX_VALUE }
        val t0 = System.nanoTime(); whole.syncs(folder); val wholeMs = (System.nanoTime() - t0) / 1_000_000
        val parts = Device("p").joins(folder)
        val stamps = mutableListOf<Long>()
        parts.sync.atOnce = { stamps += System.nanoTime(); 200 }
        val t1 = System.nanoTime(); parts.syncs(folder); val end = System.nanoTime()
        stamps += end
        val gaps = stamps.zipWithNext { x, y -> (y - x) / 1_000_000 }
        println("PROBE whole sync ${wholeMs} ms; in parts total ${(end - t1) / 1_000_000} ms, ${gaps.size} parts, gaps ms $gaps")
        assertEquals(1500, parts.titles().size)
    }

    @Test
    fun cutsWithSizesHidden() {
        val bad = mutableListOf<String>()
        for (k in 1..120) {
            val folder = FakeFolder(); folder.sizesHidden = true
            val a = Device("a").joins(folder); val b = Device("b").joins(folder)
            fill(a, 6); settle(folder, a, b)
            a.recipes.replace(a.recipes.find(RecipeId("r1"))!!.copy(title = "Better", updatedAt = Instant.fromEpochMilliseconds(50)))
            a.recipes.delete(RecipeId("r2"))
            a.pictures["new-own"] = "new-own".encodeToByteArray(); a.recipes.setUserImage(RecipeId("r4"), "new-own", 53)
            b.recipes.logCook(RecipeId("r5"), 60, "cb")
            var n = 0
            folder.during = { if (++n == k) throw SyncException(SyncProblem.UNREACHABLE, "cut") }
            var w = 0
            folder.cut = { ++w == k }
            runCatching { a.syncs(folder) }
            folder.during = null; folder.cut = { false }
            n = 0; folder.during = { if (++n == k) throw SyncException(SyncProblem.UNREACHABLE, "cut") }
            b.sync.atOnce = { 2 }
            runCatching { b.syncs(folder) }
            folder.during = null
            try { settle(folder, a, b) } catch (e: Throwable) { bad += "k=$k $e"; continue }
            diff(a, b).takeIf { it.isNotEmpty() }?.let { bad += "k=$k $it" }
            if (b.recipes.cookCount(RecipeId("r5")) != 2 || "Better" !in b.titles()) bad += "k=$k ${b.titles()}"
        }
        assertEquals(emptyList(), bad)
    }

    @Test
    fun damagedBundleOnServerWithoutSizes() {
        val folder = FakeFolder(); folder.sizesHidden = true
        var n = 0
        fun named(c: Char) = Device("$c").also { d -> d.sync.newId = { "$c".repeat(31) + (n++ % 16).toString(16) } }.joins(folder)
        val first = named('0'); val second = named('e')
        first.recipes.save(rich("r1", "Soup")); first.syncs(folder); second.syncs(folder)
        val only = folder.files.keys.single { "/bundles/" in it }
        folder.files[only] = folder.files.getValue(only).copyOf(10)
        second.recipes.save(rich("r2", "Stew")); second.syncs(folder); first.syncs(folder)
        val third = named('f')
        val reports = (1..6).map { first.syncs(folder); second.syncs(folder); third.syncs(folder) }
        assertEquals(listOf("Soup", "Stew"), third.titles(), "incomplete ${reports.map { it.incomplete }}")
    }

    /** Delegates, and gives the wrong contents for [garble] once. */
    private class Garbling(val inner: FakeFolder) : SyncFolder by inner {
        var garble: String? = null
        override suspend fun read(path: String): ByteArray? {
            val bytes = inner.read(path)
            if (path == garble && bytes != null) { garble = null; return bytes.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() } }
            return bytes
        }
    }

    @Test
    fun goodBundleCutShortBySendingItAgain() {
        val folder = FakeFolder(); folder.sizesHidden = true
        val g = Garbling(folder)
        val a = Device("a").joins(g); val b = Device("b").joins(g)
        a.recipes.save(rich("r1", "Soup")); a.syncs(g)
        val only = folder.files.keys.single { "/bundles/" in it }
        // The listing misses it for a moment, so it is sent again as the very same file. Reading it
        // first comes back wrong once, and the write is cut off.
        folder.hidden = { it == only }; g.garble = only; folder.cut = { it == only }
        runCatching { a.syncs(g) }.exceptionOrNull()?.let { println("PROBE a: $it") }
        folder.hidden = { false }
        println("PROBE bundle now ${folder.files.getValue(only).size} bytes")
        val reports = (1..6).map { a.syncs(g); b.syncs(g) }
        assertEquals(listOf("Soup"), b.titles(), "b incomplete ${reports.map { it.incomplete }}")
    }
}


class SyncProbeAppTest {
    private val folder = FakeFolder()
    private val r1 = RecipeId("r1")

    private fun named(first: Char): Device {
        var n = 0
        return Device("$first").also { d -> d.sync.newId = { "$first".repeat(31) + (n++).toString(16) } }.joins(folder)
    }

    private fun settle(vararg d: Device) {
        repeat(15) { val r = d.map { it.syncs(folder) }; if (r.all { it.received == 0 && it.sent == 0 && !it.incomplete }) return }
        error("never settled")
    }

    @Test
    fun `tags made on two phones survive a third phone that takes the library in parts`() {
        val x1 = named('1'); val x2 = named('9')
        x1.recipes.save(rec("r0", "Stew")); x1.recipes.save(rec("r1", "Soup"))
        settle(x1, x2)
        x1.recipes.setTags(r1, listOf("a"), 5); x1.syncs(folder, receive = false)
        x2.recipes.setTags(r1, listOf("b"), 6); x2.syncs(folder, receive = false)
        val c = named('5')
        c.sync.atOnce = { 1 }
        repeat(3) { c.syncs(folder) }
        val onC = c.recipes.tagsOf(r1)
        x1.syncs(folder); x2.syncs(folder)
        c.sync.atOnce = { 200 }
        settle(x1, x2, c)
        val all = listOf(x1, x2, c).map { it.name to it.recipes.tagsOf(r1).sorted() }
        assertEquals(listOf("1" to listOf("a", "b"), "9" to listOf("a", "b"), "5" to listOf("a", "b")), all, "c after its own syncs had $onC")
    }

    @Test
    fun `tags made on two phones survive a third phone that takes the library at once`() {
        val x1 = named('1'); val x2 = named('9')
        x1.recipes.save(rec("r0", "Stew")); x1.recipes.save(rec("r1", "Soup"))
        settle(x1, x2)
        x1.recipes.setTags(r1, listOf("a"), 5); x1.syncs(folder, receive = false)
        x2.recipes.setTags(r1, listOf("b"), 6); x2.syncs(folder, receive = false)
        val c = named('5')
        repeat(3) { c.syncs(folder) }
        x1.syncs(folder); x2.syncs(folder)
        settle(x1, x2, c)
        val all = listOf(x1, x2, c).map { it.name to it.recipes.tagsOf(r1).sorted() }
        assertEquals(listOf("1" to listOf("a", "b"), "9" to listOf("a", "b"), "5" to listOf("a", "b")), all)
    }

    @Test
    fun `a cooking note and a rating made on two phones survive a third phone that takes the library in parts`() {
        val x1 = named('1'); val x2 = named('9')
        x1.recipes.save(rec("r0", "Stew")); x1.recipes.save(rec("r1", "Soup"))
        x1.recipes.logCook(r1, 3, "c1")
        settle(x1, x2)
        x1.recipes.describeCook("c1", 5, null); x1.syncs(folder, receive = false)
        x2.recipes.describeCook("c1", null, "Less salt next time"); x2.syncs(folder, receive = false)
        val c = named('5')
        c.sync.atOnce = { 1 }
        repeat(3) { c.syncs(folder) }
        x1.syncs(folder); x2.syncs(folder)
        c.sync.atOnce = { 200 }
        settle(x1, x2, c)
        val all = listOf(x1, x2, c).map { d ->
            d.name to d.database.recipeQueries.selectAllCookEntries().executeAsList().map { "${it.rating}/${it.note}" }
        }
        assertEquals(listOf("1", "9", "5").map { it to listOf("5/Less salt next time") }, all)
    }

    @Test
    fun `a sync stopped between two parts finishes on the next`() {
        val a = named('a'); val b = named('b')
        repeat(9) { a.recipes.save(rec("p$it", "Soup $it")); a.recipes.setTags(RecipeId("p$it"), listOf("t$it"), 5); a.recipes.logCook(RecipeId("p$it"), 7, "k$it") }
        a.syncs(folder)
        var calls = 0
        runBlocking {
            val job = async { b.sync.sync(folder, 1) }
            b.sync.atOnce = { if (++calls == 3) job.cancel(); 4 }
            try { job.await() } catch (_: CancellationException) {}
        }
        assertTrue(calls >= 3, "$calls")
        b.sync.atOnce = { 4 }
        settle(a, b)
        assertEquals(a.everything(), b.everything())
    }

    @Test
    fun `tags made on two phones that missed each other survive a third phone joining with a large library`() {
        val x1 = named('1'); val x2 = named('9')
        x1.recipes.save(rec("r0", "Stew")); x1.recipes.save(rec("r1", "Soup"))
        settle(x1, x2)
        x1.recipes.setTags(r1, listOf("a"), 5); x2.recipes.setTags(r1, listOf("b"), 6)
        // The server has not caught up with the other's newest list yet.
        folder.hidden = { "/devices/9999" in it }; x1.syncs(folder)
        folder.hidden = { "/devices/1111" in it }; x2.syncs(folder)
        folder.hidden = { false }
        val c = named('5')
        c.sync.atOnce = { 1 }
        c.syncs(folder)
        c.sync.atOnce = { 200 }
        x1.syncs(folder); x2.syncs(folder)
        settle(x1, x2, c)
        val all = listOf(x1, x2, c).map { it.name to it.recipes.tagsOf(r1).sorted() }
        assertEquals(listOf("1" to listOf("a", "b"), "9" to listOf("a", "b"), "5" to listOf("a", "b")), all)
    }

    @Test
    fun `tags made on two phones survive a third phone that could not read the recipe for one sync`() {
        val x1 = named('1'); val x2 = named('9')
        x1.recipes.save(rec("r1", "Soup"))
        x1.syncs(folder)
        val recipeFile = folder.files.keys.single { "/bundles/" in it }
        x2.syncs(folder)
        x1.recipes.setTags(r1, listOf("a"), 5); x2.recipes.setTags(r1, listOf("b"), 6)
        folder.hidden = { "/devices/9999" in it }; x1.syncs(folder)
        folder.hidden = { "/devices/1111" in it }; x2.syncs(folder)
        folder.hidden = { false }
        val c = named('5')
        val away = folder.files.remove(recipeFile)!!
        assertTrue(c.syncs(folder).incomplete)
        folder.files[recipeFile] = away
        c.syncs(folder)
        x1.syncs(folder); x2.syncs(folder)
        settle(x1, x2, c)
        val all = listOf(x1, x2, c).map { it.name to it.recipes.tagsOf(r1).sorted() }
        assertEquals(listOf("1" to listOf("a", "b"), "9" to listOf("a", "b"), "5" to listOf("a", "b")), all)
    }

    @Test
    fun `saving the editor keeps tags place and photo that sync changed meanwhile`() {
        val a = named('a'); val b = named('b')
        a.recipes.save(rec("r1", "Soup")); settle(a, b)
        a.editing = a.recipes.find(r1)
        b.recipes.createCookbook("book", "Winter", 1); b.recipes.addChapter("soups", "book", "Soups")
        b.recipes.fileRecipe(r1, "soups", 2); b.recipes.setTags(r1, listOf("cold"), 3)
        b.pictures["mine"] = byteArrayOf(7); b.recipes.setUserImage(r1, "mine", 4)
        b.recipes.logCook(r1, 5, "c1")
        b.syncs(folder); a.syncs(folder)
        a.saves(20) { it.copy(title = "Soup of mine") }
        settle(a, b)
        val there = b.recipes.find(r1)!!
        assertEquals(listOf("Soup of mine", "soups", "cold", "1"), listOf(there.title, there.chapterId, there.tags.joinToString(), b.recipes.cookCount(r1).toString()))
        assertEquals(a.everything(), b.everything())
        assertEquals(listOf("Soup of mine"), b.titles())
    }

    @Test
    fun `read only receives nothing even when another phone deleted and edited`() {
        val a = named('a'); val b = named('b')
        a.recipes.save(rec("r1", "Soup")); a.recipes.save(rec("r2", "Stew")); settle(a, b)
        b.recipes.delete(r1); b.recipes.replace(rec("r2", "Better stew", at = 9)); b.syncs(folder)
        val before = a.everything()
        a.syncs(folder, receive = false); a.syncs(folder, receive = false)
        assertEquals(before, a.everything())
        settle(a, b)
        assertEquals(listOf("Better stew"), a.titles())
        assertEquals(a.everything(), b.everything())
    }
}
