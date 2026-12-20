package app.cuisson.data

import app.cuisson.domain.Recipe

/** One thing that happened to a Recipe. */
sealed interface TimelineEvent {
    val at: Long

    /** The day it arrived, whether imported or typed. */
    data class Added(override val at: Long) : TimelineEvent

    data class Changed(
        val id: String,
        override val at: Long,
        val what: List<Difference>,
    ) : TimelineEvent

    data class Cooked(
        val id: String,
        override val at: Long,
        val rating: Int?,
        val note: String?,
    ) : TimelineEvent
}

/** One thing a change did. [before] is null for something added, [after] for something removed. */
data class Difference(val part: Part, val before: String?, val after: String?) {
    enum class Part { TITLE, SERVINGS, TIME, NOTE, INGREDIENT, STEP }
}

/**
 * What separates two versions of one recipe, in the words on the screen.
 *
 * Lines are paired by id rather than position, so moving one says nothing and inserting one
 * does not report every line below it as rewritten.
 */
fun differences(before: Recipe, after: Recipe): List<Difference> = buildList {
    fun compare(part: Difference.Part, old: String?, new: String?) {
        val was = old?.takeIf { it.isNotBlank() }
        val now = new?.takeIf { it.isNotBlank() }
        if (was != now) add(Difference(part, was, now))
    }

    fun lines(part: Difference.Part, old: List<Pair<String, String>>, new: List<Pair<String, String>>) {
        val now = new.toMap()
        val was = old.toMap()
        old.forEach { (id, text) -> compare(part, text, now[id]) }
        new.forEach { (id, text) -> if (id !in was) compare(part, null, text) }
    }

    compare(Difference.Part.TITLE, before.title, after.title)
    compare(Difference.Part.SERVINGS, before.servings?.count?.plain(), after.servings?.count?.plain())
    compare(
        Difference.Part.TIME,
        before.timings.totalMinutes?.toString(),
        after.timings.totalMinutes?.toString(),
    )
    compare(Difference.Part.NOTE, before.notes, after.notes)
    lines(
        Difference.Part.INGREDIENT,
        before.ingredients.map { it.id to it.text },
        after.ingredients.map { it.id to it.text },
    )
    lines(Difference.Part.STEP, before.steps.map { it.id to it.text }, after.steps.map { it.id to it.text })
}

private fun Double.plain(): String = if (this % 1.0 == 0.0) toInt().toString() else toString()
