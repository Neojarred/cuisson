package app.cuisson.text

import kotlin.math.roundToInt

/** Which system of measures a recipe is shown in. */
enum class MeasureSystem {
    /** Exactly what the author wrote, in whatever they wrote it in. */
    AS_WRITTEN,
    METRIC,
    IMPERIAL,
}

/**
 * Rewrites an ingredient line's measures for a reader who uses the other system.
 *
 * Like scaling, this replaces the characters that state a measure and nothing else, and it
 * happens when a line is shown. What is stored stays what was published, per ADR-0004.
 *
 * A line that already says it in the wanted system is left alone. "3/4 lb (340 g)" needs no
 * help, and the author's own figure beats anything worked out from theirs.
 *
 * Cups become grams only for the ingredients whose density the catalogue vouches for, flour,
 * sugar, butter and their relatives. Anything else becomes millilitres, because a guessed
 * density is how baking goes wrong. Spoons are left as spoons: they are how everybody
 * measures a spoonful, in both systems.
 */
fun convertIngredient(line: String, to: MeasureSystem): String {
    if (to == MeasureSystem.AS_WRITTEN || line.isBlank()) return line
    val found = measuresIn(line)
    if (found.any { it.unit.system == to && it.unit.kind != UnitMeasures.LENGTH }) return line

    val ingredient by lazy {
        parseIngredient(line).item?.let { resolveIngredient(it, emptyMap()).ingredient }
    }
    return rewrite(line, found) { measure ->
        val opening = line.substring(0, measure.range.first).isBlank()
        when {
            // "2 sticks (1 cup)" is the amount and then the amount again, so the bracket
            // has the ingredient's density too. The size of a tin does not need one.
            measure.unit.name == "stick" ->
                if (ingredient?.gramsPer?.containsKey("stick") == true) {
                    measure.inGrams(ingredient!!.gramsPer.getValue("stick"), to)
                } else null
            measure.unit.kind == UnitMeasures.VOLUME && to == MeasureSystem.METRIC -> {
                val density = ingredient?.gramsPerMl
                if (density != null && ingredient?.soldBy == SoldBy.MASS) {
                    measure.inGrams(measure.unit.size * density, to)
                } else {
                    measure.converted(to)
                }
            }
            else -> measure.converted(to).takeIf { opening || measure.unit.system != to }
        }
    }
}

/**
 * The same for a step, which is mostly the oven.
 *
 * Cups are left alone in a step. Without knowing what is in the cup the only honest answer
 * is millilitres, and "240 ml of flour" against an ingredient list saying 125 g would set
 * the two halves of one recipe against each other.
 */
fun convertStep(text: String, to: MeasureSystem): String {
    if (to == MeasureSystem.AS_WRITTEN || text.isBlank()) return text
    val warmed = convertTemperatures(text, to)
    return rewrite(warmed, measuresIn(warmed)) { measure ->
        when {
            measure.unit.kind == UnitMeasures.VOLUME || measure.unit.name == "stick" -> null
            alreadySaid(warmed, measure, to) -> null
            else -> measure.converted(to)
        }
    }
}

private enum class UnitMeasures { MASS, VOLUME, LENGTH }

/** [size] in grams, millilitres or centimetres. */
private data class ConvertibleUnit(val name: String, val system: MeasureSystem, val kind: UnitMeasures, val size: Double)

private val UNITS_BY_WORD: Map<String, ConvertibleUnit> = buildMap {
    fun unit(system: MeasureSystem, kind: UnitMeasures, size: Double, vararg words: String) =
        words.forEach { put(it, ConvertibleUnit(words.first(), system, kind, size)) }

    val us = MeasureSystem.IMPERIAL
    unit(us, UnitMeasures.MASS, 28.3495, "oz", "ounce", "ounces", "once", "onces")
    unit(us, UnitMeasures.MASS, 453.592, "lb", "lbs", "pound", "pounds", "livre", "livres")
    unit(us, UnitMeasures.MASS, 113.4, "stick", "sticks")
    // The cup a kitchen outside America would measure: 240 ml, not 236.588.
    unit(us, UnitMeasures.VOLUME, 240.0, "cup", "cups")
    // The Quebec tasse is the metric cup.
    unit(us, UnitMeasures.VOLUME, 250.0, "tasse", "tasses")
    unit(us, UnitMeasures.VOLUME, 30.0, "fl oz", "fluid ounce", "fluid ounces")
    unit(us, UnitMeasures.VOLUME, 475.0, "pint", "pints", "pt")
    unit(us, UnitMeasures.VOLUME, 950.0, "quart", "quarts", "qt", "qts")
    unit(us, UnitMeasures.VOLUME, 3785.0, "gallon", "gallons", "gal")
    unit(us, UnitMeasures.LENGTH, 2.54, "inch", "inches", "pouce", "pouces")

    val metric = MeasureSystem.METRIC
    unit(metric, UnitMeasures.MASS, 1.0, "g", "gr", "gram", "grams", "gramme", "grammes")
    unit(metric, UnitMeasures.MASS, 1000.0, "kg", "kilo", "kilos", "kilogram", "kilograms", "kilogramme", "kilogrammes")
    unit(metric, UnitMeasures.VOLUME, 1.0, "ml", "millilitre", "millilitres", "milliliter", "milliliters")
    unit(metric, UnitMeasures.VOLUME, 10.0, "cl", "centilitre", "centilitres")
    unit(metric, UnitMeasures.VOLUME, 100.0, "dl")
    unit(metric, UnitMeasures.VOLUME, 1000.0, "l", "litre", "litres", "liter", "liters")
    unit(metric, UnitMeasures.LENGTH, 1.0, "cm", "centimetre", "centimetres", "centimeter", "centimeters")
    unit(metric, UnitMeasures.LENGTH, 0.1, "mm")
}

