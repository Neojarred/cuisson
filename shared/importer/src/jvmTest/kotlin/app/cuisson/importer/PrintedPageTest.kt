package app.cuisson.importer

import app.cuisson.domain.DraftRecipe
import app.cuisson.domain.ExtractionWarning
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * Whole pages through the real models. The pages are typeset and photographed by a script, held
 * by hand and unevenly lit, and nobody's cookbook is in them. The last is light print on dark.
 */
class PrintedPageTest {

    private val pipeline = ImportPipeline(RecipeFetcher(io.ktor.client.HttpClient(io.ktor.client.engine.mock.MockEngine { error("reading a page must not touch the network") })))

    private fun read(name: String): DraftRecipe {
        val photo = File(checkNotNull(javaClass.getResource("/pages/$name.jpg")).toURI())
        return (pipeline.fromPages(listOf(PrintModelsOnMac.reader.read(PrintModelsOnMac.picture(photo)))) as ImportOutcome.NeedsWork).draft
    }

    private fun String.plain() = replace('\u2019', '\'')

    private fun check(name: String, title: String, ingredients: List<Pair<String?, String>>, steps: List<String>) {
        val draft = read(name)
        assertEquals(title, draft.title.plain())
        assertEquals(ingredients, draft.ingredientLines.map { it.group?.plain() to it.text.plain() })
        assertEquals(steps, draft.steps.map { it.text.plain() })
        assertFalse(ExtractionWarning.PAGE_HARD_TO_READ in draft.warnings)
    }

    @Test
    fun aFrenchPageWithTheListBesideTheMethod() = check(
        "gratin", "Gratin de courgettes au chèvre",
        listOf(
            null to "1 kg de courgettes",
            null to "200 g de chèvre frais",
            null to "3 œufs",
            null to "25 cl de crème fraîche épaisse",
            null to "1 gousse d'ail",
            null to "½ bouquet de ciboulette",
            null to "2 cuillères à soupe d'huile d'olive",
            null to "Sel, poivre",
        ),
        listOf(
            "Préchauffez le four à 180 °C. Lavez les courgettes et coupez-les en rondelles de 5 mm d'épaisseur.",
            "Faites-les revenir 10 minutes dans l'huile avec l'ail haché, puis égouttez-les soigneusement.",
            "Battez les œufs avec la crème et la ciboulette ciselée. Salez et poivrez.",
            "Disposez les courgettes dans un plat, émiettez le chèvre par-dessus et versez la préparation. Enfournez pour 35 minutes.",
        ),
    )

    @Test
    fun anEnglishPageInTwoPartsWithAQuarter() = check(
        "dal", "Red Lentil Dal",
        listOf(
            "For the dal" to "300 g red lentils, rinsed",
            "For the dal" to "1 tsp ground turmeric",
            "For the dal" to "1.2 litres water",
            "For the dal" to "1 tsp salt",
            "For the tempering" to "3 tbsp ghee",
            "For the tempering" to "1 tsp cumin seeds",
            "For the tempering" to "2 dried red chillies",
            "For the tempering" to "1 onion, finely sliced",
            "For the tempering" to "4 cloves garlic, sliced",
            "For the tempering" to "¼ tsp asafoetida",
        ),
        listOf(
            "Put the lentils, turmeric and water in a pan. Bring to the boil, skim, then simmer for 20 minutes until collapsed.",
            "Stir in the salt and beat with a whisk until smooth.",
            "Melt the ghee in a small pan. Fry the cumin and chillies for 30 seconds, add the onion and cook until deep brown.",
            "Add the garlic and asafoetida for the last minute, then tip everything over the dal.",
        ),
    )

    @Test
    fun lightPrintOnADarkPage() = check(
        "crepes", "Crêpes",
        listOf(
            null to "250 g de farine",
            null to "4 œufs",
            null to "½ litre de lait",
            null to "1 pincée de sel",
            null to "2 cuillères à soupe de sucre",
            null to "50 g de beurre fondu",
        ),
        listOf(
            "Mettez la farine dans une terrine et formez un puits.",
            "Déposez-y les œufs entiers, le sucre, le beurre fondu et le sel.",
            "Travaillez énergiquement la pâte avec une cuillère en bois pour la rendre légère, puis mouillez-la petit à petit avec le lait.",
            "Laissez reposer 1 heure. Faites cuire chaque crêpe 2 minutes de chaque côté dans une poêle très chaude.",
        ),
    )
}
