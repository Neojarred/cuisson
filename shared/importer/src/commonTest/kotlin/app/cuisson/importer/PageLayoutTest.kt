package app.cuisson.importer

import app.cuisson.domain.DraftRecipe
import app.cuisson.domain.ExtractionTier
import app.cuisson.importer.print.PageLayout
import app.cuisson.importer.print.PrintedLine
import app.cuisson.importer.print.PrintedPage
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Pages as lines already read, so that each rule about their order is tested without a photograph. */
class PageLayoutTest {

    private class Page {
        val lines = mutableListOf<PrintedLine>()
        /** Letters are half as wide as they are high, near enough. */
        fun put(x: Int, y: Int, text: String, high: Int = 40, sure: Float = 1f) = apply {
            val w = text.length * high * .5f
            lines += PrintedLine(text, floatArrayOf(x.toFloat(), y.toFloat(), x + w, y.toFloat(), x + w, y + high.toFloat(), x.toFloat(), y + high.toFloat()), sure)
        }
        fun down(x: Int, y: Int, vararg texts: String, step: Int = 50) = apply { texts.forEachIndexed { i, t -> put(x, y + i * step, t) } }
        /** The same page photographed with the phone held at an angle. */
        fun tilted(slope: Float) = Page().also { out ->
            lines.forEach { l -> out.lines += PrintedLine(l.text, FloatArray(8) { i -> if (i % 2 == 1) l.corners[i] + slope * l.corners[i - 1] else l.corners[i] - slope * l.corners[i + 1] }, l.sure) }
        }
        fun read() = PrintedPage(lines.shuffled(kotlin.random.Random(4)))
    }

    private val pipeline = ImportPipeline(RecipeFetcher(HttpClient(MockEngine { error("reading a page must not touch the network") })))
    private fun read(vararg pages: Page): DraftRecipe =
        (pipeline.fromPages(pages.map { it.read() }) as ImportOutcome.NeedsWork).draft

    private fun twoColumns() = Page()
        .put(100, 100, "Gratin de courgettes", high = 90)
        .put(100, 230, "Pour 4 personnes · Préparation : 20 min · Cuisson : 35 min")
        .put(100, 330, "Ingrédients").down(100, 390, "1 kg de courgettes", "3 œufs", "25 cl de crème", "fraîche épaisse", "Sel, poivre")
        .put(900, 330, "Préparation")
        .down(900, 390, "Préchauffez le four à 180 °C. Lavez les courgettes et", "coupez-les en rondelles.")
        .down(900, 520, "Battez les œufs avec la crème, versez sur les courgettes et", "enfournez pour 35 minutes.")

    @Test
    fun aListBesideAMethodIsReadColumnByColumn() {
        for (page in listOf(twoColumns(), twoColumns().tilted(.08f), twoColumns().tilted(-.08f))) {
            val draft = read(page)
            assertEquals("Gratin de courgettes", draft.title)
            assertEquals(listOf("1 kg de courgettes", "3 œufs", "25 cl de crème fraîche épaisse", "Sel, poivre"), draft.ingredientTexts)
            assertEquals(
                listOf(
                    "Préchauffez le four à 180 °C. Lavez les courgettes et coupez-les en rondelles.",
                    "Battez les œufs avec la crème, versez sur les courgettes et enfournez pour 35 minutes.",
                ),
                draft.steps.map { it.text },
            )
            assertEquals(listOf<Any?>("4 personnes", 20, 35), listOf(draft.servingsText, draft.prepMinutes, draft.cookMinutes))
            assertEquals(ExtractionTier.PHOTO, draft.tier)
        }
    }

    @Test
    fun theSecondPhotoGoesOnFromTheFirst() {
        val one = Page().put(100, 100, "Bœuf aux carottes", high = 90).put(100, 300, "Ingrédients")
            .down(100, 360, "1,2 kg de paleron", "1 kg de carottes")
        val two = Page().put(100, 100, "Préparation").down(100, 160, "Dorez la viande.", "Ajoutez les carottes et laissez cuire 2 heures.", step = 80)
        val draft = read(one, two)
        assertEquals("Bœuf aux carottes", draft.title)
        assertEquals(2, draft.ingredientLines.size)
        assertEquals(2, draft.steps.size)
    }