private data class StatedMeasure(val amount: Amount, val unit: ConvertibleUnit, val range: IntRange, val hyphen: Boolean)

private val UNIT_WORD = Regex(
    "(\\s*-\\s*|\\s*)(?:de\\s+)?(fl\\.?\\s?oz|fluid\\s+ounces?|[a-z]+)\\.?",
    RegexOption.IGNORE_CASE,
)

private val SUSPENDED = Regex("-\\s*(?:to|or|\u00e0|ou)\\s+(?=\\d)", RegexOption.IGNORE_CASE)

private fun measuresIn(text: String): List<StatedMeasure> {
    val found = mutableListOf<StatedMeasure>()
    var suspended: Amount? = null
    var at = 0
    while (at < text.length) {
        val previous = text.getOrNull(at - 1)
        // "28 oz/796 ml" starts a second measure at the slash. "1/2" does not.
        val inFraction = previous == '/' && text.getOrNull(at - 2)?.isDigit() == true
        val starts = previous == null ||
            !(previous.isLetterOrDigit() || previous == '.' || previous == ',' || inFraction)
        val amount = if (starts && text[at] != ' ') {
            readAmountAt(text, at)?.takeIf { it.where.first == at }
        } else null
        if (amount == null) { at++; continue }
        val after = amount.where.last + 1
        val word = UNIT_WORD.matchAt(text, after)
        val unit = word?.groupValues?.get(2)?.lowercase()?.replace(".", "")
            ?.replace(Regex("\\s+"), " ")?.let(UNITS_BY_WORD::get)
        if (unit == null) {
            // "6- to 8-oz.": the first number borrows the second one's unit.
            val joined = SUSPENDED.matchAt(text, after)
            if (joined != null) {
                suspended = amount
                at = joined.range.last + 1
            } else {
                suspended = null
                at = after
            }
            continue
        }
        // The full stop belongs to "oz." and not to the end of a sentence.
        var end = word.range.last
        if (text[end] == '.' && (end == text.lastIndex || text.getOrNull(end + 2)?.isUpperCase() == true) &&
            unit.kind == UnitMeasures.LENGTH
        ) end--
        val lower = suspended
        suspended = null
        found += if (lower == null) {
            StatedMeasure(amount, unit, at..end, word.groupValues[1].contains('-'))
        } else {
            StatedMeasure(
                lower.copy(upper = amount.upper ?: amount.value),
                unit,
                lower.where.first..end,
                word.groupValues[1].contains('-'),
            )
        }
        at = end + 1
    }
    return found
}

private fun rewrite(text: String, measures: List<StatedMeasure>, say: (StatedMeasure) -> String?): String {
    var out = text
    measures.asReversed().forEach { measure ->
        val said = say(measure) ?: return@forEach
        out = out.replaceRange(measure.range, said)
        // "2 sticks (1 cup)" was one amount said twice and is now the same words twice.
        val echo = " ($said)"
        val next = measure.range.first + said.length
        if (out.startsWith(echo, next)) out = out.removeRange(next, next + echo.length)
    }
    return out
}

private fun StatedMeasure.converted(to: MeasureSystem): String? {
    if (unit.system == to) return null
    return when (unit.kind) {
        UnitMeasures.MASS -> inGrams(unit.size, to)
        UnitMeasures.VOLUME -> write(unit.size) { low, high -> volumes(low, high, to) }
        UnitMeasures.LENGTH -> write(unit.size) { low, high ->
            if (to == MeasureSystem.METRIC) {
                fun cm(v: Double) = if (v < 10) halves(v) else v.roundToInt().toString()
                range(cm(low), high?.let(::cm)) to "cm"
            } else {
                fun inch(v: Double) = formatAmount(nearest(v / 2.54, 4).coerceAtLeast(0.25))
                range(inch(low), high?.let(::inch)) to "inch"
            }
        }
    }
}

private fun StatedMeasure.inGrams(each: Double, to: MeasureSystem): String =
    write(each) { low, high -> masses(low, high, to) }

/** Keeps the author's hyphen, so "(14-ounce) can" reads "(400-g) can" and not "(400 g) can". */
private fun StatedMeasure.write(size: Double, say: (Double, Double?) -> Pair<String, String>): String {
    val (number, word) = say(amount.value * size, amount.upper?.let { it * size })
    val shown = if (amount.commaDecimal) number.replace('.', ',') else number
    return shown + (if (hyphen) "-" else " ") + word
}

