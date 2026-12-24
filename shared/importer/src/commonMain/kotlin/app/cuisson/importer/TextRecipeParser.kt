package app.cuisson.importer

import app.cuisson.domain.DraftIngredient
import app.cuisson.domain.DraftRecipe
import app.cuisson.domain.DraftStep
import app.cuisson.domain.ExtractionTier
import app.cuisson.domain.ExtractionWarning
import app.cuisson.domain.SourceNote
import app.cuisson.importer.print.PageText

/**
 * Reads a recipe out of plain text somebody typed or pasted.
 *
 * This is the path for a recipe dictated by a relative, copied out of a message, typed from a
 * card, or written under a video. There is no markup to lean on, so it works from the shape
 * of the writing:
 * ingredient lines are short and start with an amount, method lines are sentences.
 *
 * It is wrong sometimes, and that is expected rather than hidden. Everything it produces
 * goes to the Review, and a line it misfiled is one tap from being moved. What it must
 * never do is drop a line: every line with words in it ends up somewhere. Only rows of
 * hashtags and rows of dashes are left out.
 */
object TextRecipeParser {

    /**
     * [caption] is for words written under a video, where the recipe sits among links, credits
     * and lists of keywords. Whatever belongs to neither half is kept with the author's notes,
     * out of the way. Text a person typed here themselves is taken at its word instead.
     */
    fun parse(text: String, providedTitle: String? = null, caption: Boolean = false): DraftRecipe {
        val lines = unfolded(text).lines().map(::withoutDecoration)
        val measured = blocksWithAmounts(lines)
        val notes = mutableListOf<String>()
        val warnings = mutableListOf<ExtractionWarning>()

        var title = providedTitle?.let { if (caption) withoutHashtags(it) else it.trim() }.orEmpty()
        val ingredients = mutableListOf<DraftIngredient>()
        val steps = mutableListOf<DraftStep>()
        var servings: String? = null
        val minutes = mutableMapOf<Timing, Int>()
        var group: String? = null

        var section = if (providedTitle != null) Section.UNKNOWN else Section.LOOKING_FOR_TITLE

        for ((index, raw) in lines.withIndex()) {
            var line = raw
            if (line.isEmpty() || line.split(' ').all { it.startsWith("#") && it.length > 1 }) continue

            headingFor(line)?.let { heading ->
                section = heading
                group = null
                continue
            }
            // "Ingredients (serves 4):" and "Ingredients: 2 eggs, salt" say two things at once.
            // "Préparation : 20 min" says how long, and is not where the method starts.
            val timed = timingsIn(line) != null
            headingWithMore(line)?.let { (heading, rest) ->
                // Unless it comes after the list, where it is both.
                if (!timed || section != Section.METHOD && ingredients.isNotEmpty()) {
                    section = heading
                    group = null
                }
                if (!timed) line = rest
            }
            if (caption && (addressIn(line) != null || repeatsTitle(line, title))) {
                if (addressIn(line) != null) notes += line
                continue
            }
            if (caption && isKeywords(index, lines)) {
                notes += line
                continue
            }
            // Past the list, into the credits: a paragraph of its own with no amount in it.
            if (caption && section == Section.INGREDIENTS && ingredients.isNotEmpty() && group == null &&
                lines[index - 1].isEmpty() && !measured[index]
            ) section = Section.UNKNOWN

            val facts = timingsIn(line)
            if (facts != null) { facts.forEach { (timing, value) -> minutes.getOrPut(timing) { value } }; continue }
            val said = if (caption) line.substringBefore(" \u00b7 ") else line
            val count = servingsIn(said)
            if (count != null && servings == null) {
                servings = count
                if (said != line) notes += line
                continue
            }
            // "Cuisson : 35 min à 180°" is a time and also something to do.
            TIMED_STEP.find(line)?.let { match ->
                parseDurationMinutes(match.groupValues[1])?.let { minutes.getOrPut(Timing.COOK) { it } }
                steps += DraftStep(line)
                continue
            }
            if (section != Section.LOOKING_FOR_TITLE && isGroup(line)) {
                group = stripBullet(line).trimEnd(':', ' ', '-').takeUnless { INTRODUCTION.containsMatchIn(it) }
                continue
            }

            when (section) {
                Section.LOOKING_FOR_TITLE -> {
                    title = stripBullet(line)
                    section = Section.UNKNOWN
                }
                Section.INGREDIENTS -> listed(line).forEach { ingredients += DraftIngredient(it, group) }
                Section.METHOD -> steps += DraftStep(stripNumbering(line), group)
                Section.UNKNOWN ->
                    if (caption && isAside(line, measured[index], steps.isEmpty() && ingredients.isEmpty())) {
                        notes += line
                    } else if (looksLikeIngredient(line)) {
                        ingredients += DraftIngredient(stripBullet(line), group)
                    } else {
                        steps += DraftStep(stripNumbering(line), group)
                    }
            }
        }

        if (title.isBlank()) warnings += ExtractionWarning.NO_TITLE
        if (ingredients.isEmpty()) warnings += ExtractionWarning.NO_INGREDIENTS
        if (steps.isEmpty()) warnings += ExtractionWarning.NO_STEPS

        return DraftRecipe(
            title = title,
            servingsText = servings,
            prepMinutes = minutes[Timing.PREP],
            cookMinutes = minutes[Timing.COOK],
            totalMinutes = minutes[Timing.TOTAL]
                ?: minutes.values.sum().takeIf { it > 0 },
            ingredientLines = ingredients,
            steps = steps,
            sourceNotes = notes.map { SourceNote(label = null, text = it) },
            tier = ExtractionTier.HAND_WRITTEN,
            warnings = warnings,
        )
    }

