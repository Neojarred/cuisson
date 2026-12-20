package app.cuisson.data

/**
 * Which devices' changes a record holds, as how many each has made to it.
 *
 * This is what tells an ordinary edit from a clash. No clock is asked, because a phone with the
 * wrong date would win every time.
 */
internal typealias Vector = Map<String, Int>

internal enum class Order { SAME, BEFORE, AFTER, APART }

/** How [this] stands to [other]. AFTER holds everything the other does and more. */
internal fun Vector.comparedTo(other: Vector): Order {
    val more = any { (device, count) -> count > (other[device] ?: 0) }
    val less = other.any { (device, count) -> count > (this[device] ?: 0) }
    return when {
        more && less -> Order.APART
        more -> Order.AFTER
        less -> Order.BEFORE
        else -> Order.SAME
    }
}

internal fun Vector.with(other: Vector): Vector =
    (keys + other.keys).associateWith { maxOf(this[it] ?: 0, other[it] ?: 0) }

internal fun Vector.bumpedBy(device: String): Vector = this + (device to (this[device] ?: 0) + 1)

/** [kept] goes on under the same key. [copy] is a recipe to keep beside it. */
internal class Settled(val kept: String, val copy: ExportRecipe? = null)

/**
 * Two devices changed the same record without knowing of each other.
 *
 * Every device that sees the clash has to settle it the same way on its own, so nothing here
 * depends on which of the two is its own.
 */
internal fun settle(kind: String, one: String, other: String): Settled {
    val json = SyncRecords.JSON
    fun hashOf(text: String) = Sha256.hex(text.encodeToByteArray())

    /** The later by its own date, and by its hash where the dates are equal. */
    fun <T> later(read: (String) -> T, date: (T) -> Long): Settled =
        Settled(listOf(one, other).maxWith(compareBy<String>({ date(read(it)) }, { hashOf(it) })))

    return when (kind) {
        SyncRecords.RECIPE -> {
            val (kept, lost) = listOf(one, other)
                .map { it to json.decodeFromString(ExportRecipe.serializer(), it) }
                .sortedWith(compareByDescending<Pair<String, ExportRecipe>> { it.second.updatedAt }.thenByDescending { hashOf(it.first) })
                .map { it.second }
            val photosAgree = kept.userImage == null || lost.userImage == null || kept.userImage == lost.userImage
            if (kept.asWritten() == lost.asWritten() && photosAgree) {
                // Only filed, tagged or photographed differently. Nobody wants two recipes for that.
                val both = kept.copy(
                    tags = (kept.tags + lost.tags).distinctBy { it.lowercase() }.sorted(),
                    image = kept.image ?: lost.image,
                    userImage = kept.userImage ?: lost.userImage,
                )
                Settled(json.encodeToString(ExportRecipe.serializer(), both))
            } else {
                Settled(json.encodeToString(ExportRecipe.serializer(), kept), lost.asCopy())
            }
        }
        SyncRecords.COOK -> {
            val (a, b) = listOf(one, other).sorted().map { json.decodeFromString(ExportCookEntry.serializer(), it) }
            val notes = listOfNotNull(a.note, b.note).distinct()
            val both = a.copy(
                rating = listOfNotNull(a.rating, b.rating).maxOrNull(),
                // One inside the other is the same note, further along.
                note = notes.filter { note -> notes.none { it != note && note in it } }
                    .joinToString("\n").takeIf { it.isNotEmpty() },
            )
            Settled(json.encodeToString(ExportCookEntry.serializer(), both))
        }
        SyncRecords.LIST -> later({ json.decodeFromString(SyncList.serializer(), it) }, { it.lastUsedAt })
        SyncRecords.CORRECTION -> later({ json.decodeFromString(ExportCorrection.serializer(), it) }, { it.createdAt })
        // The name of a shelf, an aisle, an amount typed over a sum. One of the two, the same everywhere.
        else -> Settled(maxOf(one, other, compareBy { hashOf(it) }))
    }
}

/** What somebody wrote or changed in the recipe itself, leaving out where it is and what is on it. */
private fun ExportRecipe.asWritten() =
    copy(updatedAt = 0, tags = emptyList(), chapterId = null, image = null, userImage = null)

/** The same copy with the same ids on every device, or each would make its own. */
private fun ExportRecipe.asCopy(): ExportRecipe {
    val text = SyncRecords.JSON.encodeToString(ExportRecipe.serializer(), this)
    val hex = Sha256.hex(text.encodeToByteArray())
    val copyId = listOf(8, 4, 4, 4, 12).fold("" to 0) { (made, at), size ->
        (if (made.isEmpty()) "" else "$made-") + hex.substring(at, at + size) to at + size
    }.first
    return copy(
        id = copyId,
        title = "$title (copy)",
        ingredients = ingredients.mapIndexed { index, line -> line.copy(id = "$copyId-i$index") },
        steps = steps.mapIndexed { index, step -> step.copy(id = "$copyId-s$index") },
    )
}
