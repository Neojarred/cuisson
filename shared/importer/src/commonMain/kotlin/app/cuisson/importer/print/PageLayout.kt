package app.cuisson.importer.print

import app.cuisson.importer.TextRecipeParser
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** What the pages say, sorted into what a pasted recipe would have looked like. */
internal class PageText(
    val title: String,
    val facts: List<String>,
    val ingredients: List<PageLine>,
    val steps: List<PageLine>,
    /** The words around the recipe: what introduces it, tips, the name of the chapter. */
    val notes: List<String>,
)

/** An ingredient or a step, or the [heading] over some of them. [unsure] when any of it was hard to make out. */
internal class PageLine(val text: String, val unsure: Boolean = false, val heading: Boolean = false)

/**
 * Puts the lines read off a page in the order a person reads them, and joins those that are one
 * line broken in two by the width of a column.
 *
 * A page says what belongs together by where things are and how large they are, none of which is
 * left once it is text. So all of that is used here, and what comes out goes through the same
 * rules as a recipe somebody pasted.
 */
internal object PageLayout {

    fun read(pages: List<PrintedPage>): PageText {
        var title = ""
        val facts = mutableListOf<String>()
        val ingredients = mutableListOf<PageLine>()
        val steps = mutableListOf<PageLine>()
        val notes = mutableListOf<String>()
        val before = mutableListOf<PageLine>()
        var part = Part.BEFORE
        var headed = false

        pages.forEach { page ->
            val placed = straightened(page).let(::whole)
            if (placed.isEmpty()) return@forEach
            val body = placed.map { it.height }.sorted()[placed.size / 2]
            val heading = if (title.isEmpty()) titleOf(placed, body) else emptyList()
            if (heading.isNotEmpty()) title = heading.joinToString(" ") { it.text }
            val rest = placed - heading.toSet()
            val top = placed.minOf { it.y }
            val bottom = placed.maxOf { it.y }
            val edges = rest.filter { line -> atTheEdge(line, rest, top, bottom, body) }.toSet()
            notes += edges.map { it.text }.filter { text -> text.any(Char::isLetter) }

            val items = blocksOf(rest - edges).let(::inReadingOrder).flatMap(::itemsOf)
            val under = heading.lastOrNull()
            val taken = mutableSetOf<Int>()
            items.forEachIndexed { index, item ->
                if (index in taken) return@forEachIndexed
                val text = item.text
                // "Préparation" over "20 min" is a time. It is not where the method starts.
                val below = items.getOrNull(index + 1)?.text
                if (below != null && TIME_LABEL.matches(text) && DURATION.matches(below)) {
                    val time = "${text.trimEnd(':', ' ')} : ${below.trimEnd('.', ' ')}"
                    if (factsIn(time) != null) facts += time else notes += time
                    taken += index + 1
                    return@forEachIndexed
                }
                val line = PageLine(text, item.unsure)
                val heading = PageLine(text.trimEnd(':', ' ', '.'), heading = true)
                // A line or two right under the title, before what says how many it is for. Not before
                // a numbered step, because this may be step 1 with its number unread.
                if (under != null && item.isUnder(under) && !item.numbered && factsIn(text) == null && !isAmount(text) && TextRecipeParser.partAndRest(text) == null &&
                    items.drop(index + 1).take(2).any { factsIn(it.text) != null || named(it.text) != null }
                ) {
                    notes += text
                    return@forEachIndexed
                }
                val named = named(text)
                // Inside the method, "Bake 20 minutes." is something to do.
                val said = factsIn(text)?.takeIf { !item.numbered && (part != Part.METHOD || SAYS_ITS_NAME.containsMatchIn(text)) }
                when {
                    named == TextRecipeParser.Named.INGREDIENTS -> {
                        part = Part.INGREDIENTS; headed = false
                        TextRecipeParser.ingredientsFor(text)?.let { facts += it }
                    }
                    named == TextRecipeParser.Named.METHOD -> { part = Part.METHOD; headed = true }
                    said != null -> facts += said
                    // "Préparation : 20 à 30 min + 1 h de repos". The times in it that can be read are, and
                    // the line is kept, because it says more than they do.
                    part != Part.METHOD && !item.numbered && text.any(Char::isDigit) && text.length < 90 && TIME_NAMED.find(text)?.range?.first == 0 -> {
                        facts += TIME_NAMED.findAll(text).map { "${it.groupValues[1]} : ${it.groupValues[2]} ${it.groupValues[3]}" }
                        notes += text
                    }
                    part != Part.METHOD && !item.numbered && TextRecipeParser.partAndRest(text) != null -> {
                        val (which, rest) = TextRecipeParser.partAndRest(text)!!
                        val about = factsIn(rest)
                        part = if (which == TextRecipeParser.Named.INGREDIENTS) Part.INGREDIENTS else Part.METHOD
                        headed = part == Part.METHOD
                        when {
                            about != null -> facts += about
                            part == Part.INGREDIENTS -> ingredients += PageLine(rest, item.unsure)
                            else -> steps += PageLine(rest, item.unsure)
                        }
                    }
                    // A number that belongs to nothing beside it may be an amount.
                    text.none(Char::isLetter) -> if (part == Part.INGREDIENTS && text.any { it.isDigit() || it in FRACTIONS }) notes += text
                    ASIDE.containsMatchIn(text) -> notes += text
                    item.numbered -> {
                        // Straight into a numbered step, so what came before it was one too.
                        if (part == Part.BEFORE && ingredients.isEmpty()) { steps += before; before.clear() }
                        part = Part.METHOD
                        steps += line
                    }
                    part != Part.METHOD && !isSentence(text) && TextRecipeParser.isRunOfIngredients(text) ||
                        part == Part.INGREDIENTS && text.length < 160 && !isSentence(text) && !isProse(text.substringBefore(',')) -> {
                        part = Part.INGREDIENTS
                        ingredients += if (headsAList(items, index)) heading else line
                    }
                    isAmount(text) && text.length < 120 && !(headed && isProse(text)) -> {
                        // Past the method, a lone amount is more likely a sentence cut in two.
                        if (part != Part.METHOD || !headed || items.near(index).count { isAmount(it.text) } >= 2) {
                            if (part != Part.METHOD || !headed) part = Part.INGREDIENTS
                            ingredients += line
                        } else steps += line
                    }
                    isProse(text) -> when (part) {
                        Part.BEFORE -> before += line
                        else -> { part = Part.METHOD; steps += line }
                    }
                    part == Part.BEFORE ->
                        if (items.getOrNull(index + 1)?.let { isAmount(it.text) } == true && text.none(Char::isDigit)) {
                            part = Part.INGREDIENTS
                            ingredients += heading
                        } else before += line
                    part == Part.INGREDIENTS ->
                        ingredients += if (headsAList(items, index)) heading else line
                    else -> steps += if (headsSteps(items, index)) heading else line
                }
            }
        }
        // What came first is an introduction when a method follows. Otherwise it is the method.
        if (steps.isEmpty()) steps += before else notes.addAll(0, before.map { it.text })
        if (title.isEmpty()) before.firstOrNull { it.text.length < 60 && it !in steps }?.let { title = it.text; notes.remove(it.text) }
        return PageText(title, facts, ingredients, steps, notes)
    }