    @Test
    fun headingsWithoutAColonDivideTheList() {
        val draft = read(
            Page().put(100, 100, "Tarte aux poires", high = 90)
                .down(100, 300, "Pour la pâte", "250 g de farine", "125 g de beurre")
                .down(100, 500, "Pour la crème", "2 œufs", "100 g de sucre")
                .down(100, 720, "Mélangez la farine et le beurre, puis étalez la pâte.")
        )
        assertEquals(listOf("Pour la pâte", "Pour la pâte", "Pour la crème", "Pour la crème"), draft.ingredientLines.map { it.group })
        assertEquals(1, draft.steps.size)
    }

    @Test
    fun aNumberInTheMarginStartsAStep() {
        val page = Page().put(100, 100, "Red Lentil Dal", high = 90).put(100, 220, "Serves 4").down(100, 300, "300 g red lentils", "1 tsp salt")
        listOf("Boil the lentils in the water", "Stir in the salt and beat well", "Fry the garlic and add it").forEachIndexed { i, text ->
            page.put(100, 480 + i * 50, "${i + 1}", high = 44).put(180, 480 + i * 50, text)
        }
        assertEquals(listOf("Boil the lentils in the water", "Stir in the salt and beat well", "Fry the garlic and add it"), read(page).steps.map { it.text })
    }

    @Test
    fun whatIsNotTheRecipeIsKeptAsideAndNothingIsLost() {
        val page = twoColumns().put(100, 10, "LES LÉGUMES", high = 30).put(700, 1500, "68", high = 30)
            .put(900, 760, "Astuce : remplacez le chèvre par de la feta.")
        val draft = read(page)
        assertEquals("Gratin de courgettes", draft.title)
        assertEquals(4, draft.ingredientLines.size)
        assertEquals(2, draft.steps.size)
        assertEquals(setOf("LES LÉGUMES", "Astuce : remplacez le chèvre par de la feta."), draft.sourceNotes.map { it.text }.toSet())
    }

    @Test
    fun aStepIsNeverTakenForAnIntroduction() {
        // The number of the first step was not read, which must not send it to the notes.
        val draft = read(
            Page().put(100, 100, "Red Lentil Dal", high = 90).put(100, 220, "Serves 4")
                .put(180, 300, "Put the lentils and water in a pan and boil.")
                .put(100, 380, "2", high = 44).put(180, 380, "Stir in the salt.")
        )
        assertEquals(listOf("Put the lentils and water in a pan and boil.", "Stir in the salt."), draft.steps.map { it.text })
    }

    @Test
    fun wordsCutByTheColumnAreMendedAndHyphensStay() {
        val draft = read(
            Page().put(100, 100, "Soupe", high = 90).put(100, 250, "Préparation")
                .down(100, 310, "Pelez les oignons et émincez-", "les finement, puis laissez mijo-", "ter 20 minutes.")
        )
        assertEquals("Pelez les oignons et émincez-les finement, puis laissez mijoter 20 minutes.", draft.steps.single().text)
    }

    @Test
    fun aLineThatWasHardToReadSaysSo() {
        val draft = read(
            Page().put(100, 100, "Dal", high = 90).put(100, 250, "Ingredients").put(100, 310, "14 tsp asafoetida", sure = .6f).put(100, 360, "1 tsp salt")
        )
        assertEquals(listOf(true, false), draft.ingredientLines.map { it.unsure })
    }

    @Test
    fun aLetterWhereAnAmountBelongsIsMarked() {
        val draft = read(titled().put(100, 230, "Ingrédients").down(100, 290, "V litre de lait", "un litre de lait", "1 litre de lait"))
        assertEquals(listOf(true, false, false), draft.ingredientLines.map { it.unsure })
    }

