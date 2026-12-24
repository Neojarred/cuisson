package app.cuisson.importer

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import app.cuisson.importer.print.PagePicture
import app.cuisson.importer.print.PrintModels
import app.cuisson.importer.print.PrintReader
import app.cuisson.importer.print.Scores
import java.io.File
import java.nio.FloatBuffer
import javax.imageio.ImageIO

/** The same model files the app ships, run by the same engine built for a desktop. */
object PrintModelsOnMac : PrintModels {
    private val files = File("../../androidApp/src/main/assets/print")
    private val engine = OrtEnvironment.getEnvironment()
    private val sessions = mutableMapOf<String, OrtSession>()

    private fun run(name: String, values: FloatArray, vararg shape: Long): Pair<FloatArray, LongArray> {
        val session = sessions.getOrPut(name) { engine.createSession(File(files, "$name.onnx").path) }
        OnnxTensor.createTensor(engine, FloatBuffer.wrap(values), shape).use { input ->
            session.run(mapOf(session.inputNames.first() to input)).use { result ->
                val output = result[0] as OnnxTensor
                val buffer = output.floatBuffer
                return FloatArray(buffer.remaining()).also(buffer::get) to output.info.shape
            }
        }
    }

    override fun ink(planes: FloatArray, width: Int, height: Int) =
        run("ink", planes, 1, 3, height.toLong(), width.toLong()).first

    override fun letters(planes: FloatArray, width: Int) =
        run("letters", planes, 1, 3, 48, width.toLong()).let { (v, shape) -> Scores(shape[1].toInt(), shape[2].toInt(), v) }

    override fun fractions(grey: FloatArray, width: Int) =
        run("fractions", grey, 1, 1, 48, width.toLong()).let { (v, shape) -> Scores(shape[1].toInt(), shape[2].toInt(), v) }

    val reader by lazy { PrintReader(this, File(files, "letters.txt").readText()) }

    fun picture(file: File): PagePicture {
        val image = ImageIO.read(file)
        return PagePicture(image.width, image.height, image.getRGB(0, 0, image.width, image.height, null, 0, image.width))
    }
}
