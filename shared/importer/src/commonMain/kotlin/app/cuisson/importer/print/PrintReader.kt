package app.cuisson.importer.print

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** For each step along a line, how likely each class is there. */
class Scores(val steps: Int, val classes: Int, val values: FloatArray) {
    fun best(step: Int): Int {
        var at = 0
        for (c in 1 until classes) if (values[step * classes + c] > values[step * classes + at]) at = c
        return at
    }
    operator fun get(step: Int, c: Int): Float = values[step * classes + c]
}

/**
 * Runs the three models the app ships with. The one part of reading a page that differs between
 * Android and iOS. Nothing in it reaches a network: the models are files in the app.
 */
interface PrintModels {
    /** Where there is print. [planes] holds blue, green then red. One number per pixel comes back. */
    fun ink(planes: FloatArray, width: Int, height: Int): FloatArray

    /** What a line [LINE_HEIGHT] pixels high says, one step per eight pixels. */
    fun letters(planes: FloatArray, width: Int): Scores

    /** Where a line has a fraction such as ½ printed as one sign, one step per four pixels. */
    fun fractions(grey: FloatArray, width: Int): Scores

    companion object { const val LINE_HEIGHT = 48 }
}

/** A line as read, with its corners on the photograph from top left round to bottom left. */
class PrintedLine(val text: String, val corners: FloatArray, val sure: Float)

/** Everything read off one photograph, before anybody has made sense of the order. */
class PrintedPage(
    val lines: List<PrintedLine>,
    /** Lines that are there and could not be made out at all. */
    val unread: Int = 0,
) {
    /** So poor a photo that whole lines may be missing, which no mark beside a line can say. */
    val poor: Boolean
        get() = unread > 0 || lines.isNotEmpty() &&
            lines.sumOf { it.sure.toDouble() * it.text.length } / lines.sumOf { it.text.length } < POOR

    /** Of 48 practice photos, those that read well were all above .97 and the bad ones below this. */
    private companion object { const val POOR = .95 }
}

/**
 * Reads the print on a photographed page.
 *
 * Fractions get a model of their own. The letters model has seen few of them, and reads a printed
 * ¼ as 14, which is a wrong amount that looks like a right one. So they are found first, and the
 * line is read in the pieces between them.
 */
class PrintReader(private val models: PrintModels, letters: String) {

    /** The first class means nothing is there and the last is a space, neither of them in the file. */
    private val letters: List<String> = letters.split('\n')

    fun read(photo: PagePicture): PrintedPage {
        var picture = photo.darkOnLight()
        var found = lines(picture)
        // Text running down the page means the phone was held the other way.
        val sideways = found.sumOf { if (it.steep) it.length.toDouble() else 0.0 }
        if (sideways > found.sumOf { it.length.toDouble() } / 2) {
            picture = picture.turned(3)
            found = lines(picture)
        }
        // Nothing in the shape of a line says which way up it is. Reading it does.
        val some = found.sortedByDescending { it.length }.take(6)
        if (some.isNotEmpty() && sureness(picture, some) < 0.8f) {
            val over = picture.turned(2)
            val other = lines(over)
            if (sureness(over, other.sortedByDescending { it.length }.take(6)) > sureness(picture, some)) {
                picture = over
                found = other
            }
        }
        val read = found.map { it to read(picture, it) }
        return PrintedPage(
            lines = read.mapNotNull { it.second },
            unread = read.count { (line, said) -> line.length > line.half * 8 && said == null },
        )
    }

    private fun sureness(picture: PagePicture, lines: List<InkLine>): Float =
        lines.mapNotNull { read(picture, it)?.sure }.takeIf { it.isNotEmpty() }?.average()?.toFloat() ?: 0f

    private fun lines(picture: PagePicture): List<InkLine> {
        val k = min(1.0, LONG_SIDE.toDouble() / max(picture.width, picture.height))
        val w = max(1, (picture.width * k / 32).roundToInt()) * 32
        val h = max(1, (picture.height * k / 32).roundToInt()) * 32
        val small = picture.shrunkTo(w, h)
        val planes = FloatArray(3 * w * h)
        for (c in 0..2) for (i in small.pixels.indices) {
            planes[c * w * h + i] = ((small.pixels[i] shr (c * 8) and 255) / 255f - MEAN[c]) / SPREAD[c]
        }
        val map = models.ink(planes, w, h)
        return InkLines.find(map, w, h).map { it.scaled(picture.width.toFloat() / w, picture.height.toFloat() / h) }
    }

