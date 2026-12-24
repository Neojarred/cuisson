package app.cuisson.data

import app.cuisson.data.db.CuissonDatabase
import app.cuisson.domain.RecipeId
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** The pictures kept on this device, wherever the platform keeps them. */
interface SyncPictures {
    fun read(path: String): ByteArray?

    /** Changes whenever the file does, and costs nothing to ask. Null when there is no file. */
    fun stamp(path: String): String?

    /** Keeps a picture under [name] and gives back its path. */
    fun write(name: String, bytes: ByteArray): String
}

data class SyncReport(
    val received: Int,
    val sent: Int,
    /** Recipes two devices had changed, now kept as two. */
    val copies: Int,
    /** True when something another device wrote has not arrived whole. The next sync asks again. */
    val incomplete: Boolean,
    /** Pictures the server would not take because of their size. Everything else went. */
    val tooLarge: Int = 0,
)

/**
 * What one device knows, whole. Written again under a new name each time it changes.
 *
 * The records are in pages beside it, so that the list stays small whatever the size of the
 * library: some servers take nothing over 1 MB, and a page that has not changed is not sent or
 * read again. [broken] names files this device found damaged, for whoever has their contents to
 * send again.
 */
@Serializable
internal data class SyncHead(
    val format: Int = SYNC_FORMAT,
    val device: String,
    val pages: List<String>,
    val broken: List<String> = emptyList(),
)

/** Some of what one device knows. Devices and files are listed once, and referred to by place. */
@Serializable
internal data class SyncPage(
    val device: String,
    val devices: List<String>,
    val bundles: List<String>,
    val records: Map<String, SyncEntry>,
)

@Serializable
internal data class SyncEntry(
    @SerialName("h") val hash: String = "",
    @SerialName("b") val bundle: Int? = null,
    @SerialName("v") val vector: Map<Int, Int>,
    @SerialName("u") val used: Map<Int, Int> = emptyMap(),
    @SerialName("g") val gone: Map<Int, Int> = emptyMap(),
    @SerialName("gu") val goneUsed: Map<Int, Int> = emptyMap(),
    val at: Long = 0,
)

private const val SYNC_FORMAT = 1

/**
 * Keeps several devices' libraries the same through a folder the user owns.
 *
 * Under the chosen folder, in cuisson-sync:
 *
 *     library-<format>-<id>                        which library this is, all in the name
 *     devices/<device>/<number>-<hash>-<size>.json   what that device knows
 *     devices/<device>/p-<hash>-<size>.json        its pages
 *     bundles/<hash>-<size>.json                   the records themselves, several to a file
 *     pictures/<hash>-<size>
 *
 * No file is ever given other contents. A device adds under names made from what is inside and
 * removes only its own old lists of what it knows and their pages, so two devices at once, a cut connection and
 * a server that breaks its promises can leave something missing but never something wrong.
 * Nothing is believed until it matches its name. The size is there so that a file cut off
 * halfway shows in the listing, and whichever device has the contents writes it again.
 *
 * Older lists and records are never cleared out of the folder by this version, apart from a
 * device's own. They are text, and a few kilobytes each.
 *
 * A change made here is found by comparing the library with what was last agreed. No screen has
 * to report one, so none can forget to.
 *
 * An edit beats a deletion, and so does using the thing: cooking a recipe, or writing on a list.
 * Two edits to the words of one recipe keep both, the more recently changed one in place and the
 * other as a copy beside it. [merge] holds the rules.
 */
