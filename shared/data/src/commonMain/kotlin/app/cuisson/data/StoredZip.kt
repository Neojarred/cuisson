package app.cuisson.data

enum class ExportProblem { NOT_AN_EXPORT, DAMAGED, NEWER }

/** Says what went wrong as a fact, and leaves the sentence to the app in its own language. */
class ExportException(val problem: ExportProblem) : Exception(problem.name)

/** A file read a piece at a time, because an Export File can be larger than the memory an app may use. */
interface FileBytes {
    val size: Long
    /** Exactly [length] bytes from [from]. Only asked for what is inside the file. */
    fun read(from: Long, length: Int): ByteArray
}

internal class InMemory(private val bytes: ByteArray) : FileBytes {
    override val size get() = bytes.size.toLong()
    override fun read(from: Long, length: Int) = bytes.copyOfRange(from.toInt(), from.toInt() + length)
}

/**
 * A zip file with nothing compressed.
 *
 * Deliberately the plainest zip there is. Any unzip tool on any computer opens it, which is
 * the point of an Export File format that promises the data belongs to the user, and it needs no
 * library, so the same code serves the iOS app later. Compression would buy little: the
 * images are already JPEG or WebP, and the text of a few hundred recipes is small.
 */
internal object StoredZip {

    /** What goes in under a name, read only when its turn comes. Null leaves it out. */
    class Entry(val name: String, val load: () -> ByteArray?)

    fun write(entries: List<Pair<String, ByteArray>>): ByteArray {
        val all = ByteWriter()
        writeTo(entries.map { (name, data) -> Entry(name) { data } }, all::bytes)
        return all.toByteArray()
    }

    /**
     * The same file, handed over in pieces. One entry is in memory at a time, because a library
     * with a few hundred photographs is larger than what Android lets an app hold.
     */
    fun writeTo(entries: List<Entry>, write: (ByteArray) -> Unit) {
        val central = ByteWriter()
        var offset = 0L
        var count = 0
        entries.forEach { entry ->
            val data = entry.load() ?: return@forEach
            val name = entry.name
            val nameBytes = name.encodeToByteArray()
            val crc = Crc32.of(data)
            val out = ByteWriter()
            count++

            out.u32(LOCAL)
            out.u16(20); out.u16(UTF8_NAMES); out.u16(0); out.u16(0); out.u16(DOS_DATE)
            out.u32(crc); out.u32(data.size); out.u32(data.size)
            out.u16(nameBytes.size); out.u16(0)
            out.bytes(nameBytes)
            write(out.toByteArray())
            write(data)

            central.u32(CENTRAL)
            central.u16(MADE_ON_UNIX); central.u16(20); central.u16(UTF8_NAMES); central.u16(0)
            central.u16(0); central.u16(DOS_DATE)
            central.u32(crc); central.u32(data.size); central.u32(data.size)
            central.u16(nameBytes.size); central.u16(0); central.u16(0)
            central.u16(0); central.u16(0); central.u32(ORDINARY_FILE); central.u32(offset.toInt())
            central.bytes(nameBytes)
            offset += out.size + data.size
            // Past these a zip needs another format, and would come out unreadable without a word.
            check(offset <= 0xffffffffL && count < 0xffff) { "too much for one zip" }
        }
        val directory = central.toByteArray()
        write(directory)
        val out = ByteWriter()
        out.u32(END)
        out.u16(0); out.u16(0); out.u16(count); out.u16(count)
        out.u32(directory.size); out.u32(offset.toInt()); out.u16(0)
        write(out.toByteArray())
    }

    /** What is in a file, each entry copied out of it only when asked for. */
    class Contents internal constructor(private val zip: FileBytes, private val places: Map<String, Pair<Long, Int>>) {
        val keys: Set<String> get() = places.keys
        operator fun get(name: String): ByteArray? = places[name]?.let { (from, length) -> zip.read(from, length) }
        fun getValue(name: String): ByteArray = get(name) ?: throw NoSuchElementException(name)
    }

    /** Every entry by name. Refuses anything damaged rather than returning part of it. */
    fun read(zip: ByteArray): Contents = read(InMemory(zip))