    private fun read(picture: PagePicture, line: InkLine): PrintedLine? {
        val strip = Strip.of(picture, line) ?: return null
        val pieces = mutableListOf<Read>()
        var from = 0
        for (fraction in fractionsIn(strip)) {
            letters(strip, from, fraction.from)?.let { pieces += it }
            pieces += Read(fraction.sign, fraction.sure)
            from = fraction.to
        }
        letters(strip, from, strip.width)?.let { pieces += it }
        val text = tidy(joined(pieces.map { it.text }))
        if (text.isEmpty()) return null
        val weight = pieces.sumOf { it.text.length }
        val average = (pieces.sumOf { it.sure.toDouble() * it.text.length } / weight).toFloat()
        return PrintedLine(text, line.corners(), min(average, pieces.minOf { it.sure } + .2f))
    }

    private class Read(val text: String, val sure: Float)

    private fun letters(strip: Strip, from: Int, to: Int): Read? {
        val piece = strip.piece(from, to) ?: return null
        val scores = models.letters(piece.planes(), piece.width)
        val text = StringBuilder()
        var last = 0
        var sum = 0f
        var count = 0
        var digit = 1f
        for (step in 0 until scores.steps) {
            val c = scores.best(step)
            if (c != 0 && c != last) {
                val letter = letters.getOrElse(c - 1) { " " }
                text.append(letter)
                sum += scores[step, c]
                count++
                if (letter[0].isDigit()) digit = min(digit, scores[step, c])
            }
            last = c
        }
        // One bad letter is a typo. One bad digit is a different recipe.
        return if (text.isBlank()) null else Read(text.toString().trim(), min(sum / count, digit + .2f))
    }

    private class Found(val from: Int, val to: Int, val sign: String, val sure: Float)

    private fun fractionsIn(strip: Strip): List<Found> {
        val scores = models.fractions(strip.grey(), strip.width)
        val found = mutableListOf<Found>()
        var step = 0
        while (step < scores.steps) {
            if (scores.best(step) == 0) { step++; continue }
            val from = step
            while (step < scores.steps && scores.best(step) != 0) step++
            if (step - from < 3) continue
            // The edges of one can look like another, so the whole width votes.
            val votes = FloatArray(scores.classes) { c -> (from until step).fold(0f) { sum, s -> sum + scores[s, c] } / (step - from) }
            val best = (1 until scores.classes).maxBy { votes[it] }
            if (votes[best] < 0.5f || !strip.standsAlone(from * 4, min(strip.width, step * 4))) continue
            found += Found(from * 4, min(strip.width, step * 4), FRACTIONS[best - 1].toString(), votes[best])
        }
        return found
    }

    private companion object {
        const val LONG_SIDE = 1600
        /** Blue, green, red, as the model was trained. */
        val MEAN = floatArrayOf(.485f, .456f, .406f)
        val SPREAD = floatArrayOf(.229f, .224f, .225f)
        const val FRACTIONS = "¼½¾⅓⅔⅛⅜⅝⅞"

        fun joined(pieces: List<String>): String = pieces.fold("") { text, piece ->
            val sign = piece.length == 1 && piece[0] in FRACTIONS
            val tight = text.isEmpty() || (sign && text.last().let { it.isDigit() || it in "-–(" }) ||
                (text.last() in FRACTIONS && piece[0] in "-–),.")
            if (tight) text + piece else "$text $piece"
        }

        /** "11/2" is one and a half with its space lost. Nobody writes eleven halves. */
        val LOST_SPACE = Regex("""(?<![\d/.,])(\d{1,2})([1-7])/([2348])(?![\d/])""")

        fun tidy(text: String): String = LOST_SPACE.replace(text.trim()) { m ->
            val (whole, top, bottom) = m.destructured
            if (top.toInt() < bottom.toInt()) "$whole $top/$bottom" else m.value
        }.replace(Regex("\\s+"), " ").replace(OE) { if (it.value[0].isUpperCase()) "Œu" else "œu" }

        /** Two letters nobody can tell apart in some typefaces, and only one of them is French. */
        val OE = Regex("[æÆœŒ]e?u")
    }
}

