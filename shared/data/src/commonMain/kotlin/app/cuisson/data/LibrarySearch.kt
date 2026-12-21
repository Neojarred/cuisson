package app.cuisson.data

import app.cuisson.domain.IngredientLine
import app.cuisson.domain.Recipe
import app.cuisson.domain.RecipeId
import app.cuisson.text.Aisle
import app.cuisson.text.andItsFamily
import app.cuisson.text.folded
import app.cuisson.text.ingredientNamed
import app.cuisson.text.resolveIngredient

/** How the library is ordered when nobody is searching. */
enum class LibraryOrder { RECENT, TITLE, QUICKEST, LAST_COOKED }

/**
 * What a search was understood to mean, so the screen can say it back.
 *
 * [unknown] holds the words that match nothing in the library even allowing for typos.
 */
data class SearchMeaning(
    val maxMinutes: Int? = null,
    val neverCooked: Boolean = false,
    val without: List<String> = emptyList(),
    /** Set when the search was a list of things to cook with rather than a description. */
    val have: List<String> = emptyList(),
    val unknown: List<String> = emptyList(),
)

/**
 * [matched] is how many of the listed ingredients a recipe uses, when that was the question,
 * and [missing] is what else it asks for, in the recipe's own order with the spices last.
 */
data class SearchHit(
    val recipe: Recipe,
    val matched: Int? = null,
    val missing: List<String> = emptyList(),
)

data class SearchResult(val hits: List<SearchHit>, val meaning: SearchMeaning)

/**
 * Finds recipes from words typed the way a person would say them, in French or English.
 *
 * - "onion soup" needs both, anywhere in the name, the tags, the ingredients or the notes.
 * - "poulet" also finds a recipe that says chicken: an ingredient is looked up by what it
 *   is, not by how it was spelled.
 * - "rapide sans creme" and "chicken under 30 minutes" narrow by time and leave things out.
 * - "leeks, bacon, cream" is a list of what there is to cook with, so nothing has to match
 *   completely. The recipes using most of it come first, then those that ask for least besides.
 *
 * No model is involved, only a few words it knows to look for. A word is forgiven a typo
 * only when it matches nothing as written, or "beef" would also find every beet.
 */
