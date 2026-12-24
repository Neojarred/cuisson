package app.cuisson.importer.print

/** A photograph as plain pixels, red green and blue in the low 24 bits, so every platform can hand one over. */
class PagePicture(val width: Int, val height: Int, val pixels: IntArray) {

    init { require(pixels.size == width * height) }

    /** Turned a quarter to the right, [quarters] times. */
    fun turned(quarters: Int): PagePicture = when (quarters.mod(4)) {
        0 -> this
        2 -> PagePicture(width, height, IntArray(pixels.size) { pixels[pixels.size - 1 - it] })
        1 -> PagePicture(height, width, IntArray(pixels.size).also { out ->
            for (y in 0 until height) for (x in 0 until width) out[x * height + height - 1 - y] = pixels[y * width + x]
        })
        else -> PagePicture(height, width, IntArray(pixels.size).also { out ->
            for (y in 0 until height) for (x in 0 until width) out[(width - 1 - x) * height + y] = pixels[y * width + x]
        })
    }

    /** Light print on dark paper, which the models have seen little of, becomes dark on light. */
    fun darkOnLight(): PagePicture {
        // The middle of the photo, where the page is rather than the table.
        val counts = IntArray(256)
        for (y in height / 5 until height * 4 / 5 step 4) for (x in width / 5 until width * 4 / 5 step 4) {
            val p = pixels[y * width + x]
            counts[((p shr 16 and 255) * 3 + (p shr 8 and 255) * 6 + (p and 255)) / 10]++
        }
        val half = counts.sum() / 2
        var seen = 0
        val middle = counts.indices.first { seen += counts[it]; seen >= half }
        if (half == 0 || middle >= DARK) return this
        return PagePicture(width, height, IntArray(pixels.size) { pixels[it].inv() and 0xffffff })
    }

    /** Smaller, each new pixel being the average of those it covers, so that thin strokes survive. */
    fun shrunkTo(w: Int, h: Int): PagePicture {
        if (w == width && h == height) return this
        val out = IntArray(w * h)
        for (y in 0 until h) {
            val y0 = (y.toLong() * height / h).toInt()
            val y1 = ((y + 1L) * height / h).toInt().coerceIn(y0 + 1, height)
            for (x in 0 until w) {
                val x0 = (x.toLong() * width / w).toInt()
                val x1 = ((x + 1L) * width / w).toInt().coerceIn(x0 + 1, width)
                var r = 0; var g = 0; var b = 0
                for (yy in y0 until y1) for (xx in x0 until x1) {
                    val p = pixels[yy * width + xx]
                    r += p shr 16 and 255; g += p shr 8 and 255; b += p and 255
                }
                val n = (y1 - y0) * (x1 - x0)
                out[y * w + x] = (r / n shl 16) or (g / n shl 8) or (b / n)
            }
        }
        return PagePicture(w, h, out)
    }

    private companion object { const val DARK = 115 }
}
