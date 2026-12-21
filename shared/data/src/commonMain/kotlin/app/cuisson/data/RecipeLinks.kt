package app.cuisson.data

import app.cuisson.domain.IngredientLine
import app.cuisson.domain.Recipe
import app.cuisson.domain.RecipeId
import app.cuisson.text.itemKeys
import app.cuisson.text.parseIngredient
import app.cuisson.text.saysBought
import app.cuisson.text.titleKeys
import kotlin.time.Instant

/** Enough of a recipe to tell whether a line names it. */
data class Titled(val id: RecipeId, val title: String, val createdAt: Instant)

/**
 * Which ingredient lines stand for another recipe in the library.
 *
 * Worked out on every read and never stored: a line stands for a recipe whenever it names
 * one, as "1 pâte brisée" names a recipe called "Pâte brisée". So a recipe arriving by sync
 * links the lines that name it on every phone at once, without either phone writing anything,
 * and two phones never disagree about a link. The only thing stored is the user's own "not
 * this recipe", in [IngredientLine.notLinkedTo].
 *
 * Names are compared whole, by the rules the shopping list uses to recognise an ingredient,
 * so "chicken tikka masala paste" never stands for a recipe called "Chicken tikka masala".
 * Two recipes with the same name: the older one, which is the one the user has had longest.
 */
class RecipeLinks(
    titles: Collection<Titled>,
    /** Kept by a caller that reads the whole library often, so a line is read once. */
    private val keysOfLine: MutableMap<String, Set<String>> = HashMap(),
    private val find: (RecipeId) -> Recipe?,
) {

    private val byKey: Map<String, RecipeId> = buildMap {
        // A copy made when two phones disagreed keeps its original's age and name, so the
        // original has to be preferred by hand.
        titles.sortedWith(compareBy<Titled>({ isCopy(it.title) }, { it.createdAt }, { it.id.value })).forEach { titled ->
            titleKeys(titled.title).forEach { key -> if (key !in this) put(key, titled.id) }
        }
    }

    /** The recipe [line] of [owner] stands for, if it names one and the user has not said no. */
    fun target(owner: Recipe, line: IngredientLine): Recipe? {
        val (key, recipe) = named(owner, line) ?: return null
        val refused = line.notLinkedTo
        // Refused by the name the line matched, so renaming "Pâte brisée maison" to "Pâte brisée"
        // does not quietly take back the user's no.
        if (refused != null && (refused == key || refused in titleKeys(recipe.title))) return null
        return recipe
    }

    /** The recipe [line] names, whether or not the user has said no to it, and the name it matched. */
    private fun named(owner: Recipe, line: IngredientLine): Pair<String, Recipe>? {
        if (byKey.isEmpty()) return null
        val keys = keysOfLine.getOrPut(line.text) {
            if (saysBought(line.text)) emptySet() else parseIngredient(line.text).item?.let(::itemKeys) ?: emptySet()
        }
        // The fullest wording first, so "pâte brisée maison" finds a recipe of that name before
        // one called "Pâte brisée".
        val key = keys.firstOrNull { it in byKey } ?: return null
        val id = byKey.getValue(key)
        if (id == owner.id) return null
        return key to (find(id) ?: return null)
    }

    /** The recipe a line names even after the user said no, for the editor to offer it back. */
    fun namedBy(owner: Recipe, line: IngredientLine): Recipe? = named(owner, line)?.second

    /** What [notLinkedTo][IngredientLine.notLinkedTo] holds once the user says no to [line]'s recipe. */
    fun refusal(owner: Recipe, line: IngredientLine): String? = named(owner, line)?.first

    /** Every line of [recipe] that stands for another recipe, by line id. */
    fun linksIn(recipe: Recipe): Map<String, Recipe> =
        recipe.ingredients.mapNotNull { line -> target(recipe, line)?.let { line.id to it } }.toMap()

    /**
     * What [recipe] is made of all the way down: each line that stands for a recipe replaced by
     * that recipe's own lines, and the recipes that were opened on the way.
     */
    fun madeOf(recipe: Recipe): Pair<List<IngredientLine>, List<Recipe>> {
        val opened = mutableListOf<Recipe>()
        fun lines(of: Recipe, path: List<RecipeId>): List<IngredientLine> = of.ingredients.flatMap { line ->
            val sub = expandable(of, line, path)
            if (sub == null) listOf(line) else lines(sub, path + sub.id).also { opened += sub }
        }
        return lines(recipe, listOf(recipe.id)) to opened
    }

    /**
     * The recipe [line] should be replaced by when adding up what to buy: not one the path has
     * already been through, not past [DEEPEST], and not one with no ingredients written down,
     * which would make the line vanish from the list.
     */
    fun expandable(owner: Recipe, line: IngredientLine, path: List<RecipeId>): Recipe? =
        target(owner, line)?.takeIf { it.id !in path && path.size < DEEPEST && it.ingredients.isNotEmpty() }

    companion object {
        /** From a library already in memory. */
        fun of(library: Collection<Recipe>, keysOfLine: MutableMap<String, Set<String>> = HashMap()): RecipeLinks {
            val byId = library.associateBy { it.id }
            return RecipeLinks(library.map { Titled(it.id, it.title, it.createdAt) }, keysOfLine) { byId[it] }
        }

        /** How deep a recipe inside a recipe inside a recipe may go before Cuisson stops following. */
        const val DEEPEST = 6

        private fun isCopy(title: String): Boolean = Regex("""\((copy|copie)( \d+)?\)\s*$""", RegexOption.IGNORE_CASE).containsMatchIn(title)
    }
}

