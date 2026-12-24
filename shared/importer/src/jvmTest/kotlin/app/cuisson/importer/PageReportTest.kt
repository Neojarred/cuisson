package app.cuisson.importer

import java.io.File
import kotlin.test.Test

/** Reads every photograph in corpus/pages and prints what came of it. Pages of one recipe end in -1, -2. */
class PageReportTest {
    @Test
    fun `what comes of real pages`() {
        val folder = File(System.getenv("CUISSON_PAGES") ?: "../../corpus/pages")
        val files = folder.listFiles { f -> f.extension.lowercase() in setOf("jpg", "jpeg", "png") }?.sorted() ?: return
        val pipeline = ImportPipeline(RecipeFetcher(io.ktor.client.HttpClient(io.ktor.client.engine.mock.MockEngine { error("no network") })))
        val out = StringBuilder()
        files.groupBy { it.nameWithoutExtension.replace(Regex("-\\d+$"), "") }.forEach { (name, pages) ->
            val started = System.nanoTime()
            val read = pages.map { PrintModelsOnMac.reader.read(PrintModelsOnMac.picture(it)) }
            val draft = (pipeline.fromPages(read) as ImportOutcome.NeedsWork).draft
            out.appendLine("=== $name  ${(System.nanoTime() - started) / 1_000_000} ms")
            out.appendLine("T ${draft.title}")
            read.forEach { page ->
                val letters = page.lines.sumOf { it.text.length }.coerceAtLeast(1)
                val doubtful = page.lines.filter { it.sure < .9f }.sumOf { it.text.length } * 100 / letters
                out.appendLine("W ${draft.warnings.joinToString()} sure %.3f doubtful $doubtful%% unread ${page.unread}".format(page.lines.sumOf { it.sure.toDouble() * it.text.length } / letters))
            }
            out.appendLine("F ${draft.servingsText} prep ${draft.prepMinutes} cook ${draft.cookMinutes}")
            draft.ingredientLines.forEach { out.appendLine("I ${it.group.orEmpty()}|${it.text}${if (it.unsure) "  ??" else ""}") }
            draft.steps.forEach { out.appendLine("S ${it.sectionLabel.orEmpty()}|${it.text}${if (it.unsure) "  ??" else ""}") }
            draft.sourceNotes.forEach { out.appendLine("N ${it.text}") }
        }
        File("build/pages.txt").writeText(out.toString())
    }
}