    private enum class Part { BEFORE, INGREDIENTS, METHOD }

    // One line of print, with the page set straight.

    internal class Placed(
        val text: String,
        val left: Float,
        val right: Float,
        /** The middle of the line where it starts, and where it ends. */
        val y: Float,
        val yEnd: Float,
        val height: Float,
        val sure: Float,
        /** A step number of its own stands in the margin beside it. */
        val marked: Boolean = false,
    ) {
        fun yAt(x: Float): Float = if (right <= left) y else y + (yEnd - y) * ((x - left) / (right - left)).coerceIn(0f, 1f)
        fun copy(text: String = this.text, left: Float = this.left, right: Float = this.right, yEnd: Float = this.yEnd, sure: Float = this.sure, marked: Boolean = this.marked) =
            Placed(text, left, right, y, yEnd, height, sure, marked)
    }

    /**
     * Undoes the tilt of the page, and the lean of its left margin that comes from holding the
     * phone at an angle.
     */
    private fun straightened(page: PrintedPage): List<Placed> {
        val long = page.lines.filter { it.wide > it.tall * 4 }.ifEmpty { page.lines }
        if (long.isEmpty()) return emptyList()
        val slope = long.map { (it.corners[3] - it.corners[1]) / (it.corners[2] - it.corners[0]).coerceAtLeast(1f) }.sorted()[long.size / 2]
        val level = page.lines.map { line ->
            val c = line.corners
            fun up(x: Float, y: Float) = y - slope * x
            fun along(x: Float, y: Float) = x + slope * y
            val y0 = (c[1] + c[7]) / 2; val x0 = (c[0] + c[6]) / 2
            val y1 = (c[3] + c[5]) / 2; val x1 = (c[2] + c[4]) / 2
            val text = tidied(line.text)
            // "V litre de lait" was "½ litre de lait", however sure the reader was of its V.
            val sure = if (NOT_AN_AMOUNT.containsMatchIn(text)) min(line.sure, .5f) else line.sure
            Placed(text, along(x0, y0), along(x1, y1), up(x0, y0), up(x1, y1), line.tall, sure)
        }
        val leans = level.sortedBy { it.y }.let { lines ->
            lines.mapNotNull { a ->
                lines.filter { b -> b.y > a.y + a.height && abs(b.left - a.left) < a.height && b.y - a.y < 12 * a.height }
                    .maxByOrNull { it.y }?.let { b -> (b.left - a.left) / (b.y - a.y) }
            }
        }.sorted()
        val lean = if (leans.size < 4) 0f else leans[leans.size / 2]
        return level.map { Placed(it.text, it.left - lean * it.y, it.right - lean * it.y, it.y, it.yEnd, it.height, it.sure) }
    }