private fun range(low: String, high: String?): String =
    if (high == null || high == low) low else "$low\u2013$high"

private fun masses(low: Double, high: Double?, to: MeasureSystem): Pair<String, String> {
    val top = high ?: low
    if (to == MeasureSystem.METRIC) {
        return if (top >= 1000) range(tenths(low / 1000), high?.let { tenths(it / 1000) }) to "kg"
        else range(round(low), high?.let(::round)) to "g"
    }
    return if (top >= 453) {
        range(quarters(low / 453.592), high?.let { quarters(it / 453.592) }) to "lb"
    } else {
        range(quarters(low / 28.3495), high?.let { quarters(it / 28.3495) }) to "oz"
    }
}

private fun volumes(low: Double, high: Double?, to: MeasureSystem): Pair<String, String> {
    val top = high ?: low
    if (to == MeasureSystem.METRIC) {
        return if (top >= 1000) range(tenths(low / 1000), high?.let { tenths(it / 1000) }) to "l"
        else range(round(low), high?.let(::round)) to "ml"
    }
    return when {
        top < 15 -> range(quarters(low / 5), high?.let { quarters(it / 5) }) to "tsp"
        top < 60 -> range(halfSteps(low / 15), high?.let { halfSteps(it / 15) }) to "tbsp"
        else -> range(quarters(low / 240), high?.let { quarters(it / 240) }) to
            if (top > 250) "cups" else "cup"
    }
}

/** To the nearest five, or ten once five is less than a scale can settle on. */
private fun round(value: Double): String = when {
    value < 20 -> value.roundToInt().coerceAtLeast(1)
    value < 200 -> (value / 5).roundToInt() * 5
    else -> (value / 10).roundToInt() * 10
}.toString()

private fun tenths(value: Double): String =
    ((value * 100).roundToInt() / 100.0).toString().removeSuffix(".0")

private fun halves(value: Double): String =
    (nearest(value, 2).coerceAtLeast(0.5)).toString().removeSuffix(".0")

private fun quarters(value: Double): String = formatAmount(nearest(value, 4).coerceAtLeast(0.25))

private fun halfSteps(value: Double): String = formatAmount(nearest(value, 2).coerceAtLeast(0.5))

private fun nearest(value: Double, per: Int): Double = (value * per).roundToInt().toDouble() / per

/** "13 x 9-inch (33 x 23 cm)": the author already gave the other one, next to it. */
private fun alreadySaid(text: String, measure: StatedMeasure, to: MeasureSystem): Boolean {
    val near = text.substring(
        (measure.range.first - 24).coerceAtLeast(0),
        (measure.range.last + 24).coerceAtMost(text.length),
    )
    return measuresIn(near).any { it.unit.system == to && it.unit.kind == measure.unit.kind }
}

// Temperatures

private const val DEGREE = "(?:\\s*(?:\u00b0|\u00ba|\u02da)\\s*|\\s*degr(?:ees|\u00e9s)\\s*|\\s*deg\\s*)"

private val FAHRENHEIT = Regex("(\\d{2,3})(?:$DEGREE)?(?:F|Fahrenheit)\\b")
private val CELSIUS = Regex("(\\d{2,3})(?:$DEGREE)?(?:C|Celsius)\\b")

/** No letter after it. Only an oven this hot settles which scale it was. */
private val BARE = Regex("(\\d{3})$DEGREE(?![CF\\d])", RegexOption.IGNORE_CASE)

private fun convertTemperatures(text: String, to: MeasureSystem): String {
    val metric = to == MeasureSystem.METRIC
    if ((if (metric) CELSIUS else FAHRENHEIT).containsMatchIn(text)) return text
    return if (metric) {
        BARE.replace(FAHRENHEIT.replace(text) { celsius(it.groupValues[1]) }) { match ->
            // 300 and up is past what a home oven does in Celsius.
            if (match.groupValues[1].toInt() < 300) match.value
            else celsius(match.groupValues[1]) + if (match.value.endsWith(' ')) " " else ""
        }
    } else {
        CELSIUS.replace(text) {
            val f = it.groupValues[1].toInt() * 9 / 5.0 + 32
            "${(f / 5).roundToInt() * 5}\u00b0F"
        }
    }
}

private fun celsius(fahrenheit: String): String {
    val c = (fahrenheit.toInt() - 32) * 5 / 9.0
    // Ovens in fives. A thermometer in a chicken to the degree, because there it matters.
    val shown = if (c < 120) c.roundToInt() else (c / 5).roundToInt() * 5
    return "$shown\u00b0C"
}

/**
 * An ingredient line as the screen shows it, scaled and in the reader's measures.
 *
 * Scaled first. Converting first would round "1/4 cup" to 60 ml and then multiply the
 * rounding by however many people are coming.
 */
fun displayIngredient(line: String, factor: Double, measures: MeasureSystem): String =
    convertIngredient(scaleIngredient(line, factor), measures)