private val InkLine.length: Float get() = (1 until x.size).fold(0f) { sum, i -> sum + hypot(x[i] - x[i - 1], y[i] - y[i - 1]) }

private val InkLine.steep: Boolean
    get() = length > half * 6 && abs(atan2((y.last() - y[0]).toDouble(), (x.last() - x[0]).toDouble())).let { it > PI / 4 && it < 3 * PI / 4 }

private fun InkLine.corners(): FloatArray {
    fun side(i: Int, a: Int, b: Int): Pair<Float, Float> {
        val dx = x[b] - x[a]
        val dy = y[b] - y[a]
        val d = hypot(dx, dy).coerceAtLeast(1e-3f)
        return -dy / d * half to dx / d * half
    }
    val e = x.lastIndex
    val (ax, ay) = side(0, 0, 1)
    val (bx, by) = side(e, e - 1, e)
    return floatArrayOf(x[0] - ax, y[0] - ay, x[e] - bx, y[e] - by, x[e] + bx, y[e] + by, x[0] + ax, y[0] + ay)
}

/** One line cut out of the photograph and laid flat, every line the same height. */
private class Strip(val width: Int, val pixels: IntArray) {

    fun planes(): FloatArray = FloatArray(3 * pixels.size) { i ->
        ((pixels[i % pixels.size] shr (i / pixels.size * 8) and 255) / 255f - .5f) / .5f
    }

    fun grey(): FloatArray = FloatArray(pixels.size) { i ->
        val p = pixels[i]
        ((p shr 16 and 255) * .299f + (p shr 8 and 255) * .587f + (p and 255) * .114f) / 255f
    }

    /**
     * Whether what is between [from] and [to] has a gap on both sides, or a number before it. Half
     * of a capital N can look like a fraction, and only in the middle of a word.
     */
    fun standsAlone(from: Int, to: Int): Boolean {
        val columns = ink
        fun gap(range: IntProgression): Int = range.takeWhile { it in 0 until width && !columns[it] }.size
        // The edges are found to within a few pixels, so start inside and look outwards.
        var a = (from + 3).coerceAtMost(width - 1)
        while (a > from - 6 && a > 0 && columns[a]) a--
        var b = (to - 4).coerceAtLeast(0)
        while (b < to + 6 && b < width - 1 && columns[b]) b++
        val right = gap(b..width) >= 4 || b >= width - 2
        val left = gap(a downTo 0) >= 4 || a <= 2
        return right && (left || wideBefore(a))
    }

    /** A digit stands right against its fraction and is narrow. Anything wider is a word. */
    private fun wideBefore(at: Int): Boolean {
        var x = at
        while (x > 0 && !ink[x]) x--
        var narrow = 0
        while (x > 0 && narrow <= 64) {
            if (!ink[x]) { var blank = x; while (blank > 0 && !ink[blank]) blank--; if (x - blank >= 7) break; x = blank } else { x--; narrow++ }
        }
        return narrow <= 64
    }

    /** Which columns have print in them. */
    private val ink: BooleanArray by lazy {
        val grey = grey()
        val sorted = grey.sortedArray()
        val paper = sorted[sorted.size / 2]
        val far = if (paper - sorted[sorted.size / 50] > sorted[sorted.size - 1 - sorted.size / 50] - paper) sorted[sorted.size / 50] else sorted[sorted.size - 1 - sorted.size / 50]
        BooleanArray(width) { x -> (4 until HIGH - 4).count { y -> kotlin.math.abs(grey[y * width + x] - paper) > kotlin.math.abs(far - paper) * .5f } >= 2 }
    }

