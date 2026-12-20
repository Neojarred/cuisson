package app.cuisson.text

import java.io.File
import kotlin.test.Test

/** Every line of a real library that metric changes. Read it: a test cannot say it reads well. */
class ConversionReportTest {
    @Test
    fun `show what metric does to a real library`() {
        val lines = File("../../corpus/ingredient-lines.txt").takeIf { it.exists() }?.readLines() ?: return
        lines.distinct().forEach {
            val out = convertIngredient(it, MeasureSystem.METRIC)
            if (out != it) println("METRIC  $it  ->  $out")
        }
    }
}