class LibrarySync(
    private val database: CuissonDatabase,
    private val recipes: RecipeRepository,
    private val pictures: SyncPictures,
    /**
     * Whether somebody has this recipe open in the editor. It is left alone until they are done,
     * or what arrived would be written over by what they were looking at when they began. Once
     * they save, it is a clash like any other and both are kept.
     */
    private val beingEdited: (RecipeId) -> Boolean = { false },
) {
    private val records = SyncRecords(database, recipes)
    private val sync = database.syncQueries
    private val settings = database.settingsQueries
    private val json = SyncRecords.JSON

    /**
     * Starts using [folder], joining the library already in it if there is one.
     *
     * Coming back to the same library goes on from where it left off.
     */
    suspend fun connect(folder: SyncFolder) = ONE_AT_A_TIME.withLock {
        listOf(ROOT, "$ROOT/devices", "$ROOT/bundles", "$ROOT/pictures").forEach { folder.makeFolder(it) }
        // Two devices starting at the same moment leave two. They share everything else, so
        // either will do, and one this device has been part of before does best: what it knew of
        // the library is kept under that one's name.
        val found = libraries(folder)
        val known = sync.knownLibraries().executeAsList()
        val library = setting(LIBRARY)?.takeIf { it in found } ?: found.filter { it in known }.minOrNull()
            ?: found.minOrNull() ?: newId().also {
            folder.put("$ROOT/library-$SYNC_FORMAT-$it", it.encodeToByteArray())
        }
        // Reading is not proof of being allowed to write.
        val trial = "$ROOT/devices/trial-${newId()}"
        folder.put(trial, trial.encodeToByteArray())
        folder.delete(trial)

        database.transaction {
            // What was known of another library is kept, for the day this device goes back to it.
            put(LIBRARY, library)
            // Always, because this may be a phone set up from another one's copy, which would
            // otherwise go on under the same name as the phone it was copied from.
            becomeNewDevice()
        }
    }

    /**
     * One exchange. Safe to cut off anywhere and start again.
     *
     * Without [receive] this device's library goes out and nothing comes in, which is what
     * Read-Only Mode allows: what is saved stays safe, and nothing new is written.
     */
    suspend fun sync(folder: SyncFolder, now: Long, receive: Boolean = true): SyncReport = ONE_AT_A_TIME.withLock {
        val library = setting(LIBRARY) ?: throw SyncException(SyncProblem.ANOTHER_FOLDER, "never connected")
        noted = now
        // An unmounted disk shows an empty folder. Empty is never read as "all deleted".
        if (library !in libraries(folder)) throw SyncException(SyncProblem.ANOTHER_FOLDER, "no marker, or another")
        val devices = folder.list("$ROOT/devices") ?: throw SyncException(SyncProblem.ANOTHER_FOLDER, "no devices")
        val listed = folder.whole("$ROOT/bundles") ?: throw SyncException(SyncProblem.ANOTHER_FOLDER, "no bundles")

        val ownHeads = heads(folder, devices, device())
        if ((ownHeads.firstOrNull()?.let(::numberOf) ?: 0) > number()) {
            // This library was put back from an older copy of itself, or copied to a second
            // phone. Going on under the same name would reuse numbers others have seen.
            database.transaction { becomeNewDevice() }
        }
        val me = device()

        val news = if (receive) news(folder, devices, me) else News(emptyList(), false)
        // A file that any device could not read, or that this one failed to write, is not counted
        // as there. Whoever has its contents sends it again, and a copy found elsewhere is used.
        val doubted = doubts() + named(BROKEN) + news.heads.flatMap { it.broken }
        val held = (listed - doubted).toMutableSet()
        // Worked out once without changing anything, to learn what has to be fetched. Then again
        // with the library held still, because it may have been changed in the meantime.
        val fetched = if (receive) fetch(folder, news, held, me, now) else Fetched()
        var done = database.transactionWithResult { take(news, fetched, held, me, now, receive, atOnce()) }
        var received = done.received
        val copies = done.copies
        // Nothing can be read or saved while records are being written, and a whole library takes
        // seconds. So it arrives in parts, with room in between for whoever is using the app.
        var goes = done.rows.size
        while (done.more && goes-- > 0) {
            yield()
            // What could not be settled while what it hangs off waited is heard again.
            val again = News(news.heads.filter { it.device in done.unfinished }, false)
            done = database.transactionWithResult { take(again, fetched, held, me, now, receive, atOnce()) }
            received += done.received
        }
        // How the last part left things. Each part looks at every record again, so what is still
        // missing shows there, and what an earlier part could not settle may have been settled since.
        val incomplete = news.incomplete || done.incomplete
        val sent = publish(folder, me, done, held, ownHeads, doubted)
        put(LAST, now.toString())
        SyncReport(received, sent.first, copies, incomplete, sent.second)
    }

    fun lastSynced(): Long? = setting(LAST)?.toLongOrNull()

    // What the others wrote.

    private class News(val heads: List<Head>, val incomplete: Boolean)

    private class Head(
        val device: String,
        val name: String,
        val records: Map<String, Row>,
        val pages: List<String>,
        val broken: List<String>,
    )

    private suspend fun news(folder: SyncFolder, devices: List<RemoteFile>, me: String): News {
        val seen = sync.syncSeen(library()).executeAsList().associateBy { it.device }
        var incomplete = false
        val heads = devices.map { it.name }.filter { it != me && DEVICE.matches(it) }.sorted().mapNotNull { other ->
            val known = seen[other]?.pages?.let { runCatching { json.decodeFromString(NAMES, it) }.getOrNull() }.orEmpty().toSet()
            heads@ for (name in heads(folder, devices, other)) {
                if (seen[other]?.head == name) break
                val bytes = folder.verified("$ROOT/devices/$other/$name", name.substringAfter('-'))
                if (bytes == null) { incomplete = true; continue }
                // Whole, and still not readable by this version: as good as damaged, and the next
                // list that device writes may do better.
                val head = runCatching { json.decodeFromString(SyncHead.serializer(), bytes.decodeToString()) }.getOrNull()
                    ?: run { incomplete = true; null } ?: continue
                if (head.format > SYNC_FORMAT) throw SyncException(SyncProblem.NEWER, "format ${head.format}")
                val records = mutableMapOf<String, Row>()
                // A page already taken in whole says nothing new.
                for (page in head.pages - known) {
                    if (!PAGE_NAME.matches(page)) continue
                    val text = folder.verified("$ROOT/devices/$other/$page", page.removePrefix("p-"))
                    if (text == null) { incomplete = true; noteBroken(page, true); continue@heads }
                    noteBroken(page, false)
                    val read = runCatching { json.decodeFromString(SyncPage.serializer(), text.decodeToString()) }.getOrNull()
                        ?: run { incomplete = true; null } ?: continue@heads
                    fun Map<Int, Int>.named(): Vector = mapKeys { read.devices[it.key] }
                    read.records.forEach { (key, entry) ->
                        // Without a file it was never sent, and there is nothing to have yet.
                        records[key] = Row(
                            if (entry.bundle == null) "" else entry.hash, entry.bundle?.let(read.bundles::get),
                            entry.vector.named(), entry.used.named(), entry.gone.named(), entry.goneUsed.named(), entry.at,
                        )
                    }
                }
                return@mapNotNull Head(other, name, records, head.pages, head.broken)
            }
            null
        }
        return News(heads, incomplete)
    }

    private class Fetched(
        val texts: MutableMap<String, String> = mutableMapOf(),
        /** Where each picture was put. */
        val pictures: MutableMap<PictureNeed, String> = mutableMapOf(),
    )

    private suspend fun fetch(folder: SyncFolder, news: News, held: Set<String>, me: String, now: Long): Fetched {
        val fetched = Fetched()
        val asked = mutableSetOf<Any>()
        // A picture is only known to be needed once the record naming it is here.
        repeat(3) {
            val plan = plan(news, records.all(::hashOf), fetched, held, me, now)
            val needs = plan.needs.filterKeys { asked.add(it) }
            val pictures = plan.pictures.filter { asked.add(it) }
            if (needs.isEmpty() && pictures.isEmpty()) return fetched
            needs.entries.groupBy({ it.value }, { it.key }).forEach { (bundle, hashes) ->
                if (!BUNDLE_NAME.matches(bundle)) return@forEach
                val bytes = folder.verified("$ROOT/bundles/$bundle", bundle)
                noteBroken(bundle, bytes == null)
                if (bytes == null) return@forEach
                val inside = json.decodeFromString(BUNDLE, bytes.decodeToString())
                hashes.forEach { hash -> inside[hash]?.let { fetched.texts[hash] = it } }
            }
            pictures.forEach { need ->
                if (!PICTURE_NAME.matches(need.name)) return@forEach
                val bytes = folder.verified("$ROOT/pictures/${need.name}", need.name)
                noteBroken(need.name, bytes == null)
                bytes?.let { fetched.pictures[need] = keep(need, it) }
            }
        }
        return fetched
    }

    private fun plan(
        news: News, library: Records, fetched: Fetched, held: Set<String>, me: String, now: Long, receive: Boolean = true,
        atOnce: Int = Int.MAX_VALUE,
    ): Merged = merge(
        before = rows(),
        library = library.texts,
        dates = library.dates,
        heads = news.heads.map { it.device to it.records },
        content = fetched.texts::get,
        hasPicture = { pathWith(it) != null },
        isWhole = held::contains,
        beingEdited = { key -> key.startsWith("${SyncRecords.RECIPE}/") && beingEdited(RecipeId(key.substringAfter('/'))) },
        me = me, now = now, receive = receive, atOnce = atOnce,
    )

    // Both together.

    private class Done(
        val rows: MutableMap<String, Row>,
        val library: Map<String, String>,
        val received: Int,
        val copies: Int,
        val incomplete: Boolean,
        val more: Boolean,
        val unfinished: Set<String>,
    )

    private fun take(news: News, fetched: Fetched, held: Set<String>, me: String, now: Long, receive: Boolean, atOnce: Int): Done {
        val before = rows()
        val library = records.all(::hashOf)
        val merged = plan(news, library, fetched, held, me, now, receive, atOnce)
        val rows = merged.rows.toMutableMap()

        records.keepingListsHonest({ merged.drops + merged.takes.keys }) {
            merged.drops.forEach(records::drop)
            merged.takes.forEach { (key, text) ->
                records.take(key, text, rows.getValue(key).at) { need ->
                    // Deleting a recipe here in the meantime took the file it had just been given.
                    fetched.pictures[need]?.takeIf { pictures.stamp(it) != null } ?: pathHolding(need) ?: pathWith(need.name)?.let(pictures::read)?.let { keep(need, it) }
                }
            }
        }
        val changed = merged.drops.isNotEmpty() || merged.takes.isNotEmpty()
        val after = if (changed) records.all(::hashOf).texts else library.texts
        if (changed) {
            merged.takes.keys.forEach { key -> rows[key] = rows.getValue(key).let { it.copy(taken = it.hash) } }
            merged.drops.forEach { key -> rows[key] = rows.getValue(key).copy(taken = "") }
            // Whatever is different now was done just above and not by the user.
            (library.texts.keys + after.keys).filter { library.texts[it] != after[it] }.forEach { key ->
                rows[key]?.let { rows[key] = it.copy(local = after[key]?.let(::recordHash) ?: "") }
            }
            val chapters = rows.filterKeys { it.startsWith("${SyncRecords.CHAPTER}/") }.entries.groupBy { it.key.substringAfterLast('/') }
            records.settleShelves { id ->
                chapters[id]?.all { (key, row) -> row.deleted || SyncRecords.parentsOf(key).any { rows[it]?.deleted == true } } == true
            }
        }
        rows.forEach { (key, row) -> if (before[key] != row) save(key, row) }
        news.heads.filter { it.device !in merged.unfinished }.forEach {
            sync.putSyncSeen(library(), it.device, it.name, json.encodeToString(NAMES, it.pages))
        }
        return Done(rows, after, merged.takes.size + merged.drops.size, merged.copies, merged.incomplete, merged.more, merged.unfinished)
    }

    // What the others may read.

    private suspend fun publish(
        folder: SyncFolder,
        me: String,
        done: Done,
        held: MutableSet<String>,
        ownHeads: List<String>,
        doubted: Collection<String>,
    ): Pair<Int, Int> {
        val rows = done.rows
        // New here, or gone from the folder: a NAS restored from last month has lost some.
        val (tooLarge, shown) = sendPictures(folder, done.library.filterKeys { rows[it]?.deleted == false }, doubted) { rows[it]?.bundle == null }
        val toSend = rows.filter { (key, row) ->
            !row.deleted && (row.bundle == null || row.bundle !in held) && done.library[key] != null && row.taken == row.hash &&
                // No use to anybody without its picture.
                SyncRecords.pictureIn(key, done.library.getValue(key)).let { it == null || it.name in shown }
        }.keys.sorted()

        if (toSend.isNotEmpty()) {
            toSend.forEach { key ->
                val written = recordHash(done.library.getValue(key))
                val row = rows.getValue(key)
                // The version others know is nowhere to be had any more, so this one replaces it.
                if (row.hash != written) rows[key] = row.copy(hash = written, taken = written, local = written, bundle = null, vector = row.vector.bumpedBy(me))
            }
            var batch = linkedMapOf<String, String>()
            var keys = mutableListOf<String>()
            suspend fun send() {
                if (batch.isEmpty()) return
                val bytes = json.encodeToString(BUNDLE, batch).encodeToByteArray()
                val name = nameOf(bytes) + ".json"
                folder.put("$ROOT/bundles/$name", bytes)
                held += name
                database.transaction {
                    keys.forEach { key -> rows[key] = rows.getValue(key).copy(bundle = name).also { save(key, it) } }
                }
                batch = linkedMapOf()
                keys = mutableListOf()
            }
            var size = 0
            toSend.forEach { key ->
                val text = done.library.getValue(key)
                batch[rows.getValue(key).hash] = text
                keys += key
                size += text.length
                if (size > BUNDLE_SIZE) { send(); size = 0 }
            }
            send()
        }

        // Pages that are already there whole are left alone, and only changed ones are sent.
        folder.makeFolder("$ROOT/devices/$me")
        val own = (folder.whole("$ROOT/devices/$me").orEmpty() - doubted.toSet()).toSet()
        val pages = pagesOf(rows.keys).map { keys ->
            val bytes = page(me, keys.associateWith(rows::getValue))
            val name = "p-${nameOf(bytes)}.json"
            if (name !in own) folder.put("$ROOT/devices/$me/$name", bytes)
            name
        }
        val broken = named(BROKEN).sorted()
        val head = json.encodeToString(SyncHead.serializer(), SyncHead(device = me, pages = pages, broken = broken)).encodeToByteArray()
        val name = nameOf(head) + ".json"
        // Known to have arrived, not only listed. It may have been cut short.
        if (ownHeads.firstOrNull()?.substringAfter('-') == name && setting(HEAD_SENT) == name) return toSend.size to tooLarge

        // Taken before it is used. A number cut off halfway is lost, never used twice.
        val number = number() + 1
        put(NUMBER, number.toString())
        folder.put("$ROOT/devices/$me/${number.toString().padStart(10, '0')}-$name", head)
        put(HEAD_SENT, name)
        // The one before stays, with its pages, for a device that is reading it now.
        ownHeads.drop(1).forEach { folder.delete("$ROOT/devices/$me/$it") }
        val kept = pages + setting(HEAD_PAGES)?.let { json.decodeFromString(NAMES, it) }.orEmpty()
        own.filter { PAGE_NAME.matches(it) && it !in kept }.forEach { folder.delete("$ROOT/devices/$me/$it") }
        put(HEAD_PAGES, json.encodeToString(NAMES, pages))
        return toSend.size to tooLarge
    }

    /**
     * The same keys go to the same page every time, so a page whose records have not changed is
     * the same file. There are more pages as the library grows, about a thousand records to each.
     */
    private fun pagesOf(keys: Collection<String>): List<List<String>> {
        var count = 1
        while (keys.size > count * PAGE_RECORDS) count *= 2
        return keys.sorted().groupBy { (recordHash(it).take(8).toLong(16) % count).toInt() }.entries.sortedBy { it.key }.map { it.value }
    }

    private fun page(me: String, rows: Map<String, Row>): ByteArray {
        val names = rows.values.flatMap { it.vector.keys + it.used.keys + it.gone.keys + it.goneUsed.keys }.distinct().sorted()
        val bundles = rows.values.mapNotNull { it.bundle }.distinct().sorted()
        val nameAt = names.withIndex().associate { it.value to it.index }
        val bundleAt = bundles.withIndex().associate { it.value to it.index }
        fun Vector.placed() = entries.map { nameAt.getValue(it.key) to it.value }.sortedBy { it.first }.toMap()
        return json.encodeToString(
            SyncPage.serializer(),
            SyncPage(
                device = me, devices = names, bundles = bundles,
                records = rows.keys.sorted().associateWith { key ->
                    rows.getValue(key).let {
                        SyncEntry(it.hash, it.bundle?.let(bundleAt::get), it.vector.placed(), it.used.placed(), it.gone.placed(), it.goneUsed.placed(), it.at)
                    }
                },
            ),
        ).encodeToByteArray()
    }

    /**
     * Before the recipes that show them, and again whenever one has gone from the folder.
     *
     * Gives back how many the server found too large, and the ones that are there. A recipe
     * without its picture is worth having, so a missing one does not hold up the rest.
     */
    private suspend fun sendPictures(
        folder: SyncFolder, library: Map<String, String>, doubted: Collection<String>, isNew: (key: String) -> Boolean,
    ): Pair<Int, Set<String>> {
        val named = library.mapNotNull { (key, text) -> SyncRecords.pictureIn(key, text)?.let { it.name to isNew(key) } }
        val wanted = named.map { it.first }.toSet()
        if (wanted.isEmpty()) return 0 to emptySet()
        var tooLarge = 0
        // Some servers do not say how long a file is, so one that was cut short looks like any
        // other. Until somebody has been told of a picture, it is sent again to be sure.
        val unsent = named.filter { it.second }.map { it.first }.toSet()
        val there = folder.list("$ROOT/pictures").orEmpty()
            .filter { if (it.size == null) it.name !in unsent else it.size == sizeIn(it.name) }
            .mapTo(mutableSetOf()) { it.name }
            .apply { removeAll(doubted.toSet()) }
        (wanted - there).forEach { name ->
            val bytes = pathWith(name)?.let(pictures::read) ?: return@forEach
            try {
                if (nameOf(bytes) == name) { folder.put("$ROOT/pictures/$name", bytes); there += name }
            } catch (error: SyncException) {
                if (error.problem != SyncProblem.TOO_LARGE) throw error
                tooLarge++
            }
        }
        return tooLarge to there
    }

    // Small things.

    private suspend fun libraries(folder: SyncFolder): List<String> =
        folder.list(ROOT).orEmpty().mapNotNull { MARKER.matchEntire(it.name)?.destructured }.map { (format, id) ->
            if (format.toInt() > SYNC_FORMAT) throw SyncException(SyncProblem.NEWER, "format $format")
            id
        }

    /** The names in a folder, less any file that is not as long as its name says. */
    private suspend fun SyncFolder.whole(path: String): List<String>? =
        list(path)?.filter { it.size == null || it.size == sizeIn(it.name) }?.map { it.name }

    private fun sizeIn(name: String): Long? = name.removeSuffix(".json").substringAfterLast('-').toLongOrNull()

    private fun nameOf(bytes: ByteArray) = "${Sha256.hex(bytes)}-${bytes.size}"

    /** Names of one device's lists, newest first. Anything else in there is not ours and is left alone. */
    private suspend fun heads(folder: SyncFolder, devices: List<RemoteFile>, device: String): List<String> =
        if (devices.none { it.name == device }) emptyList()
        else folder.whole("$ROOT/devices/$device").orEmpty().filter { HEAD.matches(it) }.sortedDescending()

    private fun numberOf(head: String): Int = head.substringBefore('-').toIntOrNull() ?: 0

    /**
     * Writes, and believes it only once it has been read back.
     *
     * A file that is already there whole is left alone. A listing may have missed it, and sending
     * it again over a bad connection could cut short the only good one. A read can come back wrong
     * once, so it takes two to decide. A write that fails leaves the file in doubt until one works.
     */
    private suspend fun SyncFolder.put(path: String, bytes: ByteArray) {
        val name = path.substringAfterLast('/')
        repeat(2) { if (read(path)?.contentEquals(bytes) == true) { doubt(name, false); return } }
        doubt(name, true)
        write(path, bytes)
        if (read(path)?.contentEquals(bytes) != true) throw SyncException(SyncProblem.DAMAGED, "did not read back")
        doubt(name, false)
    }

    /** Files this device failed to write. Until one is written whole it is not counted as there. */
    private fun doubts(): Set<String> = named(DOUBTED)

    private fun doubt(name: String, doubted: Boolean) = change(DOUBTED, name, doubted)

    /** Files this device could not read. Others are told, in case they have what was in them. */
    private fun noteBroken(name: String, broken: Boolean) = change(BROKEN, name, broken)

    /** The time of the exchange under way, for noting when something was noted. */
    private var noted = 0L

    private fun notes(setting: String): Map<String, Long> =
        setting(setting)?.let { runCatching { json.decodeFromString(NOTES, it) }.getOrNull() }.orEmpty()

    private fun named(setting: String): Set<String> = notes(setting).keys

    /**
     * Names whose file was gone or replaced never come up again to be cleared, so a note lasts a
     * month from the last time it was true, and the oldest go first when there are too many.
     */
    private fun change(setting: String, name: String, there: Boolean) {
        val now = notes(setting)
        val next = (if (there) now - name + (name to noted) else now - name)
            .filterValues { noted - it <= NOTE_LASTS }
            .entries.sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
            .take(MOST_NAMES).associate { it.key to it.value }
        if (next != now) put(setting, json.encodeToString(NOTES, next))
    }

    private fun library(): String = setting(LIBRARY).orEmpty()

    /** The file if it is there and is what its name says, or null. */
    private suspend fun SyncFolder.verified(path: String, name: String): ByteArray? =
        read(path)?.takeIf { nameOf(it) == name.removeSuffix(".json") }

    private fun hashOf(path: String): String? {
        val known = sync.syncPicture(path).executeAsOneOrNull()
        // A picture that cannot be read right now is not a picture that was taken away.
        val stamp = pictures.stamp(path) ?: return known?.hash
        if (known?.stamp == stamp) return known.hash
        val hash = nameOf(pictures.read(path) ?: return known?.hash)
        sync.putSyncPicture(path, stamp, hash)
        return hash
    }

    /** The path this recipe already has the picture under. */
    private fun pathHolding(need: PictureNeed): String? {
        val found = recipes.find(RecipeId(need.recipe)) ?: return null
        val path = when (need.kind) {
            SyncRecords.PHOTO -> found.userImagePath
            SyncRecords.PAGE -> found.pagePhotos.firstOrNull { it.position == need.position }?.path
            else -> found.imagePath
        }
        return path?.takeIf { pictures.stamp(it) != null && hashOf(it) == need.name }
    }

    private fun pathWith(hash: String): String? =
        sync.picturesHolding(hash).executeAsList()
            .firstOrNull { pictures.stamp(it) != null }

    private fun keep(need: PictureNeed, bytes: ByteArray): String {
        // The name says which picture, because pictures are cached by path.
        val base = when (need.kind) {
            SyncRecords.PHOTO -> userImageName(need.recipe)
            SyncRecords.PAGE -> pagePhotoName(need.recipe, need.position)
            else -> need.recipe
        }
        return pictures.write("$base-${need.name.take(12)}", bytes).also { path ->
            pictures.stamp(path)?.let { sync.putSyncPicture(path, it, need.name) }
        }
    }

    private fun rows(): Map<String, Row> = sync.syncRecords(library()).executeAsList().associate {
        it.key to Row(
            hash = it.hash, bundle = it.bundle, vector = json.decodeFromString(VECTOR, it.vector),
            used = json.decodeFromString(VECTOR, it.used), gone = json.decodeFromString(VECTOR, it.gone),
            goneUsed = json.decodeFromString(VECTOR, it.gone_used), at = it.changed_at,
            taken = it.taken_hash, local = it.local_hash,
        )
    }

    private fun save(key: String, row: Row) = sync.putSyncRecord(
        library(), key, row.hash, row.local, row.taken, row.bundle, json.encodeToString(VECTOR, row.vector),
        json.encodeToString(VECTOR, row.used), json.encodeToString(VECTOR, row.gone), json.encodeToString(VECTOR, row.goneUsed), row.at,
    )

    private fun becomeNewDevice() {
        put(DEVICE_ID, newId())
        put(NUMBER, "0")
    }

    private fun device(): String = setting(DEVICE_ID) ?: newId().also { put(DEVICE_ID, it) }
    private fun number(): Int = setting(NUMBER)?.toIntOrNull() ?: 0
    private fun setting(name: String): String? = settings.selectSetting(name).executeAsOneOrNull()
    private fun put(name: String, value: String) { settings.putSetting(name, value) }

    /** Tests name devices themselves, so that a run can be repeated. */
    @OptIn(ExperimentalUuidApi::class)
    internal var newId: () -> String = { Uuid.random().toHexString() }

    /** How many records to write before letting go of the library. Asked before each part. */
    internal var atOnce: () -> Int = { 200 }

    private companion object {
        /** Two exchanges at once on one device would each undo the other's bookkeeping. */
        val ONE_AT_A_TIME = Mutex()

        const val ROOT = "cuisson-sync"
        const val LIBRARY = "sync_library"
        const val DEVICE_ID = "sync_device"
        const val NUMBER = "sync_number"
        const val HEAD_SENT = "sync_head"
        const val HEAD_PAGES = "sync_head_pages"
        const val DOUBTED = "sync_doubted"
        const val BROKEN = "sync_broken"
        /** Enough to name every file of one bad day, and not so many that the list itself grows. */
        const val MOST_NAMES = 500
        const val NOTE_LASTS = 30L * 24 * 60 * 60 * 1000
        /** Records to a page. Pages come out at about 130 KB, far under the 1 MB some servers allow. */
        const val PAGE_RECORDS = 1000
        const val LAST = "sync_last"
        /** In characters. Well under the 1 MB many servers stop at, accents and all. */
        const val BUNDLE_SIZE = 250_000

        val DEVICE = Regex("[0-9a-f]{32}")
        val MARKER = Regex("library-([0-9]{1,4})-([0-9a-f]{32})")
        val HEAD = Regex("[0-9]{10}-[0-9a-f]{64}-[0-9]+\\.json")
        val BUNDLE_NAME = Regex("[0-9a-f]{64}-[0-9]+\\.json")
        val PICTURE_NAME = Regex("[0-9a-f]{64}-[0-9]+")
        val PAGE_NAME = Regex("p-[0-9a-f]{64}-[0-9]+\\.json")
        val NAMES = ListSerializer(String.serializer())
        val NOTES = MapSerializer(String.serializer(), Long.serializer())
        val BUNDLE = MapSerializer(String.serializer(), String.serializer())
        val VECTOR = MapSerializer(String.serializer(), Int.serializer())
    }
}
