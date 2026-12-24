package app.cuisson.data

/**
 * What is known of one record. See the table sync_record, which keeps these.
 *
 * A deletion says what it deletes, as everything whoever deleted it had seen: [gone] of the
 * changes and [goneUsed] of the uses. The record is deleted while that covers all there is. One
 * change or one use that nobody has deleted is enough to keep it, in whatever order devices hear
 * of either.
 */
internal data class Row(
    /** The version agreed on. Empty when there is none anybody could send. */
    val hash: String,
    /** A file holding this version, or null when it has yet to be sent. */
    val bundle: String?,
    val vector: Vector,
    /**
     * Which devices have used the thing, as counts. Cooking a recipe or writing on a list does not
     * change either, and is still a reason not to let somebody else's deletion take it.
     */
    val used: Vector = emptyMap(),
    val gone: Vector = emptyMap(),
    val goneUsed: Vector = emptyMap(),
    /** When it was changed, by the clock of the device that did. Only ever settles a clash. */
    val at: Long = 0,
    val taken: String = "",
    val local: String = "",
) {
    val deleted: Boolean get() = vector.isWithin(gone) && used.isWithin(goneUsed)
}

/** What merging comes to. Nothing has been done yet. */
internal class Merged(
    val rows: Map<String, Row>,
    /** Records to write into the library, what they hang off first. */
    val takes: Map<String, String>,
    val drops: List<String>,
    /** Versions to fetch, with the file each is in, before this can be done whole. */
    val needs: Map<String, String>,
    val pictures: Set<PictureNeed>,
    /** Devices whose news could not all be used, and has to be read again. */
    val unfinished: Set<String>,
    val incomplete: Boolean,
    val copies: Int,
    /** Some of what is new here was left for another go. */
    val more: Boolean,
)

/** [position] tells one printed page from the next. A recipe has only one of any other picture. */
internal data class PictureNeed(val recipe: String, val kind: String, val name: String, val position: Int = 0)

/**
 * Works out what this device's library should become, from what it knows, what is in the library
 * now and what the others say. Looks at nothing else and changes nothing.
 *
 * A record that hangs off another, as a cooking entry hangs off its recipe, is not marked as
 * deleted when the other is. It is only out of sight, so that if the recipe turns out to be kept
 * after all, everything that hung off it is too, on every device and in whatever order they
 * hear of it.
 */