    private val PrintedLine.wide get() = max(abs(corners[2] - corners[0]), 1f)
    private val PrintedLine.tall get() = (abs(corners[7] - corners[1]) + abs(corners[5] - corners[3])) / 2

    /** Joins lines the reader saw as two, and turns numbers standing in the margin into marks. */
    private fun whole(lines: List<Placed>): List<Placed> {
        val left = lines.sortedBy { it.left }.toMutableList()
        val marks = left.filter { it.text.length <= 2 || STEP_NUMBER.matches(it.text) || AMOUNT_ALONE.matches(it.text) }
        val marked = mutableSetOf<Placed>()
        val pairs = marks.mapNotNull { mark ->
            left.filter {
                it !== mark && it !in marks && it.left > mark.left && it.left - mark.right < 8 * mark.height &&
                    abs(it.yAt(it.left) - mark.yEnd) < min(mark.height, it.height) * .7f && it.text.count(Char::isLetter) > 2
            }.minByOrNull { it.left }?.let { mark to it }
        }
        // Two numbers beside the same words are not both about them. The nearer one is.
        val nearest = pairs.groupBy { it.second }.map { (_, all) -> all.maxBy { it.first.right } }
        nearest.forEach { (mark, beside) ->
            val near = beside.left - mark.right < 2.5f * mark.height
            val alike = nearest.filter { it.first !== mark && abs(it.first.left - mark.left) < 2 * mark.height }
            val words = beside.text
            val opens = words.first().isUpperCase()
            // Steps count up one at a time, and are sentences. Amounts can count up too, by chance.
            val run = runWith(mark, (alike + (mark to beside)).sortedBy { it.first.y })
            val step = STEP_NUMBER.matches(mark.text) && !AMOUNT_ALONE_WITH_UNIT.matches(mark.text) && (
                mark.text.last() in ".)" || opens && looksLikeAStep(words) ||
                    run.size > 1 && run.count { it.second.text.first().isUpperCase() } * 2 > run.size && run.any { looksLikeAStep(it.second.text) }
            )
            // What reads as a letter or two beside a sentence is a number in a fancy typeface.
            val fancy = !AMOUNT_ALONE.matches(mark.text) && mark.sure < SURE && opens && words.length > 8
            if (near && (step || fancy)) {
                left.remove(mark)
                marked += beside
            } else if (AMOUNT_ALONE.matches(mark.text) && (!opens || near || alike.isNotEmpty())) {
                // Amounts printed in a column of their own, beside what they are of.
                left.remove(mark)
                left[left.indexOf(beside)] = beside.copy(text = "${mark.text} ${beside.text}", left = mark.left, sure = min(mark.sure, beside.sure))
            }
        }
        left.sortBy { it.left }
        val out = mutableListOf<Placed>()
        while (left.isNotEmpty()) {
            var line = left.removeAt(0)
            val number = line in marked
            while (true) {
                val next = left.firstOrNull {
                    it !in marked && abs(it.y - line.yEnd) < min(it.height, line.height) * .4f &&
                        it.left - line.right in -line.height..line.height * .8f && it.height / line.height in .7f..1.4f
                } ?: break
                left.remove(next)
                line = line.copy(text = "${line.text} ${next.text}", right = next.right, yEnd = next.yEnd, sure = min(line.sure, next.sure))
            }
            // Specks and shadows come out as a character or two that nobody would swear to.
            if (line.sure < .6f && line.text.length < 4) continue
            out += if (number) line.copy(marked = true) else line
        }
        return out.sortedBy { it.y }
    }

