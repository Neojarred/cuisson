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

/** Whether [other] holds everything this does. */
internal fun Vector.isWithin(other: Vector): Boolean = all { (device, count) -> count <= (other[device] ?: 0) }

internal fun Vector.with(other: Vector): Vector =
    (keys + other.keys).associateWith { maxOf(this[it] ?: 0, other[it] ?: 0) }

/** Counts added up, as for several records each done by somebody. */
internal fun Vector.added(other: Vector): Vector = (keys + other.keys).associateWith { (this[it] ?: 0) + (other[it] ?: 0) }

/** Counts taken away, never below nothing. */
internal fun Vector.less(other: Vector): Vector =
    mapValues { (device, count) -> (count - (other[device] ?: 0)).coerceAtLeast(0) }.filterValues { it > 0 }

internal fun Vector.bumpedBy(device: String): Vector = this + (device to (this[device] ?: 0) + 1)

/**
 * Two devices changed the same record without knowing of each other. [one] and [other] come with
 * when each was changed.
 *
 * Every device that sees the clash has to settle it the same way on its own, so nothing here
 * depends on which of the two is its own.
 */
internal fun settle(kind: String, one: Pair<String, Long>, other: Pair<String, Long>): Settled {
    val json = SyncRecords.JSON
    // Where the dates are equal the hashes decide, which is arbitrary and the same everywhere.
    val (later, earlier) = listOf(one, other)
        .sortedWith(compareByDescending<Pair<String, Long>> { it.second }.thenByDescending { recordHash(it.first) })
        .map { it.first }

    return when (kind) {
        SyncRecords.RECIPE -> Settled(later, copy = json.decodeFromString(ExportRecipe.serializer(), earlier).asCopy())
        SyncRecords.COOK -> {
            val (a, b) = listOf(later, earlier).sorted().map { json.decodeFromString(ExportCookEntry.serializer(), it) }
            val notes = listOfNotNull(a.note, b.note).distinct()
            val both = a.copy(
                rating = listOfNotNull(a.rating, b.rating).maxOrNull(),
                // One inside the other is the same note, further along.
                note = notes.filter { note -> notes.none { it != note && note in it } }
                    .joinToString("\n").takeIf { it.isNotEmpty() },
            )
            Settled(json.encodeToString(ExportCookEntry.serializer(), both))
        }
        SyncRecords.TAGS -> {
            val all = listOf(later, earlier).sorted().flatMap { json.decodeFromString(SyncTags.serializer(), it).tags }
            Settled(json.encodeToString(SyncTags.serializer(), SyncTags(all.distinctBy { it.lowercase() }.sorted())))
        }
        // Unfiled is where a recipe lands when its cookbook is deleted. Anywhere else was chosen.
        SyncRecords.PLACE -> Settled(
            listOf(later, earlier).firstOrNull {
                json.decodeFromString(SyncPlace.serializer(), it).chapterId != SyncRecords.UNFILED_CHAPTER
            } ?: later
        )
        else -> Settled(later)
    }
}

/** [kept] goes on under the same key. [copy] is a recipe to keep beside it. */
internal class Settled(val kept: String, val copy: ExportRecipe? = null)

/** Half of a SHA-256, which is plenty to tell records apart and halves what is sent about them. */
internal fun recordHash(text: String): String = Sha256.hex(text.encodeToByteArray()).take(32)

/** The same copy with the same ids on every device, or each would make its own. */
private fun ExportRecipe.asCopy(): ExportRecipe {
    val text = SyncRecords.JSON.encodeToString(ExportRecipe.serializer(), this)
    val hex = Sha256.hex(text.encodeToByteArray())
    val copyId = listOf(0..7, 8..11, 12..15, 16..19, 20..31).joinToString("-") { hex.substring(it) }
    return copy(
        id = copyId,
        title = "$title (copy)",
        ingredients = ingredients.mapIndexed { index, line -> line.copy(id = "$copyId-i$index") },
        steps = steps.mapIndexed { index, step -> step.copy(id = "$copyId-s$index") },
    )
}
