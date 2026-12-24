package app.cuisson.android

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import app.cuisson.importer.print.PagePicture
import app.cuisson.importer.print.PrintModels
import app.cuisson.importer.print.PrintReader
import app.cuisson.importer.print.PrintedPage
import app.cuisson.importer.print.Scores
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer

/**
 * Reads photographed pages with the models in assets/print. See ADR-0012 for why these.
 *
 * Opened for one import and closed after it, because the models take about 60 MB while open and
 * most imports never need them.
 */
class PageReading(private val context: Context) : PrintModels, Closeable {

    private val engine = OrtEnvironment.getEnvironment()
    private val sessions = mutableMapOf<String, OrtSession>()
    private val reader by lazy {
        PrintReader(this, context.assets.open("print/letters.txt").use { it.readBytes().decodeToString() })
    }

    fun read(photo: File): PrintedPage? {
        val bitmap = BitmapFactory.decodeFile(photo.path) ?: return null
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return reader.read(PagePicture(bitmap.width, bitmap.height, pixels).also { bitmap.recycle() })
    }

    override fun ink(planes: FloatArray, width: Int, height: Int): FloatArray =
        run("ink", planes, 1, 3, height.toLong(), width.toLong()).values

    override fun letters(planes: FloatArray, width: Int): Scores =
        run("letters", planes, 1, 3, PrintModels.LINE_HEIGHT.toLong(), width.toLong())

    override fun fractions(grey: FloatArray, width: Int): Scores =
        run("fractions", grey, 1, 1, PrintModels.LINE_HEIGHT.toLong(), width.toLong())

    private fun run(name: String, values: FloatArray, vararg shape: Long): Scores {
        val session = sessions.getOrPut(name) {
            engine.createSession(context.assets.open("print/$name.onnx").use { it.readBytes() })
        }
        return OnnxTensor.createTensor(engine, FloatBuffer.wrap(values), shape).use { input ->
            session.run(mapOf(session.inputNames.first() to input)).use { result ->
                val output = result[0] as OnnxTensor
                val buffer = output.floatBuffer
                val said = output.info.shape
                Scores(said[1].toInt(), said[2].toInt(), FloatArray(buffer.remaining()).also(buffer::get))
            }
        }
    }

    override fun close() {
        sessions.values.forEach { it.close() }
        sessions.clear()
    }

    companion object {
        /** Enough for the small print of a page that fills the photo, and no more memory than that. */
        const val LONGEST_SIDE = 3000

        /** A photo the right way up and small enough to work with, or null when it is not one. */
        fun open(resolver: ContentResolver, photo: Uri, longest: Int = LONGEST_SIDE): Bitmap? = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                // ImageDecoder turns a photo taken sideways the right way up.
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, photo)) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val side = maxOf(info.size.width, info.size.height)
                    if (side > longest) {
                        val scale = longest.toDouble() / side
                        decoder.setTargetSize(
                            (info.size.width * scale).toInt().coerceAtLeast(1),
                            (info.size.height * scale).toInt().coerceAtLeast(1),
                        )
                    }
                }
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                resolver.openInputStream(photo)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
                val side = maxOf(bounds.outWidth, bounds.outHeight)
                val options = BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit(maxOf(1, side / longest)) }
                val picture = resolver.openInputStream(photo)!!.use { BitmapFactory.decodeStream(it, null, options) }!!
                val turn = resolver.openInputStream(photo)!!.use {
                    when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0)) {
                        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                        else -> 0f
                    }
                }
                val scale = minOf(1f, longest.toFloat() / maxOf(picture.width, picture.height))
                Bitmap.createBitmap(
                    picture, 0, 0, picture.width, picture.height,
                    Matrix().apply { postScale(scale, scale); postRotate(turn) }, true,
                )
            }
        }.getOrNull()
    }
}