class LibrarySearch(
    private val corrections: Map<String, String> = emptyMap(),
    /** What a missing ingredient is named in. */
    private val language: String = "en",
) {

    /** One thing a recipe cannot be made without. */
    private class Need(val name: String, val kinds: List<String>, val words: List<String>)

    private class Entry(val recipe: Recipe, val within: List<Recipe>) {
        val title = wordsOf(listOfNotNull(recipe.title, recipe.rawTitle))
        val tags = wordsOf(recipe.tags)
        var lines: List<String> = emptyList()
        val notes = wordsOf(listOfNotNull(recipe.notes) + recipe.sourceNotes.map { it.text })
        var uses: Set<String> = emptySet()
        var needs: List<Need> = emptyList()
        val everything: List<String> get() = title + tags + lines + notes
    }

    private var entries: Map<RecipeId, Entry> = emptyMap()
    private val keysOfLine = HashMap<String, Set<String>>()

    /**
     * Reads the library. A recipe that has not changed since last time, and neither have the
     * recipes inside it, is not read again.
     */
    fun read(recipes: List<Recipe>) {
        val links = RecipeLinks.of(recipes, keysOfLine)
        entries = recipes.associate { recipe ->
            val (ingredients, within) = links.madeOf(recipe)
            recipe.id to (
                entries[recipe.id]?.takeIf { it.recipe == recipe && it.within == within }
                    ?: entryFor(recipe, ingredients, within)
                )
        }
    }

    /**
     * [ingredients] are what the recipe is made of with every Sub-recipe opened, so a quiche
     * needs flour and butter rather than "pâte brisée" when the pâte brisée is in the library.
     */
    private fun entryFor(recipe: Recipe, ingredients: List<IngredientLine>, within: List<Recipe>) = Entry(recipe, within).apply {
        // Both wordings, so a line renamed from "scallions" is still found by either.
        lines = wordsOf(recipe.ingredients.flatMap { listOfNotNull(it.rawText, it.amendment) })
        val read = ingredients.mapNotNull { line ->
            line.itemText?.let { line to resolveIngredient(it, corrections) }
        }
        uses = read.flatMap { (_, found) -> found.ingredient?.andItsFamily().orEmpty() }.toSet()
        needs = read
            .filter { (line, found) ->
                !line.optional && found.shoppable &&
                    found.ingredient?.andItsFamily().orEmpty().none { it in IN_EVERY_KITCHEN }
            }
            .distinctBy { (_, found) -> found.id }
            .sortedBy { (_, found) -> found.aisle == Aisle.SPICES }
            .map { (line, found) ->
                Need(
                    name = found.ingredient?.name(language) ?: found.name,
                    kinds = found.ingredient?.andItsFamily().orEmpty(),
                    words = wordsOf(listOfNotNull(line.rawText, line.amendment, found.name)),
                )
            }
    }

    /** [records] is only consulted for "never cooked". */
    fun search(query: String, records: Map<RecipeId, CookRecord> = emptyMap()): SearchResult {
        val asked = understand(query)
        if (asked.isEmpty()) return SearchResult(emptyList(), SearchMeaning())

        val unknown = mutableListOf<String>()
        // A word that names an ingredient is spelled correctly. "Leek" is not a slip for the
        // start of "weeknight".
        fun resolve(want: Want): Want = if (want.isKnown) want else want.copy(
            words = want.words.map { word -> forgiven(word) ?: word.also { unknown += it } }
        )
        val wants = asked.wants.map(::resolve)
        val without = asked.without.map { want ->
            if (want.isKnown) want
            else want.copy(words = want.words.map { forgiven(it) ?: it })
        }

        val hits = entries.values.mapNotNull { entry ->
            val recipe = entry.recipe
            val minutes = recipe.timings.totalMinutes
            if (asked.maxMinutes != null && (minutes == null || minutes > asked.maxMinutes)) {
                return@mapNotNull null
            }
            if (asked.neverCooked && (records[recipe.id]?.count ?: 0) > 0) return@mapNotNull null
            if (without.any { entry.uses(it) }) return@mapNotNull null

            val scores = wants.map { entry.score(it) }
            val matched = scores.count { it > 0 }
            when {
                asked.isList -> if (matched == 0) null
                else {
                    val missing = entry.needs.filter { need -> wants.none { it.covers(need) } }.map { it.name }
                    // What is used counts first, then what else it needs, then how well it fits.
                    Scored(
                        SearchHit(recipe, matched, missing),
                        matched * 10_000 - missing.size.coerceAtMost(99) * 100 + scores.sum().coerceAtMost(99),
                    )
                }
                matched < wants.size -> null
                else -> Scored(SearchHit(recipe), scores.sum())
            }
        }.sortedWith(
            compareByDescending<Scored> { it.score }.thenByDescending { it.hit.recipe.updatedAt }
        ).map { it.hit }

        return SearchResult(
            hits,
            SearchMeaning(
                maxMinutes = asked.maxMinutes,
                neverCooked = asked.neverCooked,
                without = asked.without.map { it.said },
                have = if (asked.isList) asked.wants.map { it.said } else emptyList(),
                unknown = unknown.distinct(),
            ),
        )
    }

    private class Scored(val hit: SearchHit, val score: Int)

    private fun Entry.score(want: Want): Int = when {
        want.isIn(title) -> 8
        want.isIn(tags) -> 6
        uses(want) -> 4
        want.isIn(everything) -> 2
        else -> 0
    }

    private fun Entry.uses(want: Want): Boolean =
        if (want.kind != null) lines.any { it in want.kind || it.removeSuffix("s") in want.kind }
        else (want.ingredient != null && want.ingredient in uses) || want.isIn(lines)

    private fun Want.covers(need: Need): Boolean = when {
        kind != null -> need.words.any { it in kind || it.removeSuffix("s") in kind }
        ingredient != null && ingredient in need.kinds -> true
        else -> isIn(need.words)
    }

    private fun Want.isIn(text: List<String>) =
        words.all { it.isIn(text) } || otherNames.any { name -> name.all { it.isIn(text) } }

    private fun String.isIn(words: List<String>) = words.any { it.startsWith(this) }

    /** The word itself if anything starts with it, or the nearest word that something does. */
    private fun forgiven(word: String): String? {
        val known = entries.values.flatMap { it.everything }.toSet()
        if (known.any { it.startsWith(word) }) return word
        val allowed = when {
            word.length < 4 -> return null
            word.length < 7 -> 1
            else -> 2
        }
        return known.filter { it.length >= word.length - allowed && it.length > 2 }
            .map { candidate -> candidate to typosBetween(word, candidate) }
            .filter { it.second <= allowed }
            .minWithOrNull(compareBy({ it.second }, { it.first.length }, { it.first }))
            ?.first
    }
}