    /** The numbers above and below [mark] that count up to it and on from it, one at a time. */
    private fun runWith(mark: Placed, column: List<Pair<Placed, Placed>>): List<Pair<Placed, Placed>> {
        fun number(i: Int) = column[i].first.text.trimEnd('.', ')').toIntOrNull()
        val at = column.indexOfFirst { it.first === mark }
        var from = at
        while (from > 0 && number(from) != null && number(from - 1) == number(from)!! - 1) from--
        var to = at
        while (to < column.lastIndex && number(to) != null && number(to + 1) == number(to)!! + 1) to++
        return column.subList(from, to + 1)
    }

    private fun looksLikeAStep(words: String) = words.length >= 25 || words.last() in ".!?"

    // What stands apart from the recipe.

    /** The largest print on the page, over as many lines as it takes. */
    private fun titleOf(lines: List<Placed>, body: Float): List<Placed> {
        val large = lines.filter {
            it.height > body * 1.2f && it.text.count(Char::isLetter) >= 3 && named(it.text) == null &&
                !TextRecipeParser.startsWithAmount(it.text)
        }
        val largest = large.maxOfOrNull { it.height } ?: return emptyList()
        val first = large.filter { it.height > largest * .85f }.minBy { it.y }
        val title = mutableListOf(first)
        large.sortedBy { it.y }.forEach {
            val last = title.last()
            if (it !== first && it.y > last.y && it.y - last.y < 1.6f * last.height && it.height > first.height * .75f && overlap(it, last) > 0) title += it
        }
        return title
    }

    /** Page numbers and the chapter's name, alone at the top or the bottom of the page. */
    private fun atTheEdge(line: Placed, all: List<Placed>, top: Float, bottom: Float, body: Float): Boolean {
        val high = bottom - top
        if (high < body * 12 || line.text.length > 40 || factsIn(line.text) != null) return false
        val outside = line.y < top + body || line.y > bottom - body
        if (!outside || named(line.text) != null) return false
        val nearest = all.filter { it !== line && abs(it.y - line.y) > body * .7f }.minOfOrNull { abs(it.y - line.y) } ?: return false
        if (line.text.none(Char::isLetter)) return nearest > body
        // "Servez aussitôt." is the last step. A chapter's name is in capitals or in another size of print.
        if (line.marked || NUMBERED.containsMatchIn(line.text) || line.text.last() in ".!?") return false
        if (line.text.any(Char::isLowerCase) && line.height / body in .87f..1.15f) return false
        val beside = all.any { it !== line && abs(it.y - line.y) < body * .7f && it.text.any(Char::isLetter) }
        return nearest > body * 2.2f && !beside && !TextRecipeParser.startsWithAmount(line.text)
    }

    // The order things are read in.

    private fun overlap(a: Placed, b: Placed): Float = min(a.right, b.right) - max(a.left, b.left)

    internal class Block(val lines: List<Placed>) {
        val left = lines.minOf { it.left }
        val right = lines.maxOf { it.right }
        val top = lines.minOf { min(it.y, it.yEnd) - it.height / 2 }
        val bottom = lines.maxOf { max(it.y, it.yEnd) + it.height / 2 }
        val height = lines.map { it.height }.sorted()[lines.size / 2]
    }

