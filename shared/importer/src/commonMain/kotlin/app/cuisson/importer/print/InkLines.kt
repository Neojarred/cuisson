package app.cuisson.importer.print

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * One line of print. Points along its middle in reading direction, and how far it reaches either
 * side of that. More than two points when the page was bent, as it is near the spine of a book.
 */
internal class InkLine(val x: FloatArray, val y: FloatArray, val half: Float) {
    fun scaled(kx: Float, ky: Float) = InkLine(
        FloatArray(x.size) { x[it] * kx }, FloatArray(y.size) { y[it] * ky }, half * (kx + ky) / 2,
    )
}

/** Finds the lines in a map that says, for each pixel, how likely it is to be print. */
internal object InkLines {

    fun find(map: FloatArray, w: Int, h: Int): List<InkLine> {
        val seen = BooleanArray(w * h)
        val patch = IntArray(w * h)
        val found = ArrayList<InkLine>()
        for (start in map.indices) {
            if (seen[start] || map[start] <= INK) continue
            // Everything touching this pixel, gathered in place: what was read stays below next.
            var next = 0
            var size = 0
            var sum = 0f
            patch[size++] = start
            seen[start] = true
            while (next < size) {
                val i = patch[next++]
                val x = i % w
                val y = i / w
                sum += map[i]
                for (yy in max(0, y - 1)..min(h - 1, y + 1)) for (xx in max(0, x - 1)..min(w - 1, x + 1)) {
                    val j = yy * w + xx
                    if (!seen[j] && map[j] > INK) { seen[j] = true; patch[size++] = j }
                }
            }
            if (size < SPECK || sum / size < SURE) continue
            line(patch, size, w)?.let { found += it }
        }
        return found
    }

    private fun line(patch: IntArray, size: Int, w: Int): InkLine? {
        var mx = 0.0; var my = 0.0
        for (i in 0 until size) { mx += patch[i] % w; my += patch[i] / w }
        mx /= size; my /= size
        var xx = 0.0; var yy = 0.0; var xy = 0.0
        for (i in 0 until size) {
            val a = patch[i] % w - mx
            val b = patch[i] / w - my
            xx += a * a; yy += b * b; xy += a * b
        }
        // The way it runs. A single digit runs nowhere, so it is taken as level.
        val long = max(xx, yy) > 6 * min(xx, yy)
        var angle = if (long) 0.5 * atan2(2 * xy, xx - yy) else 0.0
        if (abs(cos(angle)) < 0.35) { if (sin(angle) < 0) angle += PI } else if (cos(angle) < 0) angle += PI
        val c = cos(angle)
        val s = sin(angle)

        var u0 = Double.MAX_VALUE; var u1 = -Double.MAX_VALUE
        for (i in 0 until size) {
            val u = (patch[i] % w - mx) * c + (patch[i] / w - my) * s
            u0 = min(u0, u); u1 = max(u1, u)
        }
        val length = u1 - u0 + 1
        val bins = (length / 6).toInt().coerceIn(1, 200)
        val low = DoubleArray(bins) { Double.MAX_VALUE }
        val high = DoubleArray(bins) { -Double.MAX_VALUE }
        for (i in 0 until size) {
            val a = patch[i] % w - mx
            val b = patch[i] / w - my
            val bin = ((a * c + b * s - u0) / length * bins).toInt().coerceIn(0, bins - 1)
            val v = b * c - a * s
            low[bin] = min(low[bin], v); high[bin] = max(high[bin], v)
        }
        val used = (0 until bins).filter { high[it] >= low[it] }
        val thick = used.map { high[it] - low[it] + 1 }.sorted()[used.size / 2]

        // The middle of the line as a parabola. Paper bends smoothly and letters do not, so what is
        // left out of the curve is only the ups and downs of the letters.
        val at = used.map { (it + 0.5) / bins * 2 - 1 }
        val middle = used.map { (low[it] + high[it]) / 2 }
        val curve = if (used.size >= 8 && length > thick * 5) parabola(at, middle)
        else doubleArrayOf(middle.sorted()[middle.size / 2], 0.0, 0.0)

        // The map marks the heart of a line, so it is grown to take in the whole letters.
        val grown = length * thick * GROW / (2 * (length + thick))
        val half = thick / 2 + grown
        if (half < 2.5) return null
        val points = if (abs(curve[2]) > thick * 0.12) 13 else 2
        val reach = 1 + 2 * grown / length
        val x = FloatArray(points)
        val y = FloatArray(points)
        for (i in 0 until points) {
            val t = (i.toDouble() / (points - 1) * 2 - 1) * reach
            val u = (u0 + u1) / 2 + t * length / 2
            val v = curve[0] + curve[1] * t + curve[2] * t * t
            x[i] = (mx + u * c - v * s).toFloat()
            y[i] = (my + u * s + v * c).toFloat()
        }
        return InkLine(x, y, half.toFloat())
    }

    /** Least squares, for v = a + bt + ct². */
    private fun parabola(t: List<Double>, v: List<Double>): DoubleArray {
        val m = Array(3) { DoubleArray(4) }
        for (i in t.indices) {
            val powers = doubleArrayOf(1.0, t[i], t[i] * t[i])
            for (r in 0..2) {
                for (c in 0..2) m[r][c] += powers[r] * powers[c]
                m[r][3] += powers[r] * v[i]
            }
        }
        for (i in 0..2) {
            val best = (i..2).maxBy { abs(m[it][i]) }
            val swap = m[i]; m[i] = m[best]; m[best] = swap
            if (abs(m[i][i]) < 1e-9) return doubleArrayOf(v.average(), 0.0, 0.0)
            for (r in 0..2) if (r != i) {
                val f = m[r][i] / m[i][i]
                for (c in i..3) m[r][c] -= f * m[i][c]
            }
        }
        return DoubleArray(3) { m[it][3] / m[it][it] }
    }

    private const val INK = 0.2f
    private const val SURE = 0.45f
    private const val SPECK = 12
    private const val GROW = 1.8
}