internal fun merge(
    before: Map<String, Row>,
    library: Map<String, String>,
    dates: Map<String, Long>,
    heads: List<Pair<String, Map<String, Row>>>,
    content: (hash: String) -> String?,
    hasPicture: (name: String) -> Boolean,
    isWhole: (bundle: String) -> Boolean,
    beingEdited: (key: String) -> Boolean,
    me: String,
    now: Long,
    receive: Boolean = true,
    atOnce: Int = Int.MAX_VALUE,
): Merged {
    val rows = before.toMutableMap()
    val made = mutableMapOf<String, String>()
    val needs = mutableMapOf<String, String>()
    val pictures = mutableSetOf<PictureNeed>()
    val unfinished = mutableSetOf<String>()
    var incomplete = false
    var copies = 0
    var more = false

    fun textOf(row: Row): String? = made[row.hash] ?: content(row.hash) ?: null.also {
        row.bundle?.let { needs[row.hash] = it }
        incomplete = true
    }

    val children by lazy { before.keys.flatMap { child -> SyncRecords.parentsOf(child).map { it to child } }.groupBy({ it.first }, { it.second }) }

    /**
     * What other devices did with [key] that never reached this library. Asked when [key] has just
     * been deleted here, which took everything hanging off it out of the library too, so what was
     * there is what the last exchange left there.
     */
    fun unseenUses(key: String): Vector = children[key].orEmpty()
        .filter { it.substringBefore('/') in SyncRecords.USES }
        .mapNotNull { before[it]?.takeIf { row -> !row.deleted && row.local == "" }?.vector }
        .fold(emptyMap<String, Int>()) { all, vector -> all.added(vector) }

    // What the user changed here since the last time.
    (library.keys + before.keys).forEach { key ->
        val text = library[key]
        val current = text?.let(::recordHash) ?: ""
        val row = before[key]
        val parents = SyncRecords.parentsOf(key)
        val parentGone = parents.any { it !in library }
        when {
            row == null -> if (!parentGone)
                rows[key] = Row(current, null, mapOf(me to 1), at = dates[key] ?: now, taken = current, local = current)
            row.local == current -> {
                // A version that was never sent and is not here any more cannot be had again.
                if (current == "" && row.bundle == null && row.hash != "") rows[key] = row.copy(hash = "", taken = "")
                return@forEach
            }
            current == "" -> {
                // Not deleted when it only went out of sight with what it hangs off. A deletion
                // covers the uses whose records are here, and not those only heard of.
                val seen = if (parentGone) row else row.copy(
                    gone = row.vector.with(row.gone),
                    goneUsed = row.used.less(unseenUses(key)).with(row.goneUsed),
                )
                rows[key] = seen.copy(hash = if (row.bundle == null) "" else row.hash, taken = "", local = "")
                return@forEach
            }
            else -> rows[key] = row.copy(
                hash = current, bundle = null, vector = row.vector.bumpedBy(me), at = dates[key] ?: now,
                taken = current, local = current,
            )
        }
        if (key.substringBefore('/') in SyncRecords.USES) parents.forEach { parent ->
            // Read from rows, because several things may have been done with it.
            if (parent in before && parent in library) rows[parent]?.let { rows[parent] = it.copy(used = it.used.bumpedBy(me)) }
        }
    }

    // The pages of a recipe are deleted together, on a phone that may not have received them all.
    // One that never arrived here is meant too, or it would turn up the day after.
    rows.keys.filter { key ->
        key.startsWith("${SyncRecords.PAGE}/") && key !in library && rows.getValue(key).deleted && before[key]?.deleted == false &&
            before[key]?.local != ""
    }.map { it.substringBeforeLast('/') + "/" }.toSet().forEach { pages ->
        if (library.keys.none { it.startsWith(pages) }) before.filterKeys { it.startsWith(pages) }.forEach { (key, row) ->
            if (!row.deleted && row.local == "") rows[key] = row.copy(gone = row.vector.with(row.gone), taken = "")
        }
    }

    // As things stood before anybody else was heard, for what has to be heard again.
    val ownRows = rows.toMap()
    val madeHere = mutableMapOf<String, String>()
    val copied = mutableSetOf<String>()

    heads.forEach { (device, theirs) ->
        theirs.forEach theirs@{ (key, other) ->
            val mine = rows[key]
            if (mine == null) {
                rows[key] = other.copy(taken = "", local = "")
                return@theirs
            }
            val order = other.vector.comparedTo(mine.vector)
            // Uses and deletions simply add up. Changes add up only between versions that can be
            // read: a version nobody can have says nothing about the others.
            fun Row.plus(from: Row, changes: Boolean) = copy(
                vector = if (changes) vector.with(from.vector) else vector,
                used = used.with(from.used), gone = gone.with(from.gone), goneUsed = goneUsed.with(from.goneUsed),
                at = if (changes) maxOf(at, from.at) else at,
            )
            val both = mine.plus(other, changes = true)
            fun theirs() = both.copy(hash = other.hash, bundle = other.bundle)

            val result: Row? = when {
                // The same version may be in several files, if one was cut short and sent again.
                mine.hash == other.hash -> both.copy(
                    bundle = listOfNotNull(mine.bundle, other.bundle).let { files -> files.firstOrNull(isWhole) ?: files.firstOrNull() }
                )
                other.hash == "" -> mine.plus(other, changes = false)
                mine.hash == "" -> other.copy(taken = mine.taken, local = mine.local).plus(mine, changes = false)
                order == Order.BEFORE -> both.copy(at = mine.at)
                // Something is in the library to be replaced, so not before the new text is here.
                order == Order.AFTER ->
                    if (mine.local != "" && !both.deleted && textOf(other) == null) null else theirs().copy(at = other.at)
                // Nobody will see it, or nobody here can read it. Either will do, the same everywhere.
                both.deleted || key.substringBefore('/') !in SyncRecords.KNOWN ->
                    if (maxOf(mine, other, compareBy({ it.at }, { it.hash })) === mine) both else theirs()
                // Settled once the editor is closed, so that no copy is made of what it replaces.
                beingEdited(key) -> null
                else -> {
                    val ours = if (mine.local == mine.hash) library[key] else textOf(mine)
                    val others = textOf(other)
                    if (ours == null || others == null) null else {
                        val settled = settle(key.substringBefore('/'), ours to mine.at, others to other.at)
                        val hash = recordHash(settled.kept)
                        made[hash] = settled.kept
                        settled.copy?.let { copy ->
                            if ("${SyncRecords.RECIPE}/${copy.id}" !in rows) {
                                copies++
                                val text = SyncRecords.JSON.encodeToString(ExportRecipe.serializer(), copy)
                                val beside = SyncRecords.beside(library, key.substringAfter('/'), copy.id)
                                (beside + ("${SyncRecords.RECIPE}/${copy.id}" to text)).forEach { (copyKey, copyText) ->
                                    val copyHash = recordHash(copyText)
                                    made[copyHash] = copyText
                                    // Named after the copy, so that every device making it makes the same one,
                                    // and a deletion or an edit of it anywhere covers them all.
                                    rows[copyKey] = Row(copyHash, null, mapOf(copy.id to 1), at = minOf(mine.at, other.at))
                                    copied += copyKey
                                }
                            }
                        }
                        both.copy(
                            hash = hash,
                            bundle = when (hash) { mine.hash -> mine.bundle; other.hash -> other.bundle; else -> null },
                        ).also { if (it.bundle == null) madeHere[key] = device }
                    }
                }
            }
            when {
                result == null -> unfinished += device
                (result.hash != mine.hash || result.deleted != mine.deleted) && beingEdited(key) -> unfinished += device
                else -> rows[key] = result
            }
        }
    }

    // What that makes of the library.
    val takes = linkedMapOf<String, String>()
    val drops = mutableListOf<String>()
    if (receive) {
        val present = mutableSetOf<String>()
        rows.keys.filter { it.substringBefore('/') in SyncRecords.KNOWN }
            .sortedWith(SyncRecords.ORDER)
            .forEach { key ->
                val row = rows.getValue(key)
                val here = key in library
                if (row.deleted || row.hash == "" || SyncRecords.parentsOf(key).any { it !in present }) {
                    if (here) drops += key
                    return@forEach
                }
                if (here) present += key
                if (here && row.taken == row.hash) return@forEach
                // Only what is new here and safely in a file can wait. If a changed record did, an
                // edit made here in the meantime would count as having seen the change, and win.
                if (takes.size >= atOnce && !here && row.bundle != null) { more = true; return@forEach }
                val text = textOf(row) ?: return@forEach
                SyncRecords.pictureIn(key, text)?.let { picture ->
                    if (!hasPicture(picture.name)) { pictures += picture; incomplete = true; return@forEach }
                }
                takes[key] = text
                present += key
            }
    }
    // A version made here by settling a clash exists nowhere else. If it could not go into the
    // library, it is not kept as agreed: whatever said otherwise is heard again later instead.
    madeHere.keys.filter { key ->
        // A version deleted since is settled for good: there is nothing left to write.
        key !in takes && rows[key]?.deleted == false && library[key]?.let(::recordHash) != rows[key]?.hash && key !in copied
    }.forEach { key ->
        ownRows[key]?.let { rows[key] = it } ?: rows.remove(key)
        heads.filter { (_, theirs) -> key in theirs }.forEach { unfinished += it.first }
    }
    return Merged(rows, takes, drops.reversed(), needs, pictures, unfinished, incomplete || unfinished.isNotEmpty(), copies, more)
}