    @Test
    fun lettersThatLookLikeNumbers() {
        assertEquals("1 kg de carottes", PageLayout.tidied("I kg de carottes"))
        assertEquals("1 ½ tbsp mustard", PageLayout.tidied("I ½ tbsp mustard"))
        assertEquals("1,2 l de bouillon", PageLayout.tidied("1,2 1 de bouillon"))
        assertEquals("180 °C", PageLayout.tidied("l80 °C"))
        assertEquals("I can never resist this.", PageLayout.tidied("I can never resist this."))
        assertEquals("1 can of tomatoes", PageLayout.tidied("I can of tomatoes"))
        assertEquals("I like this cold.", PageLayout.tidied("I like this cold."))
        assertEquals("• 200 g dark chocolate", PageLayout.tidied("# 200 g dark chocolate"))
    }

    @Test
    fun aPoorPhotoSaysLinesMayBeMissing() {
        fun warned(page: PrintedPage) = app.cuisson.domain.ExtractionWarning.PAGE_HARD_TO_READ in (pipeline.fromPages(listOf(page)) as ImportOutcome.NeedsWork).draft.warnings
        assertFalse(warned(twoColumns().read()))
        assertTrue(warned(PrintedPage(twoColumns().read().lines, unread = 1)))
        assertTrue(warned(PrintedPage(twoColumns().read().lines.map { PrintedLine(it.text, it.corners, .7f) })))
    }

    @Test
    fun darkPagesAreTurnedLight() {
        val dark = app.cuisson.importer.print.PagePicture(40, 40, IntArray(1600) { if (it % 7 == 0) 0xffffff else 0x203040 })
        assertEquals(0xdfcfbf, dark.darkOnLight().pixels[1])
        assertEquals(0, dark.darkOnLight().pixels[0])
        val light = app.cuisson.importer.print.PagePicture(40, 40, IntArray(1600) { if (it % 7 == 0) 0 else 0xf0e0d0 })
        assertTrue(light.darkOnLight() === light)
    }

    @Test
    fun aLongIngredientDoesNotSwallowTheList() {
        val english = listOf("200 g flour", "Flaky sea salt and freshly ground black pepper, to taste", "2 eggs", "50 g butter", "Olive oil, for frying")
        val french = listOf("2 tomates", "1 gros bouquet de coriandre fraîche, feuilles et tiges séparées, lavé, essoré et finement haché", "3 œufs", "50 g de beurre")
        for (list in listOf(english, french)) {
            val draft = read(titled().put(100, 230, "Ingredients").down(100, 290, *list.toTypedArray()).put(100, 700, "Method").put(100, 760, "Mix everything and serve."))
            assertEquals(list, draft.ingredientTexts)
            assertEquals(1, draft.steps.size)
        }
    }

    @Test
    fun amountsThatHappenToCountUpAreNotSteps() {
        val page = titled().put(100, 230, "Ingrédients")
        listOf("1" to "oignon jaune", "2" to "cuillères à soupe d'huile d'olive vierge", "3" to "tomates").forEachIndexed { i, (amount, of) ->
            page.put(100, 290 + i * 50, amount).put(170, 290 + i * 50, of)
        }
        val draft = read(page)
        assertEquals(listOf("1 oignon jaune", "2 cuillères à soupe d'huile d'olive vierge", "3 tomates"), draft.ingredientTexts)
        assertEquals(0, draft.steps.size)
    }

