package app.cuisson.text

import kotlin.math.roundToInt

/**
 * Finds the cooking time a step tells you to wait.
 *
 * "Simmer gently for 35 minutes" should offer a timer for thirty-five minutes. The point
 * is a step you wait through, so this looks for a duration that follows a word about
 * cooking or waiting, and ignores the rest.
 *
 * Deliberately narrow. "Cut into 4 cm cubes" and "180°C for 1 hour" are different kinds
 * of number, and offering a timer for the wrong one is worse than offering none: someone
 * sets it, walks away, and comes back to a burnt pan.
 *
 * Amounts are read by [readAmountAt], the same reader ingredient lines use, so "1 1/2
 * hours" and "1½ hours" are ninety minutes and a range gives its lower end.
 */
fun durationInStep(text: String): Int? =
    WAITING.findAll(text)
        .mapNotNull { verb -> firstDurationIn(text, verb.range.last + 1) }
        .firstOrNull()
        ?.takeIf { it in 30..(12 * 3600) }

/**
 * The first duration after a verb, in the same sentence.
 *
 * Ninety characters rather than sixty. "cook, stirring often, until the onion has softened
 * and is turning translucent, about 5 minutes" puts seventy-eight characters between the
 * verb and the time, and that sentence is not unusual.
 */
private fun firstDurationIn(text: String, from: Int): Int? {
    val sentence = SENTENCE_END.find(text, from)?.range?.first ?: text.length
    val end = minOf(sentence, from + REACH)
    var at = from
    while (at < end) {
        val opensWord = at == 0 || !text[at - 1].isLetterOrDigit()
        if (opensWord && text[at] != ' ') {
            readDurationAt(text, at)?.let { seconds ->
                // "stirring every 10 minutes" is a rhythm, not a wait.
                if (!RHYTHM.containsMatchIn(text.substring(from, at))) return seconds
            }
        }
        at++
    }
    return null
}

private fun readDurationAt(text: String, at: Int): Int? {
    PHRASES.forEach { (phrase, seconds) ->
        if (phrase.matchesAt(text, at)) return seconds
    }

    val (value, afterAmount) = readCountAt(text, at) ?: return null
    val unit = UNIT.matchAt(text, skipFiller(text, afterAmount)) ?: return null
    val size = secondsPer(unit.value)
    var seconds = value * size
    val rest = unit.range.last + 1

    // "1 hr 15 minutes", "2 heures et 30 minutes" and "1h30" are one duration, not an hour
    // followed by a coincidence. The second amount has to come straight after the first
    // and be in a smaller unit.
    val half = HALF_MORE.matchAt(text, rest)
    if (half != null) {
        seconds += size / 2.0
    } else {
        val joiner = JOINER.matchAt(text, rest)?.range?.last?.plus(1) ?: rest
        readCountAt(text, joiner)?.let { (more, afterMore) ->
            val smaller = UNIT.matchAt(text, skipFiller(text, afterMore))
            when {
                smaller != null && secondsPer(smaller.value) < size ->
                    seconds += more * secondsPer(smaller.value)
                smaller == null && more < 60 && unit.value.lowercase() == "h" -> seconds += more * 60
            }
        }
    }
    return seconds.roundToInt()
}

/** A number in figures or in words, and where it ends. */
private fun readCountAt(text: String, at: Int): Pair<Double, Int>? {
    if (text.getOrNull(at)?.isLetter() == true) {
        val word = COUNT_WORD.matchAt(text, at) ?: return null
        val value = COUNTS[word.value.lowercase()] ?: return null
        var after = word.range.last + 1
        // "one and one-half hours"
        AND_A_HALF.matchAt(text, after)?.let { return (value + 0.5) to it.range.last + 1 }
        // "five to ten minutes": the lower end, as with figures.
        RANGE_WORD.matchAt(text, after)?.let { to ->
            COUNT_WORD.matchAt(text, to.range.last + 1)
                ?.takeIf { it.value.lowercase() in COUNTS }
                ?.let { after = it.range.last + 1 }
        }
        return value.toDouble() to after
    }
    val amount = readAmountAt(text, at)?.takeIf { it.where.first == at } ?: return null
    return amount.value to amount.where.last + 1
}

/** "5 more minutes" is still five minutes, and so is "5 bonnes minutes". */
private fun skipFiller(text: String, at: Int): Int =
    FILLER.matchAt(text, at)?.let { it.range.last + 1 } ?: at

private fun secondsPer(unit: String): Int = when (unit.first().lowercaseChar()) {
    'h' -> 3600
    's' -> 1
    else -> 60
}

