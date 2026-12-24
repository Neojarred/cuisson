package app.cuisson.importer

import app.cuisson.domain.ExtractionWarning
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TextRecipeParserTest {

    @Test
    fun `a preparation time after the list starts the method`() {
        val draft = TextRecipeParser.parse("Crêpes\nIngrédients pour 4 personnes\n250 g de farine\n3 œufs\nPréparation : 20 min\nMélangez la farine et les œufs.\nLaissez reposer une heure.")
        assertEquals(listOf("250 g de farine", "3 œufs"), draft.ingredientTexts)
        assertEquals(listOf("Mélangez la farine et les œufs.", "Laissez reposer une heure."), draft.steps.map { it.text })
        assertEquals(20, draft.prepMinutes)
        assertEquals("4 personnes", draft.servingsText)
    }

    @Test
    fun `a preparation time starts the method without a heading over the list too`() {
        val draft = TextRecipeParser.parse("Crêpes\n250 g de farine\n3 œufs\n50 cl de lait\nPréparation : 20 min\nMélanger la farine et les œufs\nAjouter le lait\nCuire à la poêle")
        assertEquals(3, draft.ingredientTexts.size)
        assertEquals(3, draft.steps.size)
    }

    @Test
    fun `a preparation time is not the heading of the method`() {
        val draft = TextRecipeParser.parse("Crêpes\nPour 12 crêpes\nPréparation : 20 min\nCuisson : 10 min\n250g de farine\n3 œufs\nMélanger puis laisser reposer.")
        assertEquals(20, draft.prepMinutes)
        assertEquals("12 crêpes", draft.servingsText)
        assertEquals(listOf("250g de farine", "3 œufs"), draft.ingredientTexts)
        assertEquals(1, draft.steps.size)
    }

    @Test
    fun `reads a recipe written with headings`() {
        val draft = TextRecipeParser.parse(
            """
            Pancakes

            Ingredients
            200 g plain flour
            2 eggs
            300 ml milk

            Method
            1. Whisk everything together.
            2. Rest the batter for 30 minutes.
            3. Fry in a hot pan.
            """.trimIndent()
        )
        assertEquals("Pancakes", draft.title)
        assertEquals(listOf("200 g plain flour", "2 eggs", "300 ml milk"), draft.ingredientTexts)
        assertEquals(
            listOf(
                "Whisk everything together.",
                "Rest the batter for 30 minutes.",
                "Fry in a hot pan.",
            ),
            draft.steps.map { it.text },
        )
    }

    @Test
    fun `reads french headings`() {
        val draft = TextRecipeParser.parse(
            """
            Crêpes

            Ingrédients
            250 g de farine
            3 oeufs

            Préparation
            Mélanger la farine et les oeufs dans un saladier.
            Laisser reposer une heure avant de cuire.
            """.trimIndent()
        )
        assertEquals("Crêpes", draft.title)
        assertEquals(2, draft.ingredientTexts.size)
        assertEquals(2, draft.steps.size)
        assertTrue(draft.steps.first().text.startsWith("Mélanger"))
    }

    @Test
    fun `works with no headings at all`() {
        val draft = TextRecipeParser.parse(
            """
            Garlic bread
            1 baguette
            100 g butter
            3 garlic cloves
            Mash the butter with the crushed garlic and a little salt.
            Spread it into cuts made along the loaf and bake for 15 minutes.
            """.trimIndent()
        )
        assertEquals("Garlic bread", draft.title)
        assertEquals(3, draft.ingredientTexts.size)
        assertEquals(2, draft.steps.size)
    }

    @Test
    fun `an amount beats punctuation`() {
        // "2 eggs." ends like a sentence and is still an ingredient.
        val draft = TextRecipeParser.parse("Thing\n2 eggs.\nBeat them well and pour into the tin.")
        assertEquals(listOf("2 eggs."), draft.ingredientTexts)
        assertEquals(1, draft.steps.size)
    }

    @Test
    fun `bullets and step numbers are the writer's not the recipe's`() {
        val draft = TextRecipeParser.parse(
            """
            Soup
            - 2 onions
            * 1 litre stock
            Step 1: Soften the onions gently in a little oil.
            2) Add the stock and simmer for twenty minutes.
            """.trimIndent()
        )
        assertEquals(listOf("2 onions", "1 litre stock"), draft.ingredientTexts)
        assertEquals(
            listOf(
                "Soften the onions gently in a little oil.",
                "Add the stock and simmer for twenty minutes.",
            ),
            draft.steps.map { it.text },
        )
    }

    @Test
    fun `a title given by the user is not taken from the text`() {
        val draft = TextRecipeParser.parse("2 eggs\nBeat them.", providedTitle = "Mum's eggs")
        assertEquals("Mum's eggs", draft.title)
        assertEquals(listOf("2 eggs"), draft.ingredientTexts)
    }

    @Test
    fun `a sentence mentioning preparation is a step not a heading`() {
        val draft = TextRecipeParser.parse(
            "Stew\n1 kg beef\nThe preparation of the beef matters more than the cooking of it."
        )
        assertEquals(1, draft.steps.size)
        assertEquals(1, draft.ingredientTexts.size)
    }

    @Test
    fun `no line is ever dropped`() {
        val text = """
            Something
            1 thing
            another thing
            Do the thing carefully and then wait.
        """.trimIndent()
        val draft = TextRecipeParser.parse(text)
        val kept = draft.ingredientTexts.size + draft.steps.size + 1
        assertEquals(text.lines().count { it.isNotBlank() }, kept)
    }

    @Test
    fun `says what is missing`() {
        val draft = TextRecipeParser.parse("Just a title and nothing else")
        assertTrue(ExtractionWarning.NO_INGREDIENTS in draft.warnings)
        assertTrue(ExtractionWarning.NO_STEPS in draft.warnings)
    }

    @Test
    fun `reads a caption with its emoji and hashtags`() {
        val draft = TextRecipeParser.parse(
            """
            Creamy lemon pasta 🍝🔥
            Serves 4
            Prep: 10 min | Cook: 20 min

            📝 Ingredients:
            ✅ 400g pasta
            ✅ 2 lemons
            For the topping:
            👉 50g pistachios, chopped

            👨‍🍳 Method:
            1️⃣ Boil the pasta for 10 minutes.
            2️⃣ Toss with the lemon 😋
            ————
            #pasta #easyrecipe #foodtok
            """.trimIndent()
        )
        assertEquals("Creamy lemon pasta", draft.title)
        assertEquals("4", draft.servingsText)
        assertEquals(listOf(10, 20, 30), listOf(draft.prepMinutes, draft.cookMinutes, draft.totalMinutes))
        assertEquals(
            listOf("400g pasta" to null, "2 lemons" to null, "50g pistachios, chopped" to "For the topping"),
            draft.ingredientLines.map { it.text to it.group },
        )
        assertEquals(listOf("Boil the pasta for 10 minutes.", "Toss with the lemon"), draft.steps.map { it.text })
    }

    @Test
    fun `reads a caption that arrives as one line`() {
        val draft = TextRecipeParser.parse(
            "Gâteau au yaourt Ingrédients : 1 yaourt, 3 oeufs, 1,5 dl d'huile, sel " +
                "Préparation : 1. Mélanger le tout. 2. Cuire 35 minutes à 180°C."
        )
        assertEquals("Gâteau au yaourt", draft.title)
        assertEquals(listOf("1 yaourt", "3 oeufs", "1,5 dl d'huile", "sel"), draft.ingredientTexts)
        assertEquals(listOf("Mélanger le tout.", "Cuire 35 minutes à 180°C."), draft.steps.map { it.text })
    }

    @Test
    fun `a step that opens with a number keeps it`() {
        val draft = TextRecipeParser.parse("Eggs\n2 eggs\nMethod\n30 minutes before serving, take them out.\n2-3 minutes is enough to fry them.")
        assertEquals(
            listOf("30 minutes before serving, take them out.", "2-3 minutes is enough to fry them."),
            draft.steps.map { it.text },
        )
    }

    @Test
    fun `tells a recipe from a link with words around it`() {
        assertTrue(!TextRecipeParser.holdsARecipe("Look at this one!\nhttps://example.com/recipe\nSo good"))
        assertTrue(TextRecipeParser.holdsARecipe("Eggs\n2 eggs\n10 g butter\nFry. More at https://example.com"))
    }

    @Test
    fun `links and credits and keywords under a video are not ingredients`() {
        val draft = TextRecipeParser.parse(
            """
            The creamiest sauce you will ever make in fifteen minutes flat
            My whisk - https://shop.example/whisk

            Ingrédients
            500g pasta
            1 tsp olive oil
            Seasoning to taste

            Les étapes
            1)Boil the pasta until it is nearly done and drain it.
            CUISSON : 35min à 180°, en surveillant

            pasta, easy pasta, creamy pasta, quick dinner, pasta recipe
            """.trimIndent(),
            providedTitle = "Creamy pasta 🍝 #shorts #pasta",
            caption = true,
        )
        assertEquals("Creamy pasta", draft.title)
        assertEquals(listOf("500g pasta", "1 tsp olive oil", "Seasoning to taste"), draft.ingredientTexts)
        assertEquals("Boil the pasta until it is nearly done and drain it.", draft.steps.first().text)
        assertEquals(35, draft.cookMinutes)
        assertTrue(draft.sourceNotes.any { "shop.example" in it.text })
    }

    @Test
    fun `pour is a verb in English and a count of people in French`() {
        val english = TextRecipeParser.parse("Custard\nMethod\nPour 200 ml milk\nStir it well.")
        assertEquals(null, english.servingsText)
        assertEquals(listOf("Pour 200 ml milk", "Stir it well."), english.steps.map { it.text })
        listOf("Pour 4 personnes" to "4 personnes", "Pour 4 \u00e0 6 personnes" to "4 \u00e0 6 personnes").forEach { (line, servings) ->
            assertEquals(servings, TextRecipeParser.parse("Flan\n$line\n3 oeufs").servingsText)
        }
    }
}
