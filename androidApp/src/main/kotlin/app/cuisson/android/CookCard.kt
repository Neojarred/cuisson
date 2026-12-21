package app.cuisson.android

import app.cuisson.data.RecipeLinks
import app.cuisson.data.batchesOf
import app.cuisson.domain.Recipe
import app.cuisson.domain.SourceNote
import app.cuisson.text.StepSplitter
import app.cuisson.text.durationInStep

/**
 * One screenful of cooking.
 *
 * A card is usually a whole step. A step written as a dense paragraph becomes several,
 * derived here and never stored, so the recipe keeps exactly what its author wrote.
 *
 * [notes] are the author's notes this card actually points at. They are carried on the
 * card because that is where they are wanted: at the hob, against the instruction that
 * mentions them, rather than in a list at the bottom of the recipe.
 */
data class CookCard(
    val stepNumber: Int,
    val partOfStep: Int,
    val partsInStep: Int,
    val text: String,
    val durationSeconds: Int?,
    val notes: List<SourceNote>,
    /**
     * What a timer started from this card is called.
     *
     * Derived from the step's own id rather than its position, so a timer survives the
     * process that started it and still points at the right step afterwards.
     */
    val timerId: String,
    /**
     * A recipe inside the one being cooked, which is made first and on its own cards rather
     * than folded into these, at so many times its own amount.
     */
    val subRecipe: Recipe? = null,
    val subBatches: Double = 1.0,
) {
    val isWholeStep: Boolean get() = partsInStep == 1
}

fun cookCardsFor(
    recipe: Recipe,
    splitLongSteps: Boolean = true,
    links: RecipeLinks? = null,
    factor: Double = 1.0,
): List<CookCard> {
    val notesByLabel = recipe.sourceNotes
        .mapNotNull { note -> note.label?.lowercase()?.let { it to note } }
        .toMap()
    // Each recipe inside this one, once, before step 1: a pâte brisée is made before the quiche
    // is filled, and a recipe is not cut into pieces of another.
    val first = recipe.ingredients
        .mapNotNull { line -> links?.target(recipe, line)?.let { line to it } }
        .distinctBy { (_, sub) -> sub.id }
        .map { (line, sub) ->
            CookCard(
                stepNumber = 0, partOfStep = 1, partsInStep = 1, text = sub.title,
                durationSeconds = null, notes = emptyList(), timerId = "sub-${sub.id.value}",
                subRecipe = sub, subBatches = batchesOf(line, sub, factor),
            )
        }

    return first + recipe.steps.flatMapIndexed { index, step ->
        val parts = StepSplitter.split(step.text, splitLongSteps)
        parts.mapIndexed { part, text ->
            CookCard(
                stepNumber = index + 1,
                partOfStep = part + 1,
                partsInStep = parts.size,
                text = text,
                // The timer belongs to the part of the step that mentions the duration,
                // not to all of them: a step split into four should not offer four timers.
                // Read with the same parser that read the step. A second, simpler pattern
                // here once hid every time it did not know, "5 more minutes" among them.
                durationSeconds = if (parts.size == 1) step.durationSeconds
                else durationInStep(text),
                notes = referencedIn(text).mapNotNull(notesByLabel::get),
                timerId = "${step.id}-$part",
            )
        }
    }
}

private fun referencedIn(text: String): List<String> =
    Regex("""\bnote\s*(\d+[a-z]?)\b""", RegexOption.IGNORE_CASE)
        .findAll(text)
        .map { it.groupValues[1].lowercase() }
        .toList()