private const val REACH = 95

/** Not the point in "1.5 hours", which has a digit after it. */
private val SENTENCE_END = Regex("[.!?;](?=\\s|$)")

private val UNIT = Regex(
    "(?:hours?|heures?|hrs?|h(?![a-z])|minutes?|mins?|mn|seconds?|secondes?|secs?)(?![a-z])",
    RegexOption.IGNORE_CASE,
)

private val FILLER = Regex(
    "\\s*(?:(?:more|additional|further|extra|longer|bonnes|petites)\\s+)?",
    RegexOption.IGNORE_CASE,
)

private val JOINER = Regex("\\s*(?:(?:and|et)\\s+)?", RegexOption.IGNORE_CASE)

private val HALF_MORE = Regex("\\s+(?:et\\s+demie|and\\s+a\\s+half)(?![a-z])", RegexOption.IGNORE_CASE)

private val AND_A_HALF = Regex(
    "\\s+and\\s+(?:a|one)[\\s-]half(?![a-z])",
    RegexOption.IGNORE_CASE,
)

private val RANGE_WORD = Regex("\\s+(?:to|or|ou|\u00e0)\\s+", RegexOption.IGNORE_CASE)

private val RHYTHM = Regex(
    "(?:every|each|toutes\\s+les|chaque)\\s*$",
    RegexOption.IGNORE_CASE,
)

private val COUNT_WORD = Regex("[a-z]+(?:-[a-z]+)?", RegexOption.IGNORE_CASE)

private val COUNTS = mapOf(
    "a" to 1, "an" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5,
    "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "twelve" to 12,
    "fifteen" to 15, "twenty" to 20, "twenty-five" to 25, "thirty" to 30, "forty" to 40,
    "forty-five" to 45, "sixty" to 60, "ninety" to 90,
    "une" to 1, "deux" to 2, "trois" to 3, "quatre" to 4, "cinq" to 5, "sept" to 7,
    "huit" to 8, "neuf" to 9, "dix" to 10, "douze" to 12, "quinze" to 15, "vingt" to 20,
    "vingt-cinq" to 25, "trente" to 30, "quarante" to 40, "quarante-cinq" to 45,
    "soixante" to 60,
)

/** Durations written without a number in front of the unit. */
private val PHRASES = listOf(
    "(?:an?\\s+)?half[\\s-](?:an?\\s+)?hour" to 1800,
    "(?:une\\s+)?demi[\\s-]heure" to 1800,
    "trois[\\s-]quarts?\\s+d[\u2019']heure" to 2700,
    "(?:un\\s+)?quart\\s+d[\u2019']heure" to 900,
    "(?:a\\s+)?quarter\\s+of\\s+an\\s+hour" to 900,
    "(?:une\\s+)?dizaine\\s+de\\s+minutes" to 600,
    "(?:une\\s+)?douzaine\\s+de\\s+minutes" to 720,
    "(?:une\\s+)?quinzaine\\s+de\\s+minutes" to 900,
    "(?:une\\s+)?vingtaine\\s+de\\s+minutes" to 1200,
    "(?:une\\s+)?trentaine\\s+de\\s+minutes" to 1800,
).map { (pattern, seconds) -> Regex(pattern, RegexOption.IGNORE_CASE) to seconds }

/**
 * Words about cooking or waiting, in both languages. Written as stems where the endings
 * vary, since a French method is as often "enfourner" as "enfournez".
 */
private val WAITING = Regex(
    "\\b(?:" +
        "simmer|cook|bak(?:e|ing)|boil|roast|rest|prov(?:e|ing)|proof|chill|marinat|fry|fries|saut|" +
        "steam|leav(?:e|ing)|stand|soak|reduc|brais|knead|infus|steep|microwave|refrigerat|" +
        "freez|broil|grill|poach|cool|ris(?:e|ing)|sear|toast|blanch|stir|beat|whisk|whip|mix|" +
        "blend|process|oven|until|warm|melt|sit|" +
        "mijot|repos|laiss|cuire|cuis(?:ez|son)|bouilli|enfourn|four\\b|rissol|reveni|" +
        "dorer|r[\u00e9e]frig[\u00e9e]r|marin|griller|pocher|blanchi|refroidi|ti[\u00e9e]di|" +
        "lever|fondre|remu|m[\u00e9e]lang|batt(?:re|ez)|fouett|p[\u00e9e]tri|chauffer|" +
        "pendant" +
        ")",
    RegexOption.IGNORE_CASE,
)