    /** Lines under one another, with the same size of print and no wide gap between them. */
    private fun blocksOf(lines: List<Placed>): List<Block> {
        val chains = mutableListOf<MutableList<Placed>>()
        lines.sortedBy { it.y }.forEach { line ->
            val chain = chains.filter { chain ->
                val last = chain.last()
                val gap = line.yAt(line.left) - last.yAt(line.left)
                gap > line.height * .3f && gap < line.height * 2.2f && line.height / last.height in .72f..1.4f &&
                    overlap(line, last) > min(line.right - line.left, last.right - last.left) * .3f &&
                    // A line across the whole page does not belong to the column under it.
                    (abs(line.left - last.left) < line.height * 2.5f || overlap(line, last) > (last.right - last.left) * .8f)
            }.minByOrNull { abs(it.last().left - line.left) + (line.y - it.last().y) }
            if (chain != null) chain += line else chains += mutableListOf(line)
        }
        return chains.map(::Block)
    }

    /**
     * Columns from left to right where there are columns, and from the top down where there are
     * not. Whatever runs over several columns is above or below them, and splits the page there.
     */
    private fun inReadingOrder(blocks: List<Block>): List<Block> {
        if (blocks.size < 2) return blocks
        val across = blocks.sortedBy { it.left }
        for (i in 1 until across.size) {
            val (one, two) = across.take(i) to across.drop(i)
            val gutter = two.minOf { it.left } - one.maxOf { it.right }
            // Two things side by side only make columns when they are beside one another.
            val beside = min(one.maxOf { it.bottom }, two.maxOf { it.bottom }) - max(one.minOf { it.top }, two.minOf { it.top })
            if (gutter > -across[i].height * .3f && beside > 0) return inReadingOrder(one) + inReadingOrder(two)
        }
        val down = blocks.sortedBy { it.top }
        for (i in 1 until down.size) {
            val (one, two) = down.take(i) to down.drop(i)
            if (two.minOf { it.top } > one.maxOf { it.bottom } - down[i].height * .5f) return inReadingOrder(one) + inReadingOrder(two)
        }
        return down
    }

    // Lines that are one line.

    internal class Item(val text: String, val numbered: Boolean, val first: Placed, val unsure: Boolean) {
        fun isUnder(title: Placed) = first.y > title.y && first.y - title.y < 3.5f * title.height && overlap(first, title) > 0
    }

    /** How far apart two lines are, in heights of the block's print. */
    private fun Block.spread(a: Placed, b: Placed) = (b.yAt(b.left) - a.yAt(b.left)) / height

    /**
     * The distance past which two lines are not the same paragraph.
     *
     * Where a column has two spacings, one inside paragraphs and one between them, the widest
     * jump from one distance to the next falls between the two.
     */
    private fun breakIn(spreads: List<Float>): Float {
        val tight = spreads.getOrNull(spreads.size / 6) ?: return Float.MAX_VALUE
        val near = spreads.filter { it >= tight && it < tight * 1.6f }
        val jump = near.zipWithNext().maxByOrNull { (a, b) -> b / a }
        return if (jump != null && jump.second / jump.first > 1.06f) (jump.first + jump.second) / 2 else tight * 1.22f
    }

    private fun itemsOf(block: Block): List<Item> {
        val lines = block.lines
        val apart = breakIn(lines.zipWithNext { a, b -> block.spread(a, b) }.sorted())

        val items = mutableListOf<Item>()
        var text = ""
        var numbered = false
        var first = lines.first()
        var unsure = false
        lines.forEachIndexed { index, line ->
            val last = lines.getOrNull(index - 1)
            if (last != null && goesOn(text, last, line, block, block.spread(last, line) > apart)) {
                text = joined(text, line.text)
                unsure = unsure || line.sure < SURE
            } else {
                if (text.isNotEmpty()) items += Item(text, numbered, first, unsure)
                unsure = line.sure < SURE
                first = line
                text = line.text
                numbered = line.marked || NUMBERED.containsMatchIn(line.text)
            }
        }
        if (text.isNotEmpty()) items += Item(text, numbered, first, unsure)
        return items
    }