    @Test
    fun aListPrintedAsAParagraph() {
        val method = "Coupez le poulet et faites-le dorer."
        val one = read(titled().put(100, 230, "Ingrédients pour 4 personnes")
            .down(100, 290, "1 poulet fermier de 1,5 kg, 4 oignons, 2 gousses d'ail, 20 cl de vin blanc sec, 50 g", "de beurre, 2 cuillerées à soupe d'huile d'olive, sel et poivre.")
            .put(100, 500, "Préparation").put(100, 560, method))
        assertEquals(listOf("1 poulet fermier de 1,5 kg", "4 oignons", "2 gousses d'ail", "20 cl de vin blanc sec", "50 g de beurre", "2 cuillerées à soupe d'huile d'olive", "sel et poivre"), one.ingredientTexts)
        assertEquals(listOf(method), one.steps.map { it.text })
        val two = read(titled().put(100, 230, "Ingrédients : 250 g de farine, 3 œufs, 50 cl de lait, sel").put(100, 400, "Préparation").put(100, 460, method))
        assertEquals(listOf("250 g de farine", "3 œufs", "50 cl de lait", "sel"), two.ingredientTexts)
        assertEquals(1, two.steps.size)
    }

    @Test
    fun aShortLastStepIsNotAFooter() {
        for (last in listOf("5. Servez aussitôt.", "Servez aussitôt.")) {
            val page = titled().put(100, 230, "Préparation")
            listOf("Préchauffez le four à 180 °C.", "Lavez les courgettes et coupez-les.", "Battez les œufs avec la crème.", "Enfournez pour 35 minutes.", last)
                .forEachIndexed { i, step -> page.put(100, 330 + i * 110, step) }
            val draft = read(page)
            assertEquals(5, draft.steps.size, last)
            assertEquals("Servez aussitôt.", draft.steps.last().text)
        }
    }

    @Test
    fun labelsPrintedOverTheirTimes() {
        val draft = read(titled().down(100, 230, "Préparation", "20 min").down(400, 230, "Cuisson", "35 min").down(700, 230, "Repos", "1 h")
            .down(100, 450, "1 kg de courgettes", "3 œufs", "Sel, poivre").put(100, 700, "Lavez les courgettes et battez les œufs."))
        assertEquals(listOf<Any?>(20, 35), listOf(draft.prepMinutes, draft.cookMinutes))
        assertEquals(listOf("1 kg de courgettes", "3 œufs", "Sel, poivre"), draft.ingredientTexts)
        assertEquals(1, draft.steps.size)
        assertTrue(draft.sourceNotes.any { "Repos" in it.text && "1 h" in it.text })
    }

    private fun titled() = Page().put(100, 100, "Gratin", high = 90)

    @Test
    fun aStepThatEndsWithAnAmountOrATimeKeepsItsEnd() {
        val draft = read(
            titled().put(100, 230, "Serves 4").put(100, 290, "Cooking time: 45 min").put(100, 400, "Method")
                .down(100, 460, "Knead the dough again, then divide it into", "8 portions.")
                .down(100, 620, "Add the peas, cover the pan and", "cook 5 minutes more.")
                .put(100, 780, "3", high = 44).put(180, 780, "Bake 20 minutes.")
        )
        assertEquals(listOf("Knead the dough again, then divide it into 8 portions.", "Add the peas, cover the pan and cook 5 minutes more.", "Bake 20 minutes."), draft.steps.map { it.text })
        assertEquals(listOf<Any?>("4", 45, 0), listOf(draft.servingsText, draft.cookMinutes, draft.ingredientLines.size))
    }

    @Test
    fun amountsInAColumnOfTheirOwnStayWithWhatTheyAreOf() {
        for (gap in listOf(180, 320)) {
            val page = titled().put(100, 230, "Ingrédients")
            listOf("3" to "gousses d'ail hachées", "½" to "concombre épluché", "250 g" to "farine de blé", "2" to "œufs", "3" to "carottes nouvelles")
                .forEachIndexed { i, (amount, of) -> page.put(100, 290 + i * 50, amount, sure = if (amount == "½") .8f else 1f).put(gap + 40, 290 + i * 50, of) }
            page.put(100, 700, "Préparation").put(100, 760, "Mélangez le tout et servez frais.")
            val draft = read(page)
            assertEquals(listOf("3 gousses d'ail hachées", "½ concombre épluché", "250 g farine de blé", "2 œufs", "3 carottes nouvelles"), draft.ingredientTexts, "$gap")
            assertEquals(listOf(false, true, false, false, false), draft.ingredientLines.map { it.unsure })
            assertEquals(1, draft.steps.size)
        }
    }

