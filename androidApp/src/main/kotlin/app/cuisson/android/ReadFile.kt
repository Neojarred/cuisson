package app.cuisson.android

import android.content.ContentResolver
import android.net.Uri
import app.cuisson.data.FileBytes
import java.io.File
import java.io.RandomAccessFile

/**
 * The whole of a file the user picked.
 *
 * Sized from the start when Android knows the length. The ordinary way of reading a stream
 * holds the file twice for a moment, and a library with its photos can be 75 MB.
 */
internal fun ContentResolver.readWhole(uri: Uri): ByteArray {
    val length = runCatching { openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull() ?: -1
    val stream = openInputStream(uri) ?: error("no stream")
    return stream.use {
        if (length !in 1..Int.MAX_VALUE.toLong()) return it.readBytes()
        val bytes = ByteArray(length.toInt())
        var at = 0
        while (at < bytes.size) {
            val read = it.read(bytes, at, bytes.size - at)
            if (read < 0) return bytes.copyOf(at)
            at += read
        }
        // A provider can be wrong about the length, and a file cut short would look damaged.
        val rest = it.readBytes()
        if (rest.isEmpty()) bytes else bytes + rest
    }
}

/**
 * Hands over a file that can be read a piece at a time, whatever app it came from. Cuisson's own
 * Export File can be larger than the memory Android lets an app use.
 */
internal fun <T> ContentResolver.inPieces(uri: Uri, cache: File, use: (FileBytes) -> T): T {
    val copy = File.createTempFile("opened", null, cache)
    try {
        (openInputStream(uri) ?: error("no stream")).use { from -> copy.outputStream().use { from.copyTo(it) } }
        return RandomAccessFile(copy, "r").use { file ->
            use(object : FileBytes {
                override val size = file.length()
                override fun read(from: Long, length: Int) = ByteArray(length).also { file.seek(from); file.readFully(it) }
            })
        }
    } finally {
        copy.delete()
    }
}