    private fun goesOn(text: String, last: Placed, line: Placed, block: Block, apart: Boolean): Boolean {
        val next = line.text
        if (line.marked || NUMBERED.containsMatchIn(next) || BULLET.containsMatchIn(next)) return false
        if (named(next) != null || named(text) != null) return false
        // Only just opened, because a bracket the reader missed the end of would swallow the list.
        val open = last.text.lastIndexOf('(') > last.text.lastIndexOf(')') && (next.first().isLowerCase() || ')' in next)
        val hanging = open || text.last() in ",-/&+" || HANGING.containsMatchIn(text)
        // Would the next word have gone on the end of the last line? Then somebody chose to break it.
        val word = next.substringBefore(' ').length + 1
        val letter = (last.right - last.left) / last.text.length.coerceAtLeast(1)
        val width = block.right - block.left
        val room = block.right - last.right > word * letter * 1.15f + width * .02f
        val small = next.first().isLowerCase()

        val ended = text.last() in ".!?:"
        if (factsIn(text) != null) return false
        // "divide it into" over "8 portions." is a sentence. "Un gratin d'été" over "Pour 4 personnes" is not.
        if (factsIn(next) != null) return !apart && !ended && !SAYS_ITS_NAME.containsMatchIn(next) && (hanging || small || next.last() == '.')
        // In a list, "Sel et poivre du moulin" says no amount, and what follows it is another ingredient.
        val amounts = block.lines.count { isAmount(it.text) && !TIME_OR_HEAT.containsMatchIn(it.text) }
        val inList = amounts >= 1 && amounts * 3 >= block.lines.size
        // However long the line is. "Flaky sea salt and freshly ground black pepper, to taste" is ten words.
        val starts = isAmount(next) && !TIME_OR_HEAT.containsMatchIn(next)
        if (amounts >= 2 && amounts * 2 >= block.lines.size && !hanging && !(ended && text.last() != ':') && (starts || next.first().isUpperCase())) return false
        if (inList && !isAmount(text) && !hanging && !isProse(text) && (isAmount(next) && !TIME_OR_HEAT.containsMatchIn(next) || next.first().isUpperCase())) return false

        // "Pour la pâte" over "250 g de farine".
        if (isAmount(next) && (DIVIDES.containsMatchIn(text) && !isProse(text) || text.none(Char::isLowerCase))) return false
        if (isAmount(text) && !isProse(text)) {
            if (isAmount(next) && (!next.first().isLetter() || room)) return open && !apart
            if (apart && !hanging) return false
            // In a list that spaces its lines out, one that is not spaced out goes with the last.
            val spaced = block.lines.zipWithNext { a, b -> block.spread(a, b) }.let { all -> all.count { it > block.spread(last, line) * 1.06f } > all.size / 3 }
            return if (small) !room || hanging || spaced || GOES_ON.containsMatchIn(next) else hanging && !room
        }
        if (apart) return small && !ended
        if (!ended) return small || !room || hanging || isProse(text)
        // A full stop well short of the margin ends a paragraph, and so does an indent after one.
        return !(room && block.right - last.right > width * .12f) && line.left - block.left < line.height * .8f
    }

    /** Puts back a word the column cut in two, and leaves "faites-les" its hyphen. */
    private fun joined(text: String, next: String): String {
        if (!text.endsWith('-') || !next.first().isLetter()) return "$text $next"
        val first = next.takeWhile { it.isLetter() }.lowercase()
        val before = text.dropLast(1).takeLastWhile { it.isLetter() }.lowercase()
        return if (first in AFTER_HYPHEN || before in BEFORE_HYPHEN) text + next else text.dropLast(1) + next
    }

    /** What the reader confuses, put right where only one of the two makes sense. */
    internal fun tidied(text: String): String = text
        .replace(ONE_FIRST) { "1" }
        .replace(ONE_INSIDE) { "1" }
        .replace(ZERO_INSIDE) { "0" }
        .replace(LITRE) { "${it.groupValues[1]} l" }
        .replace(SENTENCES) { "${it.value} " }
        .replace(SIGN_FIRST, "• ")

    // What a line is.

    private fun isProse(text: String): Boolean {
        val words = text.split(' ').size
        return words > 14 || (words >= 4 && text.last() in ".!?") || NUMBERED.containsMatchIn(text) || named(text) == null && words > 9 && !TextRecipeParser.startsWithAmount(text)
    }

    /** Starts with an amount. "Un plat du soir, simple et parfumé." starts with a word that could be one. */
    private fun isAmount(text: String): Boolean =
        TextRecipeParser.startsWithAmount(text) && (!text.first().isLetter() || !isProse(text))

    /** Ends like one. A long ingredient has as many words as a short step, and no full stop. */
    private fun isSentence(text: String): Boolean =
        NUMBERED.containsMatchIn(text) || text.last() in ".!?" && isProse(text) && !TextRecipeParser.isRunOfIngredients(text)

    private fun List<Item>.near(index: Int): List<Item> = subList(max(0, index - 1), min(size, index + 2))