/**
 * How many times its own written amount of [sub] a line asks for, at [factor] times the
 * parent's own amount.
 *
 * "12 crêpes" from a recipe for 24 crêpes is half of it, and "250 g" from a recipe for 500 g
 * likewise. "2 pâtes brisées" is two of a recipe that makes one thing, or says nothing of what
 * it makes. Anything that cannot be measured against the recipe, "12 crêpes" from a recipe for
 * 4 people or "200 g de pâte brisée" from one for 6, is the recipe made once: a count of crêpes
 * read as a count of batches bought ten litres of milk.
 */
fun batchesOf(line: IngredientLine, sub: Recipe, factor: Double): Double {
    val parsed = parseIngredient(line.text)
    val asked = parsed.quantityMin ?: return factor
    val made = sub.servings?.count?.takeIf { it > 0 }
    val madeOf = sub.servings?.unit
    val each = when {
        parsed.unit == null && madeOf != null && made != null && namesTheSame(parsed.item, madeOf) -> asked / made
        parsed.unit == null -> if (made == null || made == 1.0) asked else 1.0
        made == null || madeOf == null -> 1.0
        else -> {
            val yieldUnit = parseIngredient("1 $madeOf").unit
            val askedUnit = parsed.unit!!
            when {
                yieldUnit == askedUnit -> asked / made
                askedUnit in GRAMS && yieldUnit in GRAMS ->
                    asked * GRAMS.getValue(askedUnit) / (made * GRAMS.getValue(yieldUnit!!))
                askedUnit in MILLILITRES && yieldUnit in MILLILITRES ->
                    asked * MILLILITRES.getValue(askedUnit) / (made * MILLILITRES.getValue(yieldUnit!!))
                else -> 1.0
            }
        }
    }
    return each * factor
}

/** Whether a line's item is what a recipe says it makes: "burger buns" and "buns", "crêpes" and "crêpes". */
private fun namesTheSame(item: String?, madeOf: String): Boolean {
    val asked = item?.let(::itemKeys).orEmpty()
    val made = itemKeys(madeOf)
    return asked.any { a -> made.any { m -> " $a ".contains(" $m ") } }
}