    @Test
    fun aTimeLineOnlyPartlyUnderstoodTakesNothingWithIt() {
        for (line in listOf("Préparation : 20 min + 1 h de repos", "Préparation : 20 à 30 min", "Préparation : 20 min – Repos : 1 h")) {
            val draft = read(titled().put(100, 230, "Pour 4 personnes").put(100, 290, line).down(100, 420, "250 g de farine", "3 œufs", "50 cl de lait")
                .put(100, 640, "Mélangez la farine et les œufs, puis ajoutez le lait."))
            assertEquals(listOf("250 g de farine", "3 œufs", "50 cl de lait"), draft.ingredientTexts, line)
            assertEquals(1, draft.steps.size, line)
            assertEquals(20, draft.prepMinutes, line)
            assertTrue(draft.sourceNotes.any { it.text == line }, line)
        }
    }

    @Test
    fun anIngredientWithoutAnAmountStaysOneOfItsOwn() {
        val english = listOf("200 g flour", "Flaky sea salt and black pepper", "2 eggs", "50 g butter")
        val french = listOf("Quelques feuilles de basilic frais", "1 oignon", "Fleur de sel et poivre du moulin", "Huile d'olive", "2 tomates")
        for (list in listOf(english, french)) {
            assertEquals(list, read(titled().put(100, 230, "Ingrédients").down(100, 290, *list.toTypedArray())).ingredientTexts)
        }
    }

    @Test
    fun theHeadingThatSaysForHowMany() {
        for (step in listOf(50, 90)) {
            val draft = read(titled().put(100, 230, "Ingrédients pour 4 personnes").down(100, 230 + step, "250 g de farine", "3 œufs").put(100, 500, "Mélangez la farine et les œufs, puis servez."))
            assertEquals("4 personnes", draft.servingsText)
            assertEquals(listOf("250 g de farine", "3 œufs"), draft.ingredientTexts)
        }
    }

    @Test
    fun capitalsAreForThePageAndNotTheRecipe() {
        assertEquals("4 personnes", read(titled().put(100, 230, "POUR 4 PERSONNES").put(100, 400, "Ingrédients").put(100, 460, "3 œufs")).servingsText)
    }

    @Test
    fun timesSpelledOutInFull() {
        val draft = read(titled().down(100, 230, "Pour 4 personnes", "Temps de préparation : 20 min", "Temps de cuisson : 35 min").down(100, 460, "250 g de farine", "3 œufs"))
        assertEquals(listOf<Any?>(20, 35, 2), listOf(draft.prepMinutes, draft.cookMinutes, draft.ingredientLines.size))
        assertEquals("250 g de farine", draft.ingredientTexts.first())
    }

    @Test
    fun hardToReadIsKeptOnALineThatWraps() {
        val draft = read(
            Page().put(100, 100, "Dal", high = 90).put(100, 230, "Ingredients")
                .put(100, 290, "• 14 tsp asafoetida, finely", sure = .6f).put(100, 340, "ground").put(100, 390, "• 1 tsp salt")
                .put(100, 500, "Method").put(100, 560, "2. Faites cuire 14 min à feu doux en", sure = .6f).put(100, 610, "remuant souvent.")
        )
        assertEquals(listOf("14 tsp asafoetida, finely ground" to true, "1 tsp salt" to false), draft.ingredientLines.map { it.text to it.unsure })
        assertEquals(listOf("Faites cuire 14 min à feu doux en remuant souvent." to true), draft.steps.map { it.text to it.unsure })
    }

    @Test
    fun aPhotoOfNothingGivesNothing() {
        val draft = read(Page())
        assertTrue(draft.ingredientLines.isEmpty() && draft.steps.isEmpty())
        assertFalse(draft.looksUsable)
    }
}