    /** Part of it, with paper added where it is too short to be read alone. Null when there is nothing on it. */
    fun piece(from: Int, to: Int): Strip? {
        if (from == 0 && to == width) return this
        if (to - from < 6) return null
        val grey = grey()
        var dark = 1f
        var light = 0f
        for (y in 6 until HIGH - 6) for (x in from until to) { dark = min(dark, grey[y * width + x]); light = max(light, grey[y * width + x]) }
        // The whole line says how dark ink is here.
        if (light - dark < (grey.max() - grey.min()) * .35f) return null
        val wide = max(48, (to - from + 7) / 8 * 8 + 8)
        val out = IntArray(wide * HIGH)
        for (y in 0 until HIGH) for (x in 0 until wide) {
            out[y * wide + x] = pixels[y * width + (from + x).coerceAtMost(to - 1)]
        }
        // The column repeated to fill it may hold ink, so what was added takes the colour of paper.
        val paper = pixels.sortedBy { it shr 8 and 255 }[pixels.size / 2]
        for (y in 0 until HIGH) for (x in to - from until wide) out[y * wide + x] = paper
        return Strip(wide, out)
    }

    companion object {
        const val HIGH = PrintModels.LINE_HEIGHT

        fun of(photo: PagePicture, line: InkLine): Strip? {
            val length = line.length
            if (line.half < 2f || length < 4f) return null
            val width = (ceil(HIGH * length / (2 * line.half) / 8) * 8).toInt().coerceIn(48, 3200)
            val out = IntArray(width * HIGH)
            val x = line.x
            val y = line.y
            val n = x.size
            val along = FloatArray(n)
            for (i in 1 until n) along[i] = along[i - 1] + hypot(x[i] - x[i - 1], y[i] - y[i - 1])
            // Straight across the line at each point, and turning evenly between points.
            val nx = FloatArray(n)
            val ny = FloatArray(n)
            for (i in 0 until n) {
                val a = max(0, i - 1)
                val b = min(n - 1, i + 1)
                val d = hypot(x[b] - x[a], y[b] - y[a]).coerceAtLeast(1e-3f)
                nx[i] = -(y[b] - y[a]) / d * line.half
                ny[i] = (x[b] - x[a]) / d * line.half
            }
            // Print larger than the strip is averaged, or it would lose strokes on the way down.
            val fine = (2 * line.half / HIGH).roundToInt().coerceIn(1, 4)
            var part = 0
            for (column in 0 until width) {
                val sums = IntArray(HIGH * 3)
                for (sub in 0 until fine) {
                    val at = (column + (sub + .5f) / fine) / width * length
                    while (part < n - 2 && at > along[part + 1]) part++
                    while (part > 0 && at < along[part]) part--
                    val t = (at - along[part]) / (along[part + 1] - along[part]).coerceAtLeast(1e-3f)
                    fun mix(v: FloatArray) = v[part] + (v[part + 1] - v[part]) * t
                    val cx = mix(x); val cy = mix(y); val ox = mix(nx); val oy = mix(ny)
                    for (row in 0 until HIGH) for (down in 0 until fine) {
                        val v = (row + (down + .5f) / fine) / HIGH * 2 - 1
                        photo.add(cx + ox * v, cy + oy * v, sums, row * 3)
                    }
                }
                val count = fine * fine
                for (row in 0 until HIGH) out[row * width + column] =
                    (sums[row * 3] / count shl 16) or (sums[row * 3 + 1] / count shl 8) or (sums[row * 3 + 2] / count)
            }
            return Strip(width, out)
        }

        private fun PagePicture.add(px: Float, py: Float, sums: IntArray, at: Int) {
            val x = (px - .5f).coerceIn(0f, width - 1f)
            val y = (py - .5f).coerceIn(0f, height - 1f)
            val x0 = floor(x).toInt()
            val y0 = floor(y).toInt()
            val x1 = min(width - 1, x0 + 1)
            val y1 = min(height - 1, y0 + 1)
            val fx = x - x0
            val fy = y - y0
            val a = pixels[y0 * width + x0]; val b = pixels[y0 * width + x1]
            val c = pixels[y1 * width + x0]; val d = pixels[y1 * width + x1]
            for (k in 0..2) {
                val shift = 16 - k * 8
                val top = (a shr shift and 255) * (1 - fx) + (b shr shift and 255) * fx
                val bottom = (c shr shift and 255) * (1 - fx) + (d shr shift and 255) * fx
                sums[at + k] += (top * (1 - fy) + bottom * fy + .5f).toInt()
            }
        }
    }
}