    /** Without [thorough] only the list of entries is looked at, and not whether each is whole. */
    fun read(zip: FileBytes, thorough: Boolean = true): Contents = try {
        readUnchecked(zip, thorough)
    } catch (e: ExportException) {
        throw e
    } catch (e: Exception) {
        throw ExportException(ExportProblem.NOT_AN_EXPORT)
    }

    private fun readUnchecked(zip: FileBytes, thorough: Boolean): Contents {
        val tail = minOf(zip.size, 22L + 0xffff).toInt()
        val last = zip.read(zip.size - tail, tail)
        val end = (tail - 22 downTo 0).firstOrNull { u32(last, it) == END }
            ?: throw ExportException(ExportProblem.NOT_AN_EXPORT)
        val count = u16(last, end + 10)
        val from = long(last, end + 16)
        val length = long(last, end + 12)
        if (from + length > zip.size) throw ExportException(ExportProblem.DAMAGED)
        val central = zip.read(from, length.toInt())
        var at = 0
        val result = linkedMapOf<String, Pair<Long, Int>>()
        repeat(count) {
            if (u32(central, at) != CENTRAL) throw ExportException(ExportProblem.DAMAGED)
            val method = u16(central, at + 10)
            val crc = u32(central, at + 16)
            val size = u32(central, at + 20)
            val nameLength = u16(central, at + 28)
            val extraLength = u16(central, at + 30)
            val commentLength = u16(central, at + 32)
            val local = long(central, at + 42)
            val name = central.decodeToString(at + 46, at + 46 + nameLength)
            if (method != 0) throw ExportException(ExportProblem.NOT_AN_EXPORT)
            if (local + 30 > zip.size) throw ExportException(ExportProblem.DAMAGED)
            val header = zip.read(local, 30)
            if (u32(header, 0) != LOCAL) throw ExportException(ExportProblem.DAMAGED)
            val start = local + 30 + u16(header, 26) + u16(header, 28)
            if (size < 0 || start + size > zip.size) throw ExportException(ExportProblem.DAMAGED)
            if (thorough && Crc32.of(zip, start, size) != crc) throw ExportException(ExportProblem.DAMAGED)
            result[name] = start to size
            at += 46 + nameLength + extraLength + commentLength
        }
        return Contents(zip, result)
    }

    private fun long(b: ByteArray, at: Int): Long = u32(b, at).toLong() and 0xffffffffL

    private fun u16(b: ByteArray, at: Int): Int =
        (b[at].toInt() and 0xff) or ((b[at + 1].toInt() and 0xff) shl 8)

    private fun u32(b: ByteArray, at: Int): Int = u16(b, at) or (u16(b, at + 2) shl 16)

    private const val LOCAL = 0x04034b50
    private const val CENTRAL = 0x02014b50
    private const val END = 0x06054b50
    private const val UTF8_NAMES = 0x0800

    /**
     * Version 2.0, made on Unix. Marked as made on DOS, the unzip that comes with macOS reads
     * the names in an old DOS alphabet and cannot write "Gâteau.md", whatever UTF8_NAMES says.
     */
    private const val MADE_ON_UNIX = (3 shl 8) or 20

    /** A plain file its owner can write and everyone can read. Unix tools need to be told. */
    private const val ORDINARY_FILE = 0x81A4 shl 16
    /** 1 January 1980. The moment an Export File was made is in its manifest, not in here. */
    private const val DOS_DATE = (1 shl 5) or 1
}

private class ByteWriter {
    private var buffer = ByteArray(1 shl 16)
    var size = 0
        private set

    private fun ensure(extra: Int) {
        if (size + extra <= buffer.size) return
        var capacity = buffer.size
        while (capacity < size + extra) capacity *= 2
        buffer = buffer.copyOf(capacity)
    }

    fun u16(value: Int) {
        ensure(2)
        buffer[size++] = value.toByte()
        buffer[size++] = (value ushr 8).toByte()
    }

    fun u32(value: Int) {
        ensure(4)
        repeat(4) { buffer[size++] = (value ushr (8 * it)).toByte() }
    }

    fun bytes(data: ByteArray) {
        ensure(data.size)
        data.copyInto(buffer, size)
        size += data.size
    }

    fun toByteArray(): ByteArray = buffer.copyOf(size)
}