    /** The recipe on a page whose lines are already sorted, so that nothing is sorted twice. */
    internal fun sorted(page: PageText): DraftRecipe {
        var servings: String? = null
        val minutes = mutableMapOf<Timing, Int>()
        val notes = page.notes.toMutableList()
        page.facts.forEach { fact ->
            val times = timingsIn(fact)
            val count = servingsIn(fact)
            when {
                times != null -> times.forEach { (timing, value) -> if (minutes.getOrPut(timing) { value } != value) notes += fact }
                // Printed in capitals for the look of the page. "4 PERSONNES" beside a button is shouting.
                servings == null && count != null -> servings = if (count.none(Char::isLowerCase)) count.lowercase() else count
                !count.equals(servings, ignoreCase = true) -> notes += fact
            }
        }
        val ingredients = mutableListOf<DraftIngredient>()
        val steps = mutableListOf<DraftStep>()
        var group: String? = null
        page.ingredients.forEach { line ->
            if (line.heading) group = line.text.takeUnless { INTRODUCTION.containsMatchIn(it) }
            else listed(line.text).forEach { ingredients += DraftIngredient(it, group, unsure = line.unsure) }
        }
        group = null
        page.steps.forEach { line ->
            if (line.heading) group = line.text else steps += DraftStep(stripNumbering(line.text), group, unsure = line.unsure)
        }
        return DraftRecipe(
            title = page.title,
            servingsText = servings,
            prepMinutes = minutes[Timing.PREP],
            cookMinutes = minutes[Timing.COOK],
            totalMinutes = minutes[Timing.TOTAL] ?: minutes.values.sum().takeIf { it > 0 },
            ingredientLines = ingredients,
            steps = steps,
            sourceNotes = notes.map { SourceNote(label = null, text = it) },
            tier = ExtractionTier.PHOTO,
            warnings = listOfNotNull(
                ExtractionWarning.NO_TITLE.takeIf { page.title.isBlank() },
                ExtractionWarning.NO_INGREDIENTS.takeIf { ingredients.isEmpty() },
                ExtractionWarning.NO_STEPS.takeIf { steps.isEmpty() },
            ),
        )
    }

    /** The "pour 4 personnes" of "Ingrédients pour 4 personnes". */
    internal fun ingredientsFor(line: String): String? =
        INGREDIENTS_FOR.find(line.trim(' ', ':', '.'))?.groupValues?.get(1)?.takeIf { servingsIn(it) != null }

    internal enum class Named { INGREDIENTS, METHOD }

    /** Which half of a recipe a line is the heading of, if it is one. */
    internal fun partNamed(line: String): Named? = when (headingFor(line)) {
        Section.INGREDIENTS -> Named.INGREDIENTS
        Section.METHOD -> Named.METHOD
        else -> null
    }

    internal fun startsWithAmount(line: String): Boolean =
        STARTS_WITH_AMOUNT.containsMatchIn(stripBullet(line)) && !NUMBERED_LINE.containsMatchIn(stripBullet(line))

    /** "Ingrédients : 250 g de farine, 3 œufs", as what it is the heading of and what follows. */
    internal fun partAndRest(line: String): Pair<Named, String>? {
        if (timingsIn(line) != null) return null
        val (section, rest) = headingWithMore(line) ?: return null
        return (if (section == Section.INGREDIENTS) Named.INGREDIENTS else Named.METHOD) to rest
    }

