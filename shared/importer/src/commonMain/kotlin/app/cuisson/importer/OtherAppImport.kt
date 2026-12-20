package app.cuisson.importer

import app.cuisson.domain.DraftIngredient
import app.cuisson.domain.DraftRecipe
import app.cuisson.domain.DraftStep
import app.cuisson.domain.ExtractionWarning
import app.cuisson.domain.Recipe
import app.cuisson.domain.SourceKind
import app.cuisson.domain.toRecipe
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.io.encoding.Base64
import kotlin.time.Instant

/** A recipe out of another app's file, with the things a web page never carries. */
class FoundRecipe(
    val draft: DraftRecipe,
    val note: String? = null,
    val tags: List<String> = emptyList(),
    val picture: ByteArray? = null,
) {
    fun toRecipe(id: String, now: Instant, untitled: String = "Untitled recipe"): Recipe =
        draft.toRecipe(id, now, untitled).let {
        it.copy(source = it.source.copy(kind = SourceKind.APP_IMPORT), notes = note, tags = tags)
    }
}

/**
 * Reads recipes out of files other recipe apps export.
 *
 * - Paprika, `.paprikarecipes`: a zip of gzipped JSON.
 * - Mela, `.melarecipes`: a zip of JSON.
 * - Mealie and Nextcloud Cookbook: a zip of folders, each a JSON file and its pictures.
 * - Tandoor: a zip of zips.
 * - Any JSON or web page using schema.org's recipe vocabulary, which most others write.
 *
 * Which app made it is worked out from what is inside, because people rename files. Returns
 * nothing when there is no recipe in it, and never throws for a file that is merely wrong.
 */
object OtherAppImport {

    private val json = Json { isLenient = true; ignoreUnknownKeys = true }

    fun read(bytes: ByteArray): List<FoundRecipe> = buildList { read(bytes) { add(it) } }

    /**
     * Hands over each recipe as it is read, so the caller can put its picture on disk and let
     * go of it. Three hundred photographs do not fit in a phone's memory at once.
     */
    fun read(bytes: ByteArray, each: (FoundRecipe) -> Unit) {
        try {
            readAny(bytes, depth = 0, each)
        } catch (e: UnreadableFile) {
            // Whatever was readable has been handed over already.
        }
    }

    private fun readAny(bytes: ByteArray, depth: Int, each: (FoundRecipe) -> Unit) {
        when {
            // A Tandoor export is a zip of zips. Nothing honest goes deeper than that.
            depth > 2 -> Unit
            Unzip.isZip(bytes) -> {
                val entries = Unzip.entries(bytes)
                entries.filterNot { it.name.substringAfterLast('/').startsWith(".") || it.isPicture }
                    .forEach { entry ->
                        try {
                            readAny(entry.read(), depth + 1) { each(it.withPictureFrom(entries, entry.name)) }
                        } catch (e: UnreadableFile) {
                            // One damaged recipe does not cost the other three hundred.
                        }
                    }
            }
            Unzip.isGzip(bytes) -> readAny(Unzip.gunzip(bytes), depth + 1, each)
            !isPicture(bytes) ->
                readText(bytes.decodeToString().removePrefix("\uFEFF").trim()).forEach(each)
        }
    }

    private fun readText(text: String): List<FoundRecipe> {
        if (text.startsWith("<")) {
            return listOfNotNull(StructuredExtractor.extract(text)?.let { FoundRecipe(it) })
        }
        if (!text.startsWith("{") && !text.startsWith("[")) return emptyList()
        val parsed = runCatching { json.parseToJsonElement(text) }.getOrNull() ?: return emptyList()
        return readJson(parsed)
    }

    private fun readJson(node: JsonElement): List<FoundRecipe> = when (node) {
        is JsonArray -> node.flatMap(::readJson)
        is JsonObject -> when {
            "directions" in node && "ingredients" in node && "name" in node -> listOf(paprika(node))
            "title" in node && "ingredients" in node && "instructions" in node -> listOf(mela(node))
            "steps" in node && "name" in node -> listOf(tandoor(node))
            "recipeIngredient" in node || "recipe_ingredient" in node -> listOf(schema(node))
            "@graph" in node -> readJson(node.getValue("@graph"))
            "recipes" in node -> readJson(node.getValue("recipes"))
            else -> emptyList()
        }
        else -> emptyList()
    }

    private fun paprika(it: JsonObject) = found(
        title = it.text("name"),
        ingredients = lines(it.text("ingredients")),
        steps = steps(it.text("directions")),
        url = it.text("source_url"),
        author = it.text("source"),
        servings = it.text("servings"),
        prep = it.text("prep_time"),
        cook = it.text("cook_time"),
        total = it.text("total_time"),
        note = it.text("notes"),
        tags = it.names("categories"),
        picture = it.text("photo_data")?.let(::decoded),
    )

