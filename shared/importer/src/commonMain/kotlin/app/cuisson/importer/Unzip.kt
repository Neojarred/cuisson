package app.cuisson.importer

/** A file that is not what its name says, or is damaged. */
internal class UnreadableFile(message: String) : Exception(message)

/** More than this out of one entry is not a recipe, whatever the file claims. */
private const val LARGEST = 64 * 1024 * 1024

/**
 * Opens the zip and gzip files other recipe apps export.
 *
 * Written here because Kotlin has no unzip that runs on both Android and iOS. It only reads,
 * and it reads the directory at the end of the file rather than the headers along the way,
 * which is what every zip tool agrees on.
 */
internal object Unzip {

    fun isZip(bytes: ByteArray) = bytes.startsWith(0x50, 0x4b)
    fun isGzip(bytes: ByteArray) = bytes.startsWith(0x1f, 0x8b)

    private fun ByteArray.startsWith(a: Int, b: Int) =
        size > 2 && this[0] == a.toByte() && this[1] == b.toByte()

    /** One file inside a zip, unpacked only when asked for: a library of photos is large. */
    class Entry(val name: String, val size: Int, private val unpack: () -> ByteArray) {
        fun read(): ByteArray = guarded(unpack)
    }

    fun entries(zip: ByteArray): List<Entry> = guarded {
        val lowest = maxOf(0, zip.size - 22 - 0xffff)
        val end = (zip.size - 22 downTo lowest).firstOrNull { u32(zip, it) == 0x06054b50 }
            ?: throw UnreadableFile("no directory")
        val found = mutableListOf<Entry>()
        var at = u32(zip, end + 16)
        repeat(u16(zip, end + 10)) {
            if (u32(zip, at) != 0x02014b50) throw UnreadableFile("damaged directory")
            val method = u16(zip, at + 10)
            val packed = u32(zip, at + 20)
            val size = u32(zip, at + 24)
            val nameLength = u16(zip, at + 28)
            val local = u32(zip, at + 42)
            val name = zip.decodeToString(at + 46, at + 46 + nameLength)
            val start = local + 30 + u16(zip, local + 26) + u16(zip, local + 28)
            if (!name.endsWith('/')) {
                found += Entry(name, size) {
                    when (method) {
                        0 -> zip.copyOfRange(start, start + packed)
                        8 -> Inflate(zip, start, start + packed, size).run()
                        else -> throw UnreadableFile("compression $method")
                    }
                }
            }
            at += 46 + nameLength + u16(zip, at + 30) + u16(zip, at + 32)
        }
        found
    }

    fun gunzip(bytes: ByteArray): ByteArray = guarded {
        val flags = bytes[3].toInt()
        var at = 10
        if (flags and 4 != 0) at += 2 + u16(bytes, at)
        if (flags and 8 != 0) { while (bytes[at].toInt() != 0) at++; at++ }
        if (flags and 16 != 0) { while (bytes[at].toInt() != 0) at++; at++ }
        if (flags and 2 != 0) at += 2
        Inflate(bytes, at, bytes.size - 8, u32(bytes, bytes.size - 4)).run()
    }

    private fun <T> guarded(block: () -> T): T = try {
        block()
    } catch (e: UnreadableFile) {
        throw e
    } catch (e: RuntimeException) {
        throw UnreadableFile("damaged: ${e.message}")
    }

    private fun u16(b: ByteArray, at: Int) =
        (b[at].toInt() and 0xff) or ((b[at + 1].toInt() and 0xff) shl 8)

    private fun u32(b: ByteArray, at: Int) = u16(b, at) or (u16(b, at + 2) shl 16)
}