/** One thing a search asks for. */
private data class Want(
    val said: String,
    val words: List<String>,
    val ingredient: String?,
    /**
     * What else the ingredient is called. Canned tomatoes are not a kind of tomato on a
     * shopping list, but somebody looking for "tomate" means them too.
     */
    val otherNames: List<List<String>> = emptyList(),
    /** For "meat" and "fish", the words that give one away. */
    val kind: Set<String>? = null,
) {
    val isKnown: Boolean get() = ingredient != null || kind != null
}

/**
 * Looked for as whole words, so that chicken stock counts as chicken. This answers "sans
 * viande". It does not call anything vegetarian, which is a promise about gelatine and
 * rennet that no word list can keep.
 */
private val MEAT = setOf(
    "meat", "viande", "chicken", "poulet", "beef", "boeuf", "pork", "porc", "lamb", "agneau",
    "veal", "veau", "duck", "canard", "turkey", "dinde", "bacon", "lardon", "lard", "ham",
    "jambon", "sausage", "saucisse", "saucisson", "chorizo", "pancetta", "prosciutto", "salami",
    "merguez", "guanciale", "steak", "suet", "rabbit", "lapin", "volaille", "poultry",
)
private val FISH = setOf(
    "fish", "poisson", "salmon", "saumon", "cod", "cabillaud", "tuna", "thon", "anchovy",
    "anchovie", "anchois", "sardine", "mackerel", "maquereau", "trout", "truite", "prawn",
    "shrimp", "crevette", "mussel", "moule", "clam", "palourde", "squid", "calamar", "crab",
    "crabe", "lobster", "homard", "scallop", "seafood", "haddock", "bass", "colin", "lieu",
)
private val KINDS = mapOf("meat" to MEAT, "viande" to MEAT, "fish" to FISH, "poisson" to FISH)

private class Asked(
    val wants: List<Want>,
    val without: List<Want>,
    val maxMinutes: Int?,
    val neverCooked: Boolean,
    val isList: Boolean,
) {
    fun isEmpty() = wants.isEmpty() && without.isEmpty() && maxMinutes == null && !neverCooked
}

private val LIMIT = Regex(
    """\b(?:under|below|less than|max(?:imum)?|in|within|moins de|moins d|en)\s+(\d+)\s*(minutes?|mins?|mn|hours?|heures?|h)?\b"""
)
private val LIMIT_ALONE = Regex("""\b(\d+)\s*(minutes?|mins?|mn|hours?|heures?|h)\b(?:\s+(?:or less|max|maximum|ou moins))?""")
private val ONE_HOUR = Regex("""\b(?:under|in|less than|moins d|en)\s+(?:an?|une)\s*(?:hour|heure)\b""")
private val QUICK = Regex("""\b(?:quick|fast|rapides?|vite)\b""")
private val NEVER = Regex("""\b(?:never (?:cooked|made|tried)|not (?:cooked|tried) yet|jamais (?:cuisine|fait|teste|essaye)e?s?|pas encore (?:cuisine|fait|teste|essaye)e?s?)\b""")
private val WITHOUT = setOf("without", "no", "sans")

/** Words that join a sentence together and describe no recipe. */
private val JOINING = setOf(
    "a", "an", "and", "the", "with", "of", "for", "to", "or", "some", "something", "recipe",
    "recipes", "avec", "et", "de", "des", "du", "d", "l", "la", "le", "les", "un", "une", "au",
    "aux", "pour", "ou", "quelque", "chose", "recette", "recettes", "i", "have", "j", "ai",
)

private const val QUICK_MINUTES = 30

/** Never worth saying is missing. Anything longer than this starts guessing at a pantry. */
private val IN_EVERY_KITCHEN = setOf("salt", "black-pepper", "olive-oil", "vegetable-oil")

