package app.cuisson.importer

import com.fleeksoft.ksoup.Ksoup
import java.io.File
import kotlin.test.Test

/** Prints what comes out of real video pages in corpus/social, which is gitignored. */
class CaptionReportTest {
    @Test
    fun `report on saved captions`() {
        val pages = File("../../corpus/social").listFiles { f -> f.extension == "html" }?.sorted().orEmpty()
        pages.forEach { page ->
            val html = page.readText()
            val caption = captionIn(html, Ksoup.parse(html), "https://www.youtube.com/watch")
            println("=== ${page.name}: ${caption?.title}")
            if (caption == null) return@forEach
            val draft = TextRecipeParser.parse(caption.text, caption.title, caption = true)
            println("TITLE ${draft.title} servings=${draft.servingsText} total=${draft.totalMinutes}")
            draft.ingredientLines.forEach { println("  I [${it.group.orEmpty()}] ${it.text}") }
            draft.sourceNotes.forEach { println("  n ${it.text.take(70)}") }
            draft.steps.forEach { println("  S [${it.sectionLabel.orEmpty()}] ${it.text.take(110)}") }
        }
    }
}
