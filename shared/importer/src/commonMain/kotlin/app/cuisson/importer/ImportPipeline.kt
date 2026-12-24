package app.cuisson.importer

import app.cuisson.domain.DraftRecipe
import app.cuisson.domain.ExtractionTier
import app.cuisson.domain.ExtractionWarning
import app.cuisson.domain.SourceNote
import app.cuisson.importer.print.PageLayout
import app.cuisson.importer.print.PrintedPage
import com.fleeksoft.ksoup.Ksoup

/**
 * Turns something the user handed us into a Draft Recipe, ready for the Review.
 *
 * The order is deliberate and is the subject of ADR-0003. Structured Extraction runs
 * first and handles nearly every URL. A language model is not consulted here at all: a
 * URL never reaches one. When nothing can be read, the page text is kept rather than
 * discarded, so the user can salvage it.
 */
class ImportPipeline(val fetcher: RecipeFetcher) {

    suspend fun importUrl(rawUrl: String): ImportOutcome {
        // A caption often ends with a link to somewhere else. When the recipe is already in
        // the text, the text is what was meant.
        if (TextRecipeParser.holdsARecipe(rawUrl)) {
            val address = addressIn(rawUrl)
            val written = TextRecipeParser.parse(rawUrl, caption = address != null)
            return ImportOutcome.NeedsWork(
                if (address == null) written
                else written.copy(sourceUrl = address, tier = ExtractionTier.CAPTION)
            )
        }
        return when (val fetched = fetcher.fetch(rawUrl)) {
            is FetchResult.Success -> fromHtml(fetched.html, fetched.finalUrl)
            is FetchResult.Blocked -> ImportOutcome.Blocked(fetched.status, fetched.url)
            is FetchResult.Failed -> ImportOutcome.Failed(fetched.status, fetched.reason)
            is FetchResult.NotAUrl -> ImportOutcome.NotAUrl(fetched.input)
        }
    }

    /**
     * Text somebody typed, pasted, or shared as a selection from another app.
     *
     * Always goes to the Review as needing a look, because the split between ingredients
     * and method is inferred from how the lines are written and is sometimes wrong. It is
     * never wrong in a way that loses a line, which is the part that matters.
     */
    fun fromText(text: String, title: String? = null): ImportOutcome =
        ImportOutcome.NeedsWork(TextRecipeParser.parse(text, title))

    /**
     * Printed pages, in the order they were photographed.
     *
     * [PageLayout] says which line is what, from where it stands and how large it is, and by the
     * same rules as pasted text where that says nothing.
     * What was hard to make out is marked, because a wrong amount looks like a right one.
     */
    fun fromPages(pages: List<PrintedPage>): ImportOutcome {
        val read = PageLayout.read(pages)
        val draft = TextRecipeParser.sorted(read)
        return ImportOutcome.NeedsWork(
            if (pages.any { it.poor }) draft.copy(warnings = draft.warnings + ExtractionWarning.PAGE_HARD_TO_READ) else draft
        )
    }

    fun fromHtml(html: String, sourceUrl: String?): ImportOutcome {
        val structured = StructuredExtractor.extract(html, sourceUrl)
        if (structured != null && structured.looksUsable) {
            return ImportOutcome.Ready(structured)
        }
        // A recipe that parsed but came out thin is still better than the page text,
        // because at least its ingredients came from the publisher's own markup.
        if (structured != null && structured.ingredientLines.isNotEmpty()) {
            return ImportOutcome.NeedsWork(structured)
        }
        captionIn(html, Ksoup.parse(html), sourceUrl)?.let { caption ->
            val written = TextRecipeParser.parse(caption.text, caption.title?.let(::cleanText), caption = true)
            return ImportOutcome.NeedsWork(
                written.copy(sourceUrl = sourceUrl, imageUrl = caption.imageUrl, tier = ExtractionTier.CAPTION)
            )
        }
        return ImportOutcome.NeedsWork(PageTextExtractor.extract(html, sourceUrl))
    }
}

sealed interface ImportOutcome {
    /** Extraction succeeded. The Review can be dismissed in one tap. */
    data class Ready(val draft: DraftRecipe) : ImportOutcome

    /** Something came out, but the user needs to look at it before it is a Recipe. */
    data class NeedsWork(val draft: DraftRecipe) : ImportOutcome

    /**
     * The site refused us. Kept separate from a failure because the user needs different
     * advice: nothing they do will make this URL work, and pasting the text will.
     */
    data class Blocked(val status: Int, val url: String) : ImportOutcome

    data class Failed(val status: Int?, val reason: String) : ImportOutcome {
        val describe: String
            get() = listOfNotNull(status?.let { "HTTP $it" }, reason.takeIf { it.isNotBlank() })
                .joinToString(": ")
                .ifBlank { "the request did not complete" }
    }
    data class NotAUrl(val input: String) : ImportOutcome
}