    /** "1 poulet, 4 oignons, 2 gousses d'ail" is a list, however long it is. */
    internal fun isRunOfIngredients(line: String): Boolean = startsWithAmount(line) && listed(line).size > 1

    /** Whether a line says only how many it is for or how long it takes. */
    internal fun isFact(line: String): Boolean = timingsIn(line) != null || servingsIn(line) != null

    /** For each line, whether the paragraph it is in states an amount of something. */
    private fun blocksWithAmounts(lines: List<String>): List<Boolean> {
        val result = MutableList(lines.size) { false }
        var from = 0
        for (i in 0..lines.size) {
            if (i < lines.size && lines[i].isNotEmpty()) continue
            val any = (from until i).any { isAmount(lines[it]) }
            (from until i).forEach { result[it] = any }
            from = i + 1
        }
        return result
    }

    private fun isAmount(line: String) =
        STARTS_WITH_AMOUNT.containsMatchIn(stripBullet(line)) && looksLikeIngredient(line)

    /** A line of a caption that is about the video rather than the food. */
    private fun isAside(line: String, measured: Boolean, beforeAnything: Boolean): Boolean {
        if (NUMBERED_LINE.containsMatchIn(line)) return false
        if (looksLikeIngredient(line)) return !measured
        return beforeAnything
    }

    /**
     * Search terms put under the video for the site to find: "pasta, easy pasta, quick dinner",
     * or a run of at least five short lines with no amount, number or full stop in any of them.
     */
    private fun isKeywords(index: Int, lines: List<String>): Boolean {
        val line = lines[index]
        if (line.last() !in ".!?" && line.count { it == ',' } >= 5 && !isAmount(line)) return true
        fun bare(text: String) = text.isNotEmpty() && text.length < 40 && text.last() !in ".!?:" &&
            text.none { it.isDigit() } && headingFor(text) == null
        if (!bare(line)) return false
        var from = index
        while (from > 0 && bare(lines[from - 1])) from--
        var to = index
        while (to < lines.lastIndex && bare(lines[to + 1])) to++
        val run = lines.subList(from, to + 1)
        // Search terms say the same word over and over. A list of seasonings does not.
        val words = run.map { it.lowercase().split(' ').toSet() }
        val most = words.flatten().groupingBy { it }.eachCount().filterKeys { it.length > 3 }.values.maxOrNull() ?: 0
        return run.size >= 5 && most * 2 >= run.size
    }

    private fun repeatsTitle(line: String, title: String): Boolean =
        line.length > 8 && title.startsWith(line, ignoreCase = true)

    private fun withoutHashtags(title: String): String =
        withoutDecoration(title.replace(HASHTAG, "").trim()).replace(Regex("\\s+"), " ")

    /** Whether [text] is a recipe in itself, rather than a link with a few words around it. */
    fun holdsARecipe(text: String): Boolean {
        val lines = unfolded(text).lines().map(::withoutDecoration).filter { it.isNotEmpty() }
        if (lines.size < 3) return false
        val amounts = lines.count(::isAmount)
        val headings = lines.count { headingFor(it) != null || headingWithMore(it) != null }
        return amounts >= 2 || headings >= 2
    }

    /**
     * Some apps hand a caption over as one long line. The headings inside it are still there,
     * so each goes back on its own line, and so do numbered steps after the method begins.
     */
    private fun unfolded(text: String): String {
        val keycaps = text.replace(KEYCAP) { it.groupValues[1] + ". " }
        if (keycaps.lines().count { it.isNotBlank() } > 2) return keycaps
        val broken = INLINE_HEADING.replace(keycaps) { "\n" + it.value.trim() }
        if (broken == keycaps) return keycaps
        val method = broken.lines().indexOfLast { headingWithMore(it.trim())?.first == Section.METHOD }
        return broken.lines().mapIndexed { i, line ->
            if (i == method) INLINE_NUMBER.replace(line) { "\n" + it.value.trim() + " " } else line
        }.joinToString("\n")
    }

    /** Emoji at either end of a line are decoration. The ones in the middle are the writer's. */
    private fun withoutDecoration(line: String): String = line.trim()
        .dropWhile { !it.isLetterOrDigit() && it !in "\u00bd\u00bc\u00be\u2153\u2154\u215b\u215c\u215d\u215e(#\"\u00ab" }
        .dropLastWhile { it.isWhitespace() || it.isSurrogate() || it.category in DECORATION }