/** DEFLATE, RFC 1951. [expected] only sizes the first buffer, since a file can lie about it. */
private class Inflate(
    private val input: ByteArray,
    private var at: Int,
    private val end: Int,
    expected: Int,
) {
    private var out = ByteArray(expected.coerceIn(1024, 1 shl 20))
    private var size = 0
    private var held = 0
    private var holding = 0

    fun run(): ByteArray {
        do {
            val last = bits(1) == 1
            when (bits(2)) {
                0 -> stored()
                1 -> compressed(FIXED_LENGTHS, FIXED_DISTANCES)
                2 -> dynamic()
                else -> throw UnreadableFile("bad block")
            }
        } while (!last)
        return out.copyOf(size)
    }

    private fun bits(count: Int): Int {
        while (holding < count) {
            if (at >= end) throw UnreadableFile("ends early")
            held = held or ((input[at++].toInt() and 0xff) shl holding)
            holding += 8
        }
        val value = held and ((1 shl count) - 1)
        held = held ushr count
        holding -= count
        return value
    }

    private fun put(byte: Byte) {
        if (size == out.size) {
            if (size >= LARGEST) throw UnreadableFile("too large")
            out = out.copyOf(size * 2)
        }
        out[size++] = byte
    }

    private fun stored() {
        held = 0
        holding = 0
        val length = bits(16)
        bits(16)
        if (at + length > end) throw UnreadableFile("ends early")
        repeat(length) { put(input[at++]) }
    }

    private fun dynamic() {
        val lengths = bits(5) + 257
        val distances = bits(5) + 1
        val codes = bits(4) + 4
        val order = IntArray(19)
        repeat(codes) { order[CODE_ORDER[it]] = bits(3) }
        val reader = Huffman(order, 0, 19)
        val all = IntArray(lengths + distances)
        var i = 0
        while (i < all.size) {
            val symbol = decode(reader)
            if (symbol < 16) { all[i++] = symbol; continue }
            val (value, times) = when (symbol) {
                16 -> all[i - 1] to 3 + bits(2)
                17 -> 0 to 3 + bits(3)
                else -> 0 to 11 + bits(7)
            }
            repeat(times) { all[i++] = value }
        }
        compressed(Huffman(all, 0, lengths), Huffman(all, lengths, distances))
    }

    private fun compressed(lengths: Huffman, distances: Huffman) {
        while (true) {
            val symbol = decode(lengths)
            if (symbol < 256) { put(symbol.toByte()); continue }
            if (symbol == 256) return
            val l = symbol - 257
            val length = LENGTH_BASE[l] + bits(LENGTH_EXTRA[l])
            val d = decode(distances)
            val distance = DISTANCE_BASE[d] + bits(DISTANCE_EXTRA[d])
            if (distance > size) throw UnreadableFile("points before the start")
            repeat(length) { put(out[size - distance]) }
        }
    }

    private fun decode(tree: Huffman): Int {
        var code = 0
        var first = 0
        var index = 0
        for (length in 1..15) {
            code = code or bits(1)
            val count = tree.counts[length]
            if (code - count < first) return tree.symbols[index + (code - first)]
            index += count
            first = (first + count) shl 1
            code = code shl 1
        }
        throw UnreadableFile("bad code")
    }

    private class Huffman(lengths: IntArray, from: Int, count: Int) {
        val counts = IntArray(16)
        val symbols = IntArray(count)

        init {
            repeat(count) { counts[lengths[from + it]]++ }
            counts[0] = 0
            val offsets = IntArray(16)
            for (i in 1 until 15) offsets[i + 1] = offsets[i] + counts[i]
            repeat(count) {
                val length = lengths[from + it]
                if (length != 0) symbols[offsets[length]++] = it
            }
        }
    }

    private companion object {
        val CODE_ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)
        val LENGTH_BASE = intArrayOf(
            3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99,
            115, 131, 163, 195, 227, 258,
        )
        val LENGTH_EXTRA = intArrayOf(
            0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0,
        )
        val DISTANCE_BASE = intArrayOf(
            1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025,
            1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577,
        )
        val DISTANCE_EXTRA = intArrayOf(
            0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12,
            12, 13, 13,
        )
        val FIXED_LENGTHS = Huffman(
            IntArray(288) { if (it < 144) 8 else if (it < 256) 9 else if (it < 280) 7 else 8 }, 0, 288,
        )
        val FIXED_DISTANCES = Huffman(IntArray(30) { 5 }, 0, 30)
    }
}