    private fun mela(it: JsonObject) = found(
        title = it.text("title"),
        ingredients = lines(it.text("ingredients")),
        steps = steps(it.text("instructions")),
        url = it.text("link"),
        servings = it.text("yield"),
        prep = it.text("prepTime"),
        cook = it.text("cookTime"),
        total = it.text("totalTime"),
        note = it.text("notes"),
        tags = it.names("categories"),
        picture = (it["images"] as? JsonArray)?.firstOrNull()?.plain()?.let(::decoded),
    )

    private fun tandoor(it: JsonObject): FoundRecipe {
        val steps = (it["steps"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        return found(
            title = it.text("name"),
            ingredients = steps.flatMap { step ->
                var group: String? = null
                (step["ingredients"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                    .mapNotNull { line ->
                        if (line.text("is_header") == "true") {
                            group = line.text("note")
                            null
                        } else {
                            written(line, "amount")?.let { DraftIngredient(it, group) }
                        }
                    }
            },
            steps = steps.flatMap { step -> steps(step.text("instruction")) },
            url = it.text("source_url"),
            servings = listOfNotNull(it.text("servings"), it.text("servings_text")).joinToString(" "),
            prep = it.text("working_time"),
            cook = it.text("waiting_time"),
            tags = it.names("keywords"),
        )
    }

    /** schema.org's words, and Mealie's and Nextcloud's habits on top of them. */
    private fun schema(it: JsonObject) = found(
        title = it.text("name"),
        ingredients = headed(
            ((it["recipeIngredient"] ?: it["recipe_ingredient"]) as? JsonArray).orEmpty().mapNotNull { line ->
                if (line is JsonObject) {
                    line.text("title")?.let { "# $it\n" }.orEmpty() +
                        (line.text("display") ?: line.text("original_text") ?: line.text("originalText")
                            ?: written(line, "quantity").orEmpty())
                } else line.plain()
            }.flatMap { it.split('\n') }
        ),
        steps = (it["recipeInstructions"] ?: it["recipe_instructions"]).let { node ->
            if (node is JsonArray) node.flatMap(::instruction) else steps(node.plain())
        },
        url = it.text("orgURL") ?: it.text("org_url") ?: it.text("url"),
        servings = it.text("recipeYield") ?: it.text("recipe_yield"),
        prep = it.text("prepTime") ?: it.text("prep_time"),
        cook = it.text("performTime") ?: it.text("perform_time") ?: it.text("cookTime") ?: it.text("cook_time"),
        total = it.text("totalTime") ?: it.text("total_time"),
        note = (it["notes"] as? JsonArray)?.filterIsInstance<JsonObject>()
            ?.mapNotNull { note -> note.text("text") }?.joinToString("\n\n"),
        tags = (it.names("tags") + it.names("keywords") + it.names("recipeCategory")).distinct(),
    )

    private fun instruction(node: JsonElement): List<DraftStep> {
        if (node !is JsonObject) return listOfNotNull(node.plain()?.let { DraftStep(cleanText(it)) })
        val inside = node["itemListElement"] as? JsonArray
        if (inside != null) {
            val section = node.text("name")
            return inside.flatMap(::instruction).map { it.copy(sectionLabel = section) }
        }
        return listOfNotNull((node.text("text") ?: node.text("name"))?.let { DraftStep(cleanText(it)) })
    }

    /** "200 g flour, sifted" from an app that keeps the pieces apart. */
    private fun written(line: JsonObject, amountKey: String): String? {
        fun name(key: String) = (line[key] as? JsonObject)?.text("name") ?: line[key].plain()
        val amount = line.text(amountKey)?.toDoubleOrNull()?.takeIf { it > 0 }
            ?.let { if (it % 1.0 == 0.0) it.toInt().toString() else it.toString() }
        val body = listOfNotNull(amount, name("unit"), name("food")).joinToString(" ")
        return listOf(body, line.text("note").orEmpty()).filter { it.isNotBlank() }
            .joinToString(", ").takeIf { it.isNotEmpty() }
    }

    private fun found(
        title: String?,
        ingredients: List<DraftIngredient>,
        steps: List<DraftStep>,
        url: String? = null,
        author: String? = null,
        servings: String? = null,
        prep: String? = null,
        cook: String? = null,
        total: String? = null,
        note: String? = null,
        tags: List<String> = emptyList(),
        picture: ByteArray? = null,
    ): FoundRecipe {
        val prepMinutes = minutes(prep)
        val cookMinutes = minutes(cook)
        return FoundRecipe(
            draft = DraftRecipe(
                title = title.orEmpty(),
                sourceUrl = url?.takeIf { it.startsWith("http") },
                sourceName = author,
                servingsText = servings,
                prepMinutes = prepMinutes,
                cookMinutes = cookMinutes,
                totalMinutes = minutes(total)
                    ?: if (prepMinutes == null && cookMinutes == null) null
                    else (prepMinutes ?: 0) + (cookMinutes ?: 0),
                ingredientLines = ingredients,
                steps = steps,
                warnings = listOfNotNull(
                    ExtractionWarning.NO_TITLE.takeIf { title == null },
                    ExtractionWarning.NO_INGREDIENTS.takeIf { ingredients.isEmpty() },
                    ExtractionWarning.NO_STEPS.takeIf { steps.isEmpty() },
                ),
            ),
            note = note?.takeIf { it.isNotBlank() },
            tags = tags,
            picture = picture,
        )
    }

    /** A bare number is minutes. These apps write "45" and "45 min" in the same field. */
    private fun minutes(text: String?): Int? =
        text?.trim()?.let { it.toDoubleOrNull()?.toInt() ?: parseDurationMinutes(it) }?.takeIf { it > 0 }

    private fun lines(text: String?): List<DraftIngredient> =
        headed(text.orEmpty().lines())

    /** "# Sauce" is how Mela writes a heading, and "For the sauce:" is how people do. */
    private fun headed(lines: List<String>): List<DraftIngredient> {
        var group: String? = null
        return lines.map { cleanText(it) }.filter { it.isNotEmpty() }.mapNotNull { line ->
            val heading = when {
                line.startsWith("#") -> line.trimStart('#', ' ')
                line.endsWith(":") && line.none { it.isDigit() } && line.length < 50 -> line.dropLast(1)
                else -> null
            }
            if (heading != null) { group = heading.takeIf { it.isNotBlank() }; null }
            else DraftIngredient(line, group)
        }
    }

    private fun steps(text: String?): List<DraftStep> {
        val whole = text.orEmpty().replace("\r\n", "\n").trim()
        val parts = if (Regex("\n\\s*\n").containsMatchIn(whole)) whole.split(Regex("\n\\s*\n"))
        else whole.split('\n')
        var section: String? = null
        return parts.map { cleanText(it) }.filter { it.isNotEmpty() }.mapNotNull { part ->
            if (part.startsWith("#")) { section = part.trimStart('#', ' '); null }
            else DraftStep(part.replace(Regex("^\\d{1,2}\\s*[.)]\\s+"), ""), section)
        }
    }

    private fun JsonElement?.plain(): String? = when (this) {
        is JsonPrimitive -> contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        is JsonArray -> firstOrNull().plain()
        else -> null
    }

    private fun JsonObject.text(key: String): String? = this[key].plain()

    /** Tags come as a list, as objects with a name, or as one string with commas in it. */
    private fun JsonObject.names(key: String): List<String> = when (val node = this[key]) {
        is JsonArray -> node.mapNotNull { (it as? JsonObject)?.text("name") ?: it.plain() }
        else -> node.plain()?.split(',').orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun decoded(text: String): ByteArray? =
        runCatching { Base64.Mime.decode(text) }.getOrNull()?.takeIf(::isPicture)

    /** The largest picture in the recipe's own folder, for apps that keep them in separate files. */
    private fun FoundRecipe.withPictureFrom(entries: List<Unzip.Entry>, name: String): FoundRecipe {
        if (picture != null) return this
        val folder = name.substringBeforeLast('/', "")
        // At the top level only a lone recipe can claim the pictures beside it.
        if (folder.isEmpty() && entries.count { it.name.endsWith(".json") } != 1) return this
        val best = entries.filter { (folder.isEmpty() || it.name.startsWith("$folder/")) && it.isPicture }
            .maxByOrNull { it.size } ?: return this
        val picture = try {
            best.read().takeIf(::isPicture)
        } catch (e: UnreadableFile) {
            null
        }
        return FoundRecipe(draft, note, tags, picture)
    }

    private val Unzip.Entry.isPicture: Boolean
        get() = name.substringAfterLast('.').lowercase() in setOf("jpg", "jpeg", "png", "webp", "gif")

    private fun isPicture(data: ByteArray): Boolean {
        if (data.size < 12) return false
        fun at(i: Int) = data[i].toInt() and 0xff
        return (at(0) == 0xff && at(1) == 0xd8) || (at(0) == 0x89 && at(1) == 0x50) ||
            (at(0) == 0x52 && at(1) == 0x49 && at(8) == 0x57 && at(9) == 0x45)
    }
}
