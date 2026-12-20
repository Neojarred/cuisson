package app.cuisson.data

import app.cuisson.domain.Recipe
import app.cuisson.text.MeasureSystem
import app.cuisson.text.displayIngredient
import app.cuisson.text.convertStep

/**
 * A recipe as something to send or print.
 *
 * The publisher's photograph and the publisher's notes are never in it, per ADR-0007 and
 * ADR-0009, and neither is the user's own note, which was written to themselves. Where the
 * recipe came from always is.
 */
fun recipeAsText(
    recipe: Recipe,
    factor: Double = 1.0,
    measures: MeasureSystem = MeasureSystem.AS_WRITTEN,
    language: String = "en",
): String = buildString {
    val words = ShareWords.of(language)
    appendLine(recipe.title)
    facts(recipe, factor, words)?.let(::appendLine)
    appendLine()
    appendLine(words.ingredients)
    recipe.groups().forEach { (group, lines) ->
        group?.let { appendLine(); appendLine(it) }
        lines.forEach { appendLine("- " + displayIngredient(it, factor, measures)) }
    }
    appendLine()
    appendLine(words.method)
    recipe.steps.forEachIndexed { index, step ->
        appendLine("${index + 1}. ${convertStep(step.text, measures)}")
    }
    recipe.source.url?.let { appendLine(); append(it) }
}.trimEnd()

/** The same as a page, for printing or saving as a PDF. [photo] is the user's own, as a data address. */
fun recipeAsPage(
    recipe: Recipe,
    factor: Double = 1.0,
    measures: MeasureSystem = MeasureSystem.AS_WRITTEN,
    language: String = "en",
    photo: String? = null,
): String = buildString {
    val words = ShareWords.of(language)
    append("<!doctype html><html lang=\"$language\"><head><meta charset=\"utf-8\"><title>")
    append(recipe.title.escaped())
    append("</title><style>")
    append(
        "@page{margin:16mm}body{font:11pt/1.45 serif;margin:0}h1{font-size:22pt;line-height:1.15;margin:0 0 4pt}" +
            "h2{font-size:13pt;margin:16pt 0 6pt}h3{font-size:11pt;margin:10pt 0 2pt}" +
            "p{margin:0 0 6pt}ul{margin:0;padding-left:14pt}ol{margin:0;padding-left:18pt}" +
            "li{margin:0 0 4pt;break-inside:avoid}img{width:100%;max-height:7cm;object-fit:cover;margin:8pt 0}" +
            ".facts,.from{color:#555;font-size:9.5pt}"
    )
    append("</style></head><body><h1>${recipe.title.escaped()}</h1>")
    facts(recipe, factor, words)?.let { append("<p class=\"facts\">${it.escaped()}</p>") }
    photo?.let { append("<img alt=\"\" src=\"$it\">") }
    append("<h2>${words.ingredients}</h2>")
    recipe.groups().forEach { (group, lines) ->
        group?.let { append("<h3>${it.escaped()}</h3>") }
        append("<ul>")
        lines.forEach { append("<li>${displayIngredient(it, factor, measures).escaped()}</li>") }
        append("</ul>")
    }
    append("<h2>${words.method}</h2><ol>")
    recipe.steps.forEach { append("<li>${convertStep(it.text, measures).escaped()}</li>") }
    append("</ol>")
    recipe.source.url?.let { append("<p class=\"from\">${it.escaped()}</p>") }
    append("</body></html>")
}

private class ShareWords(
    val ingredients: String,
    val method: String,
    val servings: String,
    val minutes: String,
) {
    companion object {
        fun of(language: String) =
            if (language == "fr") ShareWords("Ingrédients", "Préparation", "personnes", "min")
            else ShareWords("Ingredients", "Method", "servings", "min")
    }
}

private fun facts(recipe: Recipe, factor: Double, words: ShareWords): String? = listOfNotNull(
    recipe.servings?.let {
        val count = it.count * factor
        val shown = if (count % 1.0 == 0.0) count.toInt().toString() else count.toString()
        "$shown ${it.unit ?: words.servings}"
    },
    recipe.timings.totalMinutes?.let { "$it ${words.minutes}" },
).joinToString(" · ").takeIf { it.isNotEmpty() }

/** Lines under their headings, in the order they are written. */
private fun Recipe.groups(): List<Pair<String?, List<String>>> {
    val out = mutableListOf<Pair<String?, MutableList<String>>>()
    ingredients.forEach { line ->
        if (out.isEmpty() || out.last().first != line.groupLabel) {
            out += line.groupLabel to mutableListOf()
        }
        out.last().second += line.text
    }
    return out
}

private fun String.escaped(): String = replace("&", "&amp;").replace("<", "&lt;")
    .replace(">", "&gt;").replace("\"", "&quot;")