    /** "Pour la pâte" over a list, whether or not it was printed with a colon. */
    private fun headsAList(items: List<Item>, index: Int): Boolean {
        val text = items[index].text
        if (text.length > 45 || text.any(Char::isDigit) || ',' in text) return false
        if (text.endsWith(':') || DIVIDES.containsMatchIn(text)) return true
        val next = items.getOrNull(index + 1) ?: return false
        return isAmount(next.text) && text.filter(Char::isLetter).let { it.length > 3 && it.all(Char::isUpperCase) }
    }

    private fun headsSteps(items: List<Item>, index: Int): Boolean {
        val text = items[index].text
        val next = items.getOrNull(index + 1) ?: return false
        return text.length < 45 && text.last() !in ".!?," && text.first().isUpperCase() && text.none(Char::isDigit) && isProse(next.text)
    }

    /** "Ingrédients", and "Ingrédients pour 4 personnes" too. */
    private fun named(text: String): TextRecipeParser.Named? = TextRecipeParser.partNamed(text)
        ?: TextRecipeParser.Named.INGREDIENTS.takeIf { TextRecipeParser.ingredientsFor(text) != null }

    /** "8 parts — Préparation : 40 min" is one line for two things. Null when any of it is something else. */
    internal fun factsIn(text: String): List<String>? {
        if (TextRecipeParser.isFact(text.trim(' ', '.', ','))) return listOf(text.trim(' ', '.', ','))
        val parts = text.split(BETWEEN_FACTS).map { it.trim(' ', '.', ',') }.filter { it.isNotEmpty() }
        return parts.takeIf { it.isNotEmpty() && it.all(TextRecipeParser::isFact) }
    }

    /** Below this, what was read is worth a look. */
    private const val SURE = .9f

    /** "I kg" and "l oignon". Not "I like to serve this", which is why the word after is looked at. */
    private val ONE_FIRST = Regex("""^[Il|](?=\s*[½¼¾⅓⅔⅛]|\s(?:kg|g|cl|dl|ml|l|tsp|tbsp|cup|cups|oz|lb|litres?|cuill\S*|c\.|gousses?|botte|bouquet|pinc[ée]e|sachet|œufs?|oignon|citron|large|small|medium|clove|egg|onion|lemon|bunch|pinch|tin|can(?=\s+(?:of|\(|\d|chopped|crushed|whole|tomato|coconut|chickpea|black|white|red|kidney|butter))|sprig|red|unwaxed|ripe|petite?|gros(?:se)?|belle?|beau|verre|branche|feuille|tranche|boîte|pot|échalote|carotte|poireau|tomate|heure|h|min|hour|minute)\b)""", RegexOption.IGNORE_CASE)
    private val ONE_INSIDE = Regex("""(?<=\s)[Il|](?=\s(?:heure|h|min|hour|minute)\b)|\b[Il|](?=\d)|(?<=\d)[Il|](?=\d)""")
    private val ZERO_INSIDE = Regex("""(?<=\d)[oO](?=\d|\s?(?:g|kg|ml|cl|min|°)\b)""")
    private val LITRE = Regex("""(\d) [1Il|i](?= (?:de |d['’]|of ))""")
    private val SENTENCES = Regex("""(?<=\p{Ll}[.!?;])(?=\p{Lu}\p{Ll})""")
    /** A round bullet comes out as whatever small sign it looks most like. */
    private val SIGN_FIRST = Regex("""^[#*¤°»«■□▪▫●○◦+>·.]\s*(?=[\p{L}\d¼½¾⅓⅔])""")

