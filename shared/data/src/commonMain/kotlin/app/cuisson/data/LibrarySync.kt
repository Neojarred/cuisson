package app.cuisson.data

import app.cuisson.data.db.CuissonDatabase
import app.cuisson.domain.RecipeId
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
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

/** What one device knows, whole. Written again under a new name each time it changes. */
@Serializable
internal data class SyncHead(val format: Int = SYNC_FORMAT, val device: String, val records: Map<String, SyncEntry>)

@Serializable
internal data class SyncEntry(
    val hash: String = "",
    val bundle: String? = null,
    val vector: Vector,
    val deleted: Boolean = false,
)

private const val SYNC_FORMAT = 1

/**
 * Keeps several devices' libraries the same through a folder the user owns.
 *
 * Under the chosen folder, in cuisson-sync:
 *
 *     library-<format>-<id>                        which library this is, all in the name
 *     devices/<device>/<number>-<hash>-<size>.json   what that device knows
 *     bundles/<hash>-<size>.json                   the records themselves, several to a file
 *     pictures/<hash>-<size>
 *
 * No file is ever given other contents. A device adds under names made from what is inside and
 * removes only its own old lists of what it knows, so two devices at once, a cut connection and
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
 * An edit beats a deletion. Two edits to one recipe keep both, the more recently changed one in
 * place and the other as a copy beside it.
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

    private data class Row(
        val hash: String,
        val local: String,
        val bundle: String?,
        val vector: Vector,
        val deleted: Boolean,
    )

    /**
     * Starts using [folder], joining the library already in it if there is one.
     *
     * Coming back to the same library goes on from where it left off.
     */
    suspend fun connect(folder: SyncFolder) = ONE_AT_A_TIME.withLock {
        listOf(ROOT, "$ROOT/devices", "$ROOT/bundles", "$ROOT/pictures").forEach { folder.makeFolder(it) }
        // Two devices starting at the same moment leave two. They share everything else, so
        // either will do.
        val library = libraries(folder).minOrNull() ?: newId().also {
            folder.put("$ROOT/library-$SYNC_FORMAT-$it", it.encodeToByteArray())
        }
        // Reading is not proof of being allowed to write.
        val trial = "$ROOT/devices/trial-${newId()}"
        folder.put(trial, trial.encodeToByteArray())
        folder.delete(trial)

        if (library != setting(LIBRARY)) database.transaction {
            sync.clearSyncRecords()
            sync.clearSyncSeen()
            sync.clearSyncWaiting()
            put(LIBRARY, library)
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
        // An unmounted disk shows an empty folder. Empty is never read as "all deleted".
        if (library !in libraries(folder)) throw SyncException(SyncProblem.ANOTHER_FOLDER, "no marker, or another")
        val devices = folder.list("$ROOT/devices") ?: throw SyncException(SyncProblem.ANOTHER_FOLDER, "no devices")
        val held = folder.whole("$ROOT/bundles")?.toMutableSet()
            ?: throw SyncException(SyncProblem.ANOTHER_FOLDER, "no bundles")

        val ownHeads = heads(folder, devices, device())
        if ((ownHeads.firstOrNull()?.let(::numberOf) ?: 0) > number()) {
            // This library was put back from an older copy of itself, or copied to a second
            // phone. Going on under the same name would reuse numbers others have seen.
            database.transaction { becomeNewDevice() }
        }
        val me = device()

        val arriving = if (receive) arriving(folder, devices, me) else Arriving()
        // Reading and hashing a picture takes a while, so not while the library is held still.
        recipes.all().forEach { recipe ->
            listOfNotNull(recipe.imagePath, recipe.userImagePath).forEach { hashOf(it) }
        }

        val merged = database.transactionWithResult { merge(arriving, me) }
        val sent = publish(folder, me, merged, held, ownHeads)
        put(LAST, now.toString())
        SyncReport(merged.received, sent.first, merged.copies, arriving.incomplete || merged.incomplete, sent.second)
    }

    fun lastSynced(): Long? = setting(LAST)?.toLongOrNull()

    // What the others wrote.

    private class Arriving(
        val heads: List<Triple<String, String, SyncHead>> = emptyList(),
        val contents: Map<String, String> = emptyMap(),
        /** Where a fetched picture was put, by recipe, kind and hash. */
        val pictures: Map<Triple<String, String, String>, String> = emptyMap(),
        val incomplete: Boolean = false,
    )

    private suspend fun arriving(folder: SyncFolder, devices: List<RemoteFile>, me: String): Arriving {
        val seen = sync.syncSeen().executeAsList().associate { it.device to it.head }
        val known = rows()
        var incomplete = false

        val news = devices.map { it.name }.filter { it != me && DEVICE.matches(it) }.sorted().mapNotNull { other ->
            for (name in heads(folder, devices, other)) {
                if (seen[other] == name) break
                val head = folder.verified("$ROOT/devices/$other/$name", name.substringAfter('-'))
                if (head == null) { incomplete = true; continue }
                val read = json.decodeFromString(SyncHead.serializer(), head.decodeToString())
                if (read.format > SYNC_FORMAT) throw SyncException(SyncProblem.NEWER, "format ${read.format}")
                return@mapNotNull Triple(other, name, read)
            }
            null
        }

        // Whatever might be needed. Which of it is gets decided later, with the library held still.
        val wanted = news.flatMap { (_, _, head) ->
            head.records.filter { (key, entry) ->
                val row = known[key]
                !entry.deleted && (row == null || row.deleted ||
                    (row.hash != entry.hash && entry.vector.comparedTo(row.vector) != Order.BEFORE))
            }.values
        }.distinctBy { it.hash }
        val contents = mutableMapOf<String, String>()
        wanted.groupBy { it.bundle }.forEach { (bundle, entries) ->
            val bytes = bundle?.takeIf { BUNDLE_NAME.matches(it) }?.let { folder.verified("$ROOT/bundles/$it", it) }
            if (bytes == null) { incomplete = true; return@forEach }
            val inside = json.decodeFromString(BUNDLE, bytes.decodeToString())
            entries.forEach { entry -> inside[entry.hash]?.let { contents[entry.hash] = it } ?: run { incomplete = true } }
        }

        val fetched = mutableMapOf<Triple<String, String, String>, String>()
        suspend fun fetch(recipe: String, kind: String, hash: String?) {
            if (hash == null || !PICTURE_NAME.matches(hash)) return
            val which = Triple(recipe, kind, hash)
            if (which in fetched || pathHolding(recipe, kind, hash) != null) return
            val bytes = folder.verified("$ROOT/pictures/$hash", hash)
            if (bytes == null) { incomplete = true; return }
            fetched[which] = keep(recipe, kind, hash, bytes)
        }
        news.forEach { (_, _, head) ->
            head.records.filterKeys { it.startsWith("${SyncRecords.RECIPE}/") }.values.forEach { entry ->
                val recipe = contents[entry.hash]?.let { json.decodeFromString(ExportRecipe.serializer(), it) } ?: return@forEach
                fetch(recipe.id, SyncRecords.PUBLISHERS, recipe.image)
                fetch(recipe.id, SyncRecords.OWN, recipe.userImage)
            }
        }
        // Pictures that had not arrived last time.
        sync.syncWaiting().executeAsList().forEach { fetch(it.recipe_id, it.kind, it.hash) }
        return Arriving(news, contents, fetched, incomplete)
    }

    // Both together.

    private class Merged(
        val rows: MutableMap<String, Row>,
        val library: Map<String, String>,
        val received: Int,
        val copies: Int,
        val incomplete: Boolean,
    )

    private fun merge(arriving: Arriving, me: String): Merged {
        val before = rows()
        val rows = before.toMutableMap()
        val library = records.all(::hashOf).toMutableMap()

        // What was changed here since the last time.
        (library.keys + rows.keys).forEach { key ->
            val now = library[key]?.let(::hash) ?: ""
            val row = rows[key]
            when {
                row == null -> rows[key] = Row(now, now, null, mapOf(me to 1), false)
                row.local == now -> Unit
                now == "" -> rows[key] = row.copy(hash = "", local = "", bundle = null, vector = row.vector.bumpedBy(me), deleted = true)
                else -> rows[key] = Row(now, now, null, row.vector.bumpedBy(me), false)
            }
        }

        var incomplete = false
        var received = 0
        var copies = 0
        val touched = mutableSetOf<String>()

        fun picture(recipe: String, kind: String, hash: String): String? =
            pathHolding(recipe, kind, hash) ?: arriving.pictures[Triple(recipe, kind, hash)]

        fun take(key: String, content: String) {
            records.take(key, content, ::picture)
            library[key] = content
            touched += key
        }

        arriving.heads.forEach { (other, name, head) ->
            var whole = true
            // Recipes where one side deleted and the other went on working.
            val saved = mutableSetOf<String>()
            val inOrder = head.records.keys.sortedWith(
                compareBy({ key -> SyncRecords.ORDER.indexOf(key.substringBefore('/')).let { if (it < 0) 99 else it } }, { it })
            )
            for (key in inOrder) {
                val theirs = head.records.getValue(key)
                val mine = rows[key]
                val kind = key.substringBefore('/')
                val parent = if (kind == SyncRecords.COOK || kind == SyncRecords.CHANGE) key.split('/')[1] else null

                if (mine == null) {
                    if (theirs.deleted) {
                        rows[key] = Row("", "", null, theirs.vector, true)
                        continue
                    }
                    val content = arriving.contents[theirs.hash]
                    if (content == null) { whole = false; continue }
                    take(key, content)
                    rows[key] = Row(theirs.hash, "", theirs.bundle, theirs.vector, false)
                    received++
                    continue
                }

                if (kind == SyncRecords.RECIPE && beingEdited(RecipeId(key.substringAfter('/'))) &&
                    theirs.hash != mine.hash && theirs.vector.comparedTo(mine.vector) != Order.BEFORE
                ) { whole = false; continue }

                val together = mine.vector.with(theirs.vector)
                if (mine.deleted == theirs.deleted && (mine.deleted || mine.hash == theirs.hash)) {
                    rows[key] = mine.copy(vector = together)
                    continue
                }
                val order = theirs.vector.comparedTo(mine.vector)
                when {
                    // What hung off a recipe that was saved from deletion is saved with it.
                    parent in saved && mine.deleted && !theirs.deleted -> {
                        val content = arriving.contents[theirs.hash]
                        if (content == null) { whole = false; continue }
                        take(key, content)
                        rows[key] = Row(theirs.hash, "", theirs.bundle, together.bumpedBy(me), false)
                    }
                    parent in saved && theirs.deleted && !mine.deleted ->
                        rows[key] = mine.copy(vector = together.bumpedBy(me))

                    order == Order.BEFORE -> Unit

                    order == Order.AFTER && theirs.deleted -> {
                        records.drop(key)
                        library -= key
                        touched += key
                        rows[key] = Row("", "", null, theirs.vector, true)
                        received++
                    }
                    order != Order.AFTER && theirs.deleted -> {
                        if (kind == SyncRecords.RECIPE) saved += key.substringAfter('/')
                        rows[key] = mine.copy(vector = together)
                    }
                    else -> {
                        val content = arriving.contents[theirs.hash]
                        if (content == null) { whole = false; continue }
                        if (order == Order.AFTER || mine.deleted) {
                            if (mine.deleted && order != Order.AFTER && kind == SyncRecords.RECIPE) saved += key.substringAfter('/')
                            take(key, content)
                            rows[key] = Row(theirs.hash, "", theirs.bundle, together, false)
                            received++
                            continue
                        }
                        val ours = library[key]
                        if (ours == null) {
                            // A kind of record this version does not know. Either will do, the same everywhere.
                            if (theirs.hash > mine.hash) rows[key] = mine.copy(hash = theirs.hash, bundle = theirs.bundle, vector = together)
                            else rows[key] = mine.copy(vector = together)
                            continue
                        }
                        val settled = settle(kind, ours, content)
                        val hash = hash(settled.kept)
                        if (settled.kept != ours) take(key, settled.kept)
                        rows[key] = Row(
                            hash = hash,
                            local = mine.local,
                            bundle = when (hash) { mine.hash -> mine.bundle; theirs.hash -> theirs.bundle; else -> null },
                            vector = together,
                            deleted = false,
                        )
                        received++
                        settled.copy?.let { copy ->
                            val copyKey = "${SyncRecords.RECIPE}/${copy.id}"
                            // Already made here or by another device, and perhaps thrown away since.
                            if (copyKey !in rows) {
                                val original = key.substringAfter('/')
                                records.take(copyKey, json.encodeToString(ExportRecipe.serializer(), copy)) { recipe, which, wanted ->
                                    val from = arriving.pictures[Triple(original, which, wanted)] ?: pathWith(wanted)
                                    from?.let(pictures::read)?.let { keep(recipe, which, wanted, it) }
                                }
                                val text = json.encodeToString(ExportRecipe.serializer(), copy)
                                library[copyKey] = text
                                touched += copyKey
                                rows[copyKey] = Row(hash(text), "", null, mapOf(me to 1), false)
                                copies++
                            }
                        }
                    }
                }
            }
            if (whole) sync.putSyncSeen(other, name) else incomplete = true
        }

        sync.syncWaiting().executeAsList().filterNot { beingEdited(RecipeId(it.recipe_id)) }.forEach { waiting ->
            val path = arriving.pictures[Triple(waiting.recipe_id, waiting.kind, waiting.hash)] ?: return@forEach
            if (waiting.kind == SyncRecords.OWN) sync.setOwnPicture(path, waiting.recipe_id)
            else sync.setPublisherPicture(path, waiting.recipe_id)
            sync.dropSyncWaiting(waiting.recipe_id, waiting.kind)
            touched += "${SyncRecords.RECIPE}/${waiting.recipe_id}"
        }
        if (touched.isNotEmpty()) records.settle { rows[it]?.deleted == true }

        // How this device writes what it just took in. Usually exactly as it came.
        val after = if (touched.isEmpty()) library else records.all(::hashOf)
        touched.forEach { key -> rows[key]?.let { rows[key] = it.copy(local = after[key]?.let(::hash) ?: "") } }
        // Gone along with something else, as a recipe's cooking record goes with the recipe. The
        // others have to be told, or they would keep what this device no longer has.
        (library.keys - after.keys).filter { it.substringBefore('/') in SyncRecords.KNOWN }.forEach { key ->
            val row = rows[key]?.takeUnless { it.deleted } ?: return@forEach
            rows[key] = Row("", "", null, row.vector.bumpedBy(me), true)
        }
        rows.forEach { (key, row) -> if (before[key] != row) save(key, row) }
        return Merged(rows, after, received, copies, incomplete)
    }

    // What the others may read.

    private suspend fun publish(
        folder: SyncFolder,
        me: String,
        merged: Merged,
        held: MutableSet<String>,
        ownHeads: List<String>,
    ): Pair<Int, Int> {
        val rows = merged.rows
        // New here, or gone from the folder: a NAS restored from last month has lost some.
        val tooLarge = sendPictures(folder, merged.library.filterKeys { rows[it]?.deleted == false })
        val toSend = rows.filter { (key, row) ->
            !row.deleted && (row.bundle == null || row.bundle !in held) && merged.library[key] != null
        }.keys.sorted()

        if (toSend.isNotEmpty()) {
            toSend.forEach { key ->
                val written = hash(merged.library.getValue(key))
                val row = rows.getValue(key)
                // The version others know is nowhere to be had any more, so this one replaces it.
                if (row.hash != written) rows[key] = Row(written, written, null, row.vector.bumpedBy(me), false)
            }
            var batch = linkedMapOf<String, String>()
            var keys = mutableListOf<String>()
            suspend fun send() {
                if (batch.isEmpty()) return
                val bytes = json.encodeToString(BUNDLE, batch).encodeToByteArray()
                val name = nameOf(bytes) + ".json"
                if (name !in held) folder.put("$ROOT/bundles/$name", bytes)
                held += name
                database.transaction {
                    keys.forEach { key -> rows[key] = rows.getValue(key).copy(bundle = name).also { save(key, it) } }
                }
                batch = linkedMapOf()
                keys = mutableListOf()
            }
            var size = 0
            toSend.forEach { key ->
                val text = merged.library.getValue(key)
                batch[rows.getValue(key).hash] = text
                keys += key
                size += text.length
                if (size > BUNDLE_SIZE) { send(); size = 0 }
            }
            send()
        }

        val head = json.encodeToString(
            SyncHead.serializer(),
            SyncHead(
                device = me,
                records = rows.keys.sorted().associateWith { key ->
                    rows.getValue(key).let { SyncEntry(it.hash, it.bundle, it.vector.toList().sortedBy { (device) -> device }.toMap(), it.deleted) }
                },
            ),
        ).encodeToByteArray()
        val name = nameOf(head) + ".json"
        if (ownHeads.firstOrNull()?.substringAfter('-') == name) return toSend.size to tooLarge

        folder.makeFolder("$ROOT/devices/$me")
        // Taken before it is used. A number cut off halfway is lost, never used twice.
        val number = number() + 1
        put(NUMBER, number.toString())
        folder.put("$ROOT/devices/$me/${number.toString().padStart(10, '0')}-$name", head)
        // The one before stays for a device that is reading it now.
        ownHeads.drop(1).forEach { folder.delete("$ROOT/devices/$me/$it") }
        return toSend.size to tooLarge
    }

    /**
     * Before the recipes that show them, and again whenever one has gone from the folder.
     *
     * Gives back how many the server found too large. A recipe without its picture is worth
     * having, so those do not hold up the rest.
     */
    private suspend fun sendPictures(folder: SyncFolder, library: Map<String, String>): Int {
        val wanted = library.filterKeys { it.startsWith("${SyncRecords.RECIPE}/") }.values.flatMap { text ->
            val recipe = json.decodeFromString(ExportRecipe.serializer(), text)
            listOfNotNull(recipe.image, recipe.userImage)
        }.toSet()
        if (wanted.isEmpty()) return 0
        var tooLarge = 0
        (wanted - folder.whole("$ROOT/pictures").orEmpty()).forEach { name ->
            val bytes = pathWith(name)?.let(pictures::read) ?: return@forEach
            try {
                if (nameOf(bytes) == name) folder.put("$ROOT/pictures/$name", bytes)
            } catch (error: SyncException) {
                if (error.problem != SyncProblem.TOO_LARGE) throw error
                tooLarge++
            }
        }
        return tooLarge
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

    /** Writes, and believes it only once it has been read back. */
    private suspend fun SyncFolder.put(path: String, bytes: ByteArray) {
        write(path, bytes)
        if (read(path)?.contentEquals(bytes) != true) throw SyncException(SyncProblem.DAMAGED, "did not read back")
    }

    /** The file if it is there and is what its name says, or null. */
    private suspend fun SyncFolder.verified(path: String, name: String): ByteArray? =
        read(path)?.takeIf { nameOf(it) == name.removeSuffix(".json") }

    private fun hash(text: String) = Sha256.hex(text.encodeToByteArray())

    private fun hashOf(path: String): String? {
        val known = sync.syncPicture(path).executeAsOneOrNull()
        // A picture that cannot be read right now is not a picture that was taken away.
        val stamp = pictures.stamp(path) ?: return known?.hash
        if (known?.stamp == stamp) return known.hash
        val hash = nameOf(pictures.read(path) ?: return known?.hash)
        sync.putSyncPicture(path, stamp, hash)
        return hash
    }

    private fun pathHolding(recipe: String, kind: String, hash: String): String? {
        val found = recipes.find(RecipeId(recipe)) ?: return null
        return (if (kind == SyncRecords.OWN) found.userImagePath else found.imagePath)
            ?.takeIf { pictures.stamp(it) != null && hashOf(it) == hash }
    }

    private fun pathWith(hash: String): String? =
        sync.picturesHolding(hash).executeAsList()
            .firstOrNull { pictures.stamp(it) != null }

    private fun keep(recipe: String, kind: String, hash: String, bytes: ByteArray): String {
        // The name says which picture, because pictures are cached by path.
        val name = (if (kind == SyncRecords.OWN) userImageName(recipe) else recipe) + "-" + hash.take(12)
        return pictures.write(name, bytes).also { path ->
            pictures.stamp(path)?.let { sync.putSyncPicture(path, it, hash) }
        }
    }

    private fun rows(): Map<String, Row> = sync.syncRecords().executeAsList().associate {
        it.key to Row(it.hash, it.local_hash, it.bundle, json.decodeFromString(VECTOR, it.vector), it.deleted == 1L)
    }

    private fun save(key: String, row: Row) = sync.putSyncRecord(
        key, row.hash, row.local, row.bundle, json.encodeToString(VECTOR, row.vector), if (row.deleted) 1L else 0L,
    )

    private fun becomeNewDevice() {
        put(DEVICE_ID, newId())
        put(NUMBER, "0")
    }

    private fun device(): String = setting(DEVICE_ID) ?: newId().also { put(DEVICE_ID, it) }
    private fun number(): Int = setting(NUMBER)?.toIntOrNull() ?: 0
    private fun setting(name: String): String? = settings.selectSetting(name).executeAsOneOrNull()
    private fun put(name: String, value: String) { settings.putSetting(name, value) }

    @OptIn(ExperimentalUuidApi::class)
    private fun newId(): String = Uuid.random().toHexString()

    private companion object {
        /** Two exchanges at once on one device would each undo the other's bookkeeping. */
        val ONE_AT_A_TIME = Mutex()

        const val ROOT = "cuisson-sync"
        const val LIBRARY = "sync_library"
        const val DEVICE_ID = "sync_device"
        const val NUMBER = "sync_number"
        const val LAST = "sync_last"
        /** In characters. Well under the 1 MB many servers stop at, accents and all. */
        const val BUNDLE_SIZE = 250_000

        val DEVICE = Regex("[0-9a-f]{32}")
        val MARKER = Regex("library-([0-9]{1,4})-([0-9a-f]{32})")
        val HEAD = Regex("[0-9]{10}-[0-9a-f]{64}-[0-9]+\\.json")
        val BUNDLE_NAME = Regex("[0-9a-f]{64}-[0-9]+\\.json")
        val PICTURE_NAME = Regex("[0-9a-f]{64}-[0-9]+")
        val BUNDLE = MapSerializer(String.serializer(), String.serializer())
        val VECTOR = MapSerializer(String.serializer(), Int.serializer())
    }
}