    private fun headingWithMore(line: String): Pair<Section, String>? {
        ingredientsFor(line)?.let { return Section.INGREDIENTS to it }
        val match = HEADING_AND_REST.find(line) ?: return null
        val heading = headingFor(match.groupValues[1]) ?: return null
        val rest = match.groupValues[2].trim(' ', '(', ')', ':', '-', '\u2013')
        return if (rest.isEmpty()) null else heading to rest
    }

    /** "2 eggs, 200 g flour, salt" on one line is three ingredients. "2 eggs, beaten" is one. */
    private fun listed(line: String): List<String> {
        val parts = stripBullet(line).split(COMMA).map { it.trim().trimEnd('.') }.filter { it.isNotEmpty() }
        val amounts = parts.count { STARTS_WITH_AMOUNT.containsMatchIn(it) }
        return if (parts.size >= 3 && amounts >= 2) parts else listOf(stripBullet(line))
    }

    /** "For the sauce:" and "Pour la sauce :" divide a list rather than belong to it. */
    private fun isGroup(line: String): Boolean =
        (line.endsWith(':') || line.endsWith(":-")) && line.length < 50 && line.none { it.isDigit() }

    private fun servingsIn(line: String): String? =
        (SERVINGS.find(line) ?: PORTIONS.find(line))?.let { (it.groupValues[1] + " " + it.groupValues[2]).trim() }

    private enum class Timing { PREP, COOK, TOTAL }

    /** "Prep: 10 min | Cook: 1 h". Null unless the whole line is that. */
    private fun timingsIn(line: String): Map<Timing, Int>? {
        val found = line.split('|', '\u00b7', '\u2022').map { it.trim() }.filter { it.isNotEmpty() }.map { part ->
            val match = TIMING.find(withoutDecoration(part)) ?: return null
            val minutes = parseDurationMinutes(match.groupValues[2]) ?: return null
            val name = match.groupValues[1].lowercase()
            when {
                "prep" in name || "pr\u00e9p" in name -> Timing.PREP
                "total" in name -> Timing.TOTAL
                else -> Timing.COOK
            } to minutes
        }
        return found.toMap().takeIf { it.isNotEmpty() }
    }

    private enum class Section { LOOKING_FOR_TITLE, UNKNOWN, INGREDIENTS, METHOD }

    /**
     * People label the two halves, in either language, with or without punctuation. A
     * heading is only a heading if it is short: a sentence that happens to contain the
     * word "preparation" is a step.
     */
    private fun headingFor(line: String): Section? {
        val cleaned = line.lowercase().trim(' ', ':', '-', '—', '.', '#', '*')
            .removePrefix("les ").removePrefix("the ").removePrefix("full ")
        if (cleaned.length > 24) return null
        return when {
            cleaned in INGREDIENT_HEADINGS -> Section.INGREDIENTS
            cleaned in METHOD_HEADINGS -> Section.METHOD
            else -> null
        }
    }

    /**
     * An ingredient line usually opens with an amount, and is short. A method line is a
     * sentence. Where the two disagree, the amount wins, because "2 eggs" is an
     * ingredient however it is punctuated.
     */
    private fun looksLikeIngredient(line: String): Boolean {
        val body = stripBullet(line)
        val words = body.split(Regex("\\s+")).size

        // "2) Add the stock and simmer" opens with a digit and is not two of anything.
        // A writer numbering their own steps is checked before amounts, or every
        // numbered step becomes an ingredient.
        if (NUMBERED_LINE.containsMatchIn(body) && words > 6) return false

        if (STARTS_WITH_AMOUNT.containsMatchIn(body)) return true
        val endsLikeSentence = body.endsWith('.') || body.endsWith('!')
        return words <= 7 && !endsLikeSentence
    }

    private fun stripBullet(line: String): String =
        line.trimStart('-', '*', '•', '·', '–', '—', ' ').trim()

    /** "1." and "Step 3:" are the writer numbering their own steps, not part of them. */
    private fun stripNumbering(line: String): String =
        stripBullet(line).replace(STEP_NUMBER, "").trim()

    private val INGREDIENT_HEADINGS = setOf(
        "ingredients", "ingredient", "ingrédients", "ingredients list",
        "you will need", "you'll need", "il vous faut", "ingrédient",
    )

    private val METHOD_HEADINGS = setOf(
        "method", "instructions", "directions", "steps", "preparation",
        "instruction", "direction", "préparation", "étapes", "etapes", "réalisation", "realisation",
        "how to make it", "method of preparation",
    )

    private val STARTS_WITH_AMOUNT = Regex(
        """^\s*(?:(?:\d+(?:[.,/]\d+)?(?:kg|g|mg|ml|cl|dl|l|oz|lb|tsp|tbsp)?|une?|deux|trois|quatre|a|an)\b|[½¼¾⅓⅔⅛⅜⅝⅞])""",
        RegexOption.IGNORE_CASE,
    )

