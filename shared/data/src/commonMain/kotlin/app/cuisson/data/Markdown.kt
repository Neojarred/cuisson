package app.cuisson.data

import app.cuisson.domain.Recipe
import app.cuisson.text.Words

/**
 * Every recipe as a text file anybody can read, with or without Cuisson.
 *
 * One way only. Cuisson does not read these back, which is what the Export File is for. It is
 * the user's own copy, so their notes, the author's notes and every picture are in it, and
 * amounts are as they were written rather than converted.
 */
fun libraryAsMarkdown(
    recipes: List<Recipe>,
    language: String,
    readImage: (String) -> ByteArray?,
    write: (ByteArray) -> Unit,
) {
    val taken = mutableSetOf<String>()
    val images = mutableSetOf<String>()
    val files = mutableListOf<StoredZip.Entry>()
    recipes.forEach { recipe ->
        val name = fileName(recipe.title, taken)
        val pictures = (listOfNotNull(recipe.userImagePath, recipe.imagePath) + recipe.pagePhotos.map { it.path })
            .mapNotNull { stored -> readImage(stored)?.let { stored to extension(it) } }
            .mapIndexed { index, (stored, kind) ->
                // "Crêpes" with two pictures and a recipe called "Crêpes 2" want the same name.
                val picture = fileName(if (index == 0) name else "$name ${index + 1}", images)
                "images/$picture.$kind".also { path -> files += StoredZip.Entry(path) { readImage(stored) ?: error("a picture went during the export") } }
            }
        files += StoredZip.Entry("$name.md") { recipeAsMarkdown(recipe, language, pictures).encodeToByteArray() }
    }
    StoredZip.writeTo(files, write)
}

internal fun recipeAsMarkdown(recipe: Recipe, language: String, pictures: List<String>): String = buildString {
    val words = Words.of(language)
    appendLine("# ${recipe.title.literal()}")
    recipe.facts(1.0, words)?.let { appendLine(); appendLine(it.literal()) }
    recipe.source.url?.let { appendLine(); appendLine("<$it>") }
    if (recipe.tags.isNotEmpty()) {
        appendLine()
        appendLine(recipe.tags.joinToString(", ") { it.literal() })
    }
    // Angle brackets let the address hold the spaces in a title.
    pictures.forEach { appendLine(); appendLine("![](<$it>)") }

    appendLine(); appendLine("## ${words.ingredients}")
    recipe.groups().forEach { (group, lines) ->
        group?.let { appendLine(); appendLine("### ${it.literal()}") }
        appendLine()
        lines.forEach { appendLine("- ${it.literal()}") }
    }

    appendLine(); appendLine("## ${words.method}"); appendLine()
    recipe.steps.forEachIndexed { index, step -> appendLine("${index + 1}. ${step.text.literal()}") }

    recipe.notes?.takeIf { it.isNotBlank() }?.let {
        appendLine(); appendLine("## ${words.yourNote}"); appendLine()
        it.lines().forEach { line -> appendLine(line.literal()) }
    }
    if (recipe.sourceNotes.isNotEmpty()) {
        appendLine(); appendLine("## ${words.notesFromAuthor}"); appendLine()
        recipe.sourceNotes.forEach { note ->
            appendLine("- " + note.label?.let { "${it.literal()}: " }.orEmpty() + note.text.literal())
        }
    }
}

/** Keeps what was written from being read as formatting. */
private fun String.literal(): String =
    replace(Regex("\\s*\\n\\s*"), " ").replace(Regex("[\\\\`*_<\\[\\]]")) { "\\" + it.value }

/** A title as a name that Windows, macOS, Linux and Android all accept, and that nothing else has. */
private fun fileName(title: String, taken: MutableSet<String>): String {
    val base = title.map { if (it < ' ' || it in "/\\:*?\"<>|#") ' ' else it }.joinToString("")
        .replace(Regex("\\s+"), " ").trim(' ', '.')
        .let { if (it.length > 80) it.take(80).dropLastWhile { c -> c.isHighSurrogate() }.trim(' ', '.') else it }
        .ifEmpty { "recipe" }
    var name = base
    var count = 2
    while (!taken.add(name.lowercase())) name = "$base (${count++})"
    return name
}

private fun extension(bytes: ByteArray): String {
    fun at(index: Int) = bytes.getOrElse(index) { 0 }.toInt() and 0xff
    return when {
        at(0) == 0xff && at(1) == 0xd8 -> "jpg"
        at(0) == 0x89 && at(1) == 0x50 -> "png"
        at(0) == 0x47 && at(1) == 0x49 -> "gif"
        at(0) == 0x52 && at(8) == 0x57 -> "webp"
        at(4) == 0x66 && at(5) == 0x74 -> "avif"
        else -> "img"
    }
}
