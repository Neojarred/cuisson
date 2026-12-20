package app.cuisson.importer

import com.fleeksoft.ksoup.nodes.Document
import com.fleeksoft.ksoup.nodes.Element
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Reads a recipe written into the page's own tags, the way sites did it before JSON-LD.
 *
 * Older blogs still do. It is the same vocabulary, so it comes out as the same JSON the rest of
 * the extractor already reads, and only when the page has no JSON-LD recipe.
 */
internal fun microdataRecipe(document: Document): JsonObject? =
    document.select("[itemscope][itemtype]")
        .firstOrNull { typeOf(it).equals("Recipe", ignoreCase = true) }
        ?.let(::readScope)

private fun typeOf(element: Element): String =
    element.attr("itemtype").trim().substringBefore(' ').trimEnd('/').substringAfterLast('/')

private fun readScope(scope: Element): JsonObject {
    val found = linkedMapOf<String, MutableList<JsonElement>>()
    scope.select("[itemprop]").forEach { element ->
        // An author's "name" belongs to the author, not to the recipe around them.
        val owner = element.parents().firstOrNull { it.hasAttr("itemscope") }
        if (element === scope || owner !== scope) return@forEach
        element.attr("itemprop").split(Regex("\\s+")).filter { it.isNotEmpty() }.forEach { name ->
            found.getOrPut(name) { mutableListOf() } += valuesOf(element, name)
        }
    }
    return JsonObject(
        mapOf("@type" to JsonPrimitive(typeOf(scope))) +
            found.filterValues { it.isNotEmpty() }.mapValues { JsonArray(it.value) }
    )
}

private fun valuesOf(element: Element, name: String): List<JsonElement> {
    fun attribute(key: String) = element.attr(key).trim().takeIf { it.isNotEmpty() }
    if (element.hasAttr("itemscope")) return listOf(readScope(element))

    // One element often holds the whole method or the whole list, with the lines inside it.
    if (name == "recipeInstructions" || name == "recipeIngredient" || name == "ingredients") {
        val lines = element.select("li").ifEmpty { element.select("p") }
            .map { it.text() }.filter { it.isNotBlank() }
        if (lines.isNotEmpty()) return lines.map(::JsonPrimitive)
    }
    val value = when {
        attribute("content") != null -> attribute("content")
        element.tagName() == "time" -> attribute("datetime")
        element.tagName() == "img" -> attribute("src")?.takeUnless { it.startsWith("data:") } ?: attribute("data-src")
        name == "image" || name == "url" -> attribute("href") ?: attribute("src")
        else -> null
    } ?: element.text().trim()
    return if (value.isEmpty()) emptyList() else listOf(JsonPrimitive(value))
}