    private val BETWEEN_FACTS = Regex("""[|·•●■♦—–/]|\s-\s|\s{2,}|\s*,\s*(?=\D)|(?<!temps de)(?<!temps)\s(?=(?:pr[ée]p|cuisson|cook|repos|temps|bak|total|pour \d|serves|makes))""", RegexOption.IGNORE_CASE)
    /** A fact that says which one it is, as printed beside a recipe rather than written in a step. */
    private val SAYS_ITS_NAME = Regex("""^(?:(?:pour|serves|servings|makes|yields?|temps|pr[ée]p\w*|cuisson|total)(?=\W|$)|cook(?:ing)?(?: time)?\s*:|bake\s*:)""", RegexOption.IGNORE_CASE)
    private val TIME_LABEL = Regex("""(?:temps de |temps )?(?:pr[ée]paration|pr[ée]p|cuisson|repos|attente|prep(?: time)?|cook(?:ing)?(?: time)?|total(?: time)?|rest(?:ing)?(?: time)?)\s*:?""", RegexOption.IGNORE_CASE)
    private val DURATION = Regex("""\d+\s*(?:h|heures?|hours?|hrs?|min|mins|minutes?|mn)(?:\s*\d{1,2}(?:\s*(?:min|mn|minutes?))?)?\.?""", RegexOption.IGNORE_CASE)
    private val TIME_NAMED = Regex("""((?:temps de )?(?:pr[ée]paration|pr[ée]p|cuisson|cook(?:ing)?(?: time)?|total)(?: time)?)\s*:?\s*(\d+)(?:\s*(?:[-–à]|to)\s*\d+)?\s*(h(?:eures?|ours?)?(?:\s*\d{1,2}(?!\d))?|min(?:ute)?s?|mn)\b""", RegexOption.IGNORE_CASE)
    private val TIME_OR_HEAT = Regex("""^\d+(?:\s*(?:[-–à]|to)\s*\d+)?\s*(?:°|degr|h\b|heures?|hours?|min|mn\b|secondes?|seconds?|fois\b|times\b)""", RegexOption.IGNORE_CASE)
    private val NOT_AN_AMOUNT = Regex("""^(?!un |an |a )[^\d\s$FRACTIONS]{1,2}\s(?:litres?|kg|g|cl|dl|ml|tsp|tbsp|cups?|oz|lb|cuill\S*|c\.)(?=\s|$)""", RegexOption.IGNORE_CASE)
    private const val FRACTIONS = "½¼¾⅓⅔⅛⅜⅝⅞"
    /** "3", "½", "1,5" or "250 g", with what it is of printed further along. */
    private val AMOUNT_ALONE = Regex("""(?:\d{1,4}(?:[.,/]\d{1,2})?\s?[$FRACTIONS]?|[$FRACTIONS])\s?(?:g|kg|mg|ml|cl|dl|l|oz|lb|tsp|tbsp|cups?|c\. à [sc]\.?)?""", RegexOption.IGNORE_CASE)
    private val AMOUNT_ALONE_WITH_UNIT = Regex(""".*[\p{L}$FRACTIONS].*""")
    private val STEP_NUMBER = Regex("""\d{1,2}[.)]?""")
    private val NUMBERED = Regex("""^\s*(?:\d{1,2}\s*[.)]\s*(?=\p{L})|(?:step|[ée]tape)\s*\d)""", RegexOption.IGNORE_CASE)
    private val BULLET = Regex("""^\s*[•●▪■◦*–-]\s*\S""")
    private val ASIDE = Regex("""^(?:astuces?|conseils?|variantes?|note|notes|bon à savoir|le \+|tips?|cook'?s? (?:tip|note)s?|variations?|to store|conservation|pour varier|chef'?s tip)\b\s*(?:[:.–-]|du chef|$)""", RegexOption.IGNORE_CASE)
    private val HANGING = Regex("""\s(?:de|d'|d’|du|des|et|ou|à|au|aux|la|le|les|en|avec|pour|sans|of|and|or|with|for|the|a|to|in|plus)$""", RegexOption.IGNORE_CASE)
    /** How the second half of an ingredient starts, whatever room there was on the first line. */
    private val GOES_ON = Regex("""^(?:de |d['’]|du |des |à |au |aux |et |ou |en |of |and |or |finely|roughly|thinly|freshly|cut |plus |\()""")
    private val DIVIDES = Regex("""^(?:pour (?:l[ae]s? |l['’]|servir|décorer|garnir)|for the |for |to (?:serve|finish|garnish)|garniture$|topping)""", RegexOption.IGNORE_CASE)
    private val AFTER_HYPHEN = setOf("le", "la", "les", "en", "y", "lui", "leur", "vous", "nous", "moi", "toi", "ci", "là", "dessus", "dessous", "même", "être", "il", "elle", "on", "in", "up", "to", "fry", "based", "free", "sized")
    private val BEFORE_HYPHEN = setOf("self", "well", "semi", "non", "half", "demi", "all", "stir", "deep", "pan", "extra", "free", "bite")
}