private fun understand(query: String): Asked {
    var text = folded(query).replace('\'', ' ').replace('\u2019', ' ')
    var minutes: Int? = null
    fun limit(to: Int) { minutes = minOf(minutes ?: to, to) }
    fun take(pattern: Regex, read: (MatchResult) -> Unit) {
        text = pattern.replace(text) { read(it); " " }
    }
    fun inMinutes(match: MatchResult) {
        val number = match.groupValues[1].toIntOrNull() ?: return
        limit(if (match.groupValues[2].startsWith("h")) number * 60 else number)
    }
    var never = false
    take(NEVER) { never = true }
    take(ONE_HOUR) { limit(60) }
    take(LIMIT, ::inMinutes)
    take(LIMIT_ALONE, ::inMinutes)
    take(QUICK) { limit(QUICK_MINUTES) }

    val without = mutableListOf<Want>()
    val pieces = text.split(',', ';', '\n').map { piece ->
        val words = piece.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        val wants = mutableListOf<Want>()
        var leaveOut = false
        var i = 0
        while (i < words.size) {
            val word = words[i]
            if (word in WITHOUT) { leaveOut = true; i++; continue }
            // Three words, then two, then one, so "spring onion" is not an onion.
            val named = (minOf(3, words.size - i) downTo 1).firstNotNullOfOrNull { size ->
                val phrase = words.subList(i, i + size)
                if (phrase.first() in JOINING || phrase.last() in JOINING) return@firstNotNullOfOrNull null
                ingredientNamed(phrase.joinToString(" "))?.let { size to it }
            }
            val size = named?.first ?: 1
            val said = words.subList(i, i + size)
            i += size
            if (said.all { it in JOINING }) continue
            val want = Want(
                said = said.joinToString(" "),
                words = said.filter { it !in JOINING },
                ingredient = named?.second?.id,
                otherNames = named?.second?.let { listOf(it.english, it.french) }.orEmpty()
                    .map { name -> wordsOf(listOf(name)).filter { it !in JOINING } }
                    .filter { it.isNotEmpty() },
                kind = KINDS[said.singleOrNull()?.removeSuffix("s")],
            )
            if (leaveOut) without += want else wants += want
            leaveOut = false
        }
        wants
    }
    val filled = pieces.filter { it.isNotEmpty() }
    val isList = filled.size > 1
    return Asked(
        // In a list each piece is one thing, however many words it took to say.
        wants = if (isList) {
            filled.map { piece ->
                piece.singleOrNull() ?: Want(
                    piece.joinToString(" ") { it.said },
                    piece.flatMap { it.words },
                    null,
                )
            }
        } else {
            filled.flatten()
        },
        without = without,
        maxMinutes = minutes,
        neverCooked = never,
        isList = isList,
    )
}

private fun wordsOf(texts: List<String>): List<String> = texts
    .flatMap { folded(it).split(Regex("[^\\p{L}\\p{N}]+")) }
    .filter { it.isNotEmpty() }
    .distinct()

/**
 * How many slips turn [typed] into the start of [word]: a letter missed, added, wrong, or
 * two swapped. The rest of [word] is free, since a search runs while it is being typed.
 */
internal fun typosBetween(typed: String, word: String): Int {
    var older = IntArray(0)
    var previous = IntArray(word.length + 1) { it }
    for (i in 1..typed.length) {
        val current = IntArray(word.length + 1)
        current[0] = i
        for (j in 1..word.length) {
            val cost = if (typed[i - 1] == word[j - 1]) 0 else 1
            current[j] = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + cost)
            if (i > 1 && j > 1 && typed[i - 1] == word[j - 2] && typed[i - 2] == word[j - 1]) {
                current[j] = minOf(current[j], older[j - 2] + 1)
            }
        }
        older = previous
        previous = current
    }
    return previous.min()
}

/** The library in the order asked for. */
fun List<Recipe>.ordered(
    by: LibraryOrder,
    records: Map<RecipeId, CookRecord> = emptyMap(),
): List<Recipe> = when (by) {
    LibraryOrder.RECENT -> sortedByDescending { it.createdAt }
    LibraryOrder.TITLE -> sortedBy { folded(it.title) }
    // Nothing known about the time goes last rather than first.
    LibraryOrder.QUICKEST -> sortedBy { it.timings.totalMinutes ?: Int.MAX_VALUE }
    LibraryOrder.LAST_COOKED -> sortedByDescending { records[it.id]?.lastCooked ?: Long.MIN_VALUE }
}