    /** A leading "1.", "2)" or "3:" that the writer used to number their own steps. */
    private val NUMBERED_LINE = Regex("""^\s*\d{1,2}\s*(?:[.):\-]\s+\S|[.)]\p{L})""")

    private val STEP_NUMBER = Regex(
        """^\s*(?:(?:step|étape|etape)\s*\d+\s*[.):\-–]?\s*|\d{1,2}\s*(?:[.):\-]\s+|[.)](?=\p{L})))""",
        RegexOption.IGNORE_CASE,
    )

    private const val HEADING_WORDS =
        "ingr[eé]dients?|you(?:'ll| will) need|il vous faut|method|instructions?|directions?|" +
            "steps|pr[eé]paration|[eé]tapes|r[eé]alisation"

    private val HEADING_AND_REST = Regex("^($HEADING_WORDS)\\s*(?=[(:\u2013-])(.+)$", RegexOption.IGNORE_CASE)

    private val INGREDIENTS_FOR = Regex("^ingr[eé]dients?\\s+((?:pour|for)\\s+\\d.*)$", RegexOption.IGNORE_CASE)

    private val INLINE_HEADING = Regex("(?<=\\S)\\s+(?:$HEADING_WORDS)\\s*:", RegexOption.IGNORE_CASE)

    private val INLINE_NUMBER = Regex("\\s\\d{1,2}[.)]\\s+(?=\\p{L})")

    /** "1" inside a keycap, which is how a caption numbers its steps. */
    private val KEYCAP = Regex("(\\d)\uFE0F?\u20E3\\s*")

    /** Not the comma in "1,5 kg", nor one inside brackets. */
    private val COMMA = Regex(",(?!\\d)(?![^(]*\\))")

    /** "Pour 4 personnes" counts people. "Pour 200 ml milk" is English, and a step. */
    private val SERVINGS = Regex(
        "^(?:serves|servings|for(?=\\s+\\d+(?:\\s*[-\u2013]\\s*\\d+)?\\s+(?:people|persons|servings)\\b)|makes|yields?|pour(?=[^\\p{L}]*(?:\u00e0 \\d+ )?(?:personnes?|pers|parts?|portions?|convives|pi\u00e8ces|(?:petite?s? )?(?:cr\u00eapes|gaufres|blinis|cookies|biscuits|sabl\u00e9s|muffins|madeleines|brioches|pains|verrines|tartelettes|pots|bocaux|verres|beignets|macarons))\\b)|portions?)\\s*[:-]?\\s*(\\d+(?:\\s*(?:[-\u2013]|to|\u00e0)\\s*\\d+)?)\\s*([\\p{L} ]{0,24})\\.?$",
        RegexOption.IGNORE_CASE,
    )

    /** The same without a word in front, as cookbooks print it. */
    private val PORTIONS = Regex(
        "^(\\d+(?:\\s*(?:[-\u2013]|to|\u00e0)\\s*\\d+)?)\\s+(personnes|pers|parts|portions|convives|servings|people)\\.?$",
        RegexOption.IGNORE_CASE,
    )

    private val TIMING = Regex(
        "^((?:temps (?:de )?)?(?:prep(?:aration)?|pr[eé]p(?:aration)?|cook(?:ing)?|cuisson|bake|total)(?: time)?)\\s*:?\\s*" +
            "(\\d[\\d .,]*(?:h|m|hours?|hrs?|heures?|minutes?|mins?|mn)\\b[\\w ]{0,14})$",
        RegexOption.IGNORE_CASE,
    )

    private val HASHTAG = Regex("#[\\p{L}\\p{N}_]+")

    private val TIMED_STEP = Regex(
        "^(?:cuisson|cook(?:ing)?(?: time)?|bake)\\s*:\\s*(\\d+\\s*(?:h|min|mn|minutes?|heures?|hours?)\\b)\\s*\\S.+",
        RegexOption.IGNORE_CASE,
    )

    /** "Here is the full recipe:" introduces the list and is not a part of it. */
    private val INTRODUCTION = Regex("\\b(?:recipe|recette|ingredients?|ingr\u00e9dients?)\\b", RegexOption.IGNORE_CASE)

    private val DECORATION = setOf(
        CharCategory.OTHER_SYMBOL, CharCategory.NON_SPACING_MARK, CharCategory.ENCLOSING_MARK,
        CharCategory.FORMAT, CharCategory.MODIFIER_SYMBOL,
    )
}
