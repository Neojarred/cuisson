package app.cuisson.data

import app.cuisson.domain.Extraction
import app.cuisson.domain.ExtractionTier
import app.cuisson.domain.IngredientLine
import app.cuisson.domain.Recipe
import app.cuisson.domain.RecipeId
import app.cuisson.domain.Source
import app.cuisson.domain.SourceKind
import app.cuisson.domain.SourceNote
import app.cuisson.domain.Timings
import app.cuisson.data.db.CuissonDatabase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class SearchTest {

    private fun repository(): RecipeRepository {
        val driver = DatabaseDriverFactory().create()
        return RecipeRepository(CuissonDatabase(driver))
    }

    /** What the app does: read the saved library, then search it. */
    private fun RecipeRepository.look(query: String): SearchResult =
        LibrarySearch().also { it.read(all()) }.search(query)

    private fun RecipeRepository.search(query: String): List<RecipeId> =
        look(query).hits.map { it.recipe.id }

    private fun recipe(
        id: String,
        title: String,
        ingredients: List<String> = emptyList(),
        notes: List<String> = emptyList(),
        minutes: Int? = null,
        tags: List<String> = emptyList(),
    ) = Recipe(
        id = RecipeId(id),
        title = title,
        rawTitle = null,
        source = Source(SourceKind.WEB, url = "https://example.com/$id"),
        servings = null,
        timings = Timings(totalMinutes = minutes),
        ingredients = ingredients.mapIndexed { i, text ->
            IngredientLine(id = "$id-i$i", position = i, rawText = text)
        },
        steps = emptyList(),
        notes = null,
        sourceNotes = notes.map { SourceNote(null, it) },
        imagePath = null,
        chapterId = null,
        language = "en",
        extraction = Extraction(ExtractionTier.STRUCTURED, 1f, false),
        createdAt = Instant.fromEpochMilliseconds(1),
        updatedAt = Instant.fromEpochMilliseconds(1),
        tags = tags,
    )

    @Test
    fun `finds a recipe by its name`() {
        val repo = repository()
        repo.save(recipe("a", "Beef Rendang"))
        repo.save(recipe("b", "Vegetarian Chili"))
        assertEquals(listOf(RecipeId("a")), repo.search("rendang"))
    }

    @Test
    fun `finds a recipe by what goes in it`() {
        val repo = repository()
        repo.save(recipe("a", "Something", ingredients = listOf("2 tbsp white miso paste")))
        repo.save(recipe("b", "Other", ingredients = listOf("500 g beef mince")))
        assertEquals(listOf(RecipeId("a")), repo.search("miso"))
    }

    @Test
    fun `accents do not have to be typed`() {
        // Half the library is French and the keyboard is not. "creme" must find "crème".
        val repo = repository()
        repo.save(recipe("a", "Quiche lorraine", ingredients = listOf("20 cl de crème fraîche")))
        assertEquals(listOf(RecipeId("a")), repo.search("creme"))
        assertEquals(listOf(RecipeId("a")), repo.search("crème"))
        assertEquals(listOf(RecipeId("a")), repo.search("fraiche"))
    }

    @Test
    fun `a part of a word is enough`() {
        val repo = repository()
        repo.save(recipe("a", "Chocolate Chip Cookies"))
        assertEquals(listOf(RecipeId("a")), repo.search("choc"))
    }

    @Test
    fun `several words all have to match`() {
        val repo = repository()
        repo.save(recipe("a", "Chocolate cake", ingredients = listOf("200 g dark chocolate")))
        repo.save(recipe("b", "Lemon cake", ingredients = listOf("2 lemons")))
        assertEquals(listOf(RecipeId("a")), repo.search("chocolate cake"))
    }

    @Test
    fun `the author's notes are searchable too`() {
        val repo = repository()
        repo.save(recipe("a", "Rendang", notes = listOf("Galangal is like ginger but sourer")))
        assertEquals(listOf(RecipeId("a")), repo.search("galangal"))
    }

    @Test
    fun `re-saving a recipe does not leave a stale copy in the index`() {
        val repo = repository()
        repo.save(recipe("a", "Old name"))
        repo.save(recipe("a", "New name"))
        assertTrue(repo.search("old").isEmpty())
        assertEquals(listOf(RecipeId("a")), repo.search("new"))
    }

    @Test
    fun `punctuation and empty queries do not throw`() {
        val repo = repository()
        repo.save(recipe("a", "Something"))
        assertTrue(repo.search("").isEmpty())
        assertTrue(repo.search("   ").isEmpty())
        assertTrue(repo.search("\"*(").isEmpty())
    }

    private fun shelf() = repository().apply {
        save(recipe("soup", "Soupe de poireaux", listOf("3 poireaux", "20 cl de crème liquide", "1 oignon"), minutes = 25))
        save(recipe("quiche", "Quiche lorraine", listOf("200 g de lardons", "20 cl de crème liquide", "3 oeufs"), minutes = 50))
        save(recipe("curry", "Weeknight curry", listOf("500 g chicken thighs", "2 red onions", "400 ml coconut milk"), minutes = 40, tags = listOf("Dinner")))
        save(recipe("beets", "Roast beets", listOf("4 beets", "1 tbsp olive oil")))
    }

    private fun ids(vararg id: String) = id.map(::RecipeId)

    @Test
    fun `an ingredient is found in either language`() {
        assertEquals(ids("curry"), shelf().search("poulet"))
        assertEquals(ids("soup"), shelf().search("leek"))
        val english = shelf().apply { save(recipe("alfredo", "Alfredo", listOf("20 cl cream"))) }
        assertTrue(RecipeId("alfredo") in english.search("crème"))
        assertTrue(RecipeId("alfredo") !in english.search("sans crème"))
        assertEquals(setOf("soup", "curry"), shelf().search("onion").map { it.value }.toSet())
    }

    @Test
    fun `another name for it finds its tins and stocks too`() {
        val repo = shelf()
        repo.save(recipe("chili", "Chili", listOf("2 cans (28 oz) whole plum tomatoes", "500 ml chicken stock")))
        assertEquals(ids("chili"), repo.search("tomate"))
        assertEquals(setOf("chili", "curry"), repo.search("poulet").map { it.value }.toSet())
    }

    @Test
    fun `without meat`() {
        val repo = shelf()
        repo.save(recipe("risotto", "Risotto", listOf("300 g rice", "1 l chicken stock")))
        repo.save(recipe("tart", "Tart", listOf("2 tins of tuna", "minced garlic")))
        assertEquals(setOf("soup", "beets", "tart"), repo.search("sans viande").map { it.value }.toSet())
        assertEquals(ids("tart"), repo.search("poisson"))
    }

    @Test
    fun `a typo is forgiven`() {
        assertEquals(ids("quiche"), shelf().search("quiceh"))
        assertEquals(ids("quiche"), shelf().search("quihce"))
        assertEquals(ids("quiche"), shelf().search("loraine"))
        assertEquals(ids("curry"), shelf().search("cocnut"))
    }

    @Test
    fun `a word that is right is never read as a typo for another`() {
        val repo = shelf()
        repo.save(recipe("beef", "Beef stew", listOf("1 kg stewing beef")))
        assertEquals(ids("beef"), repo.search("beef"))
        assertEquals(ids("beets"), repo.search("beet"))
    }

    @Test
    fun `time can be said in words`() {
        assertEquals(ids("soup"), shelf().search("under 30 minutes"))
        assertEquals(ids("soup"), shelf().search("rapide"))
        assertEquals(ids("curry"), shelf().search("chicken in 45 min"))
        assertEquals(setOf("soup", "curry", "quiche"), shelf().search("moins d'une heure").map { it.value }.toSet())
        assertEquals(60, shelf().look("en 1 h").meaning.maxMinutes)
    }

    @Test
    fun `something can be left out`() {
        assertEquals(setOf("curry", "beets"), shelf().search("sans crème").map { it.value }.toSet())
        assertEquals(ids("quiche"), shelf().search("cream without leeks"))
        assertEquals(listOf("creme"), shelf().look("sans crème").meaning.without)
    }

    @Test
    fun `a list of what there is puts the best use of it first`() {
        val found = shelf().look("poireaux, crème, oignon, riz")
        assertEquals(RecipeId("soup"), found.hits.first().recipe.id)
        assertEquals(3, found.hits.first().matched)
        assertEquals(4, found.meaning.have.size)
        assertTrue(found.hits.any { it.recipe.id == RecipeId("quiche") && it.matched == 1 })
    }

    @Test
    fun `a list of what there is says what else each recipe needs`() {
        val repo = shelf().apply {
            save(recipe("omelette", "Omelette", listOf("3 eggs", "20 g butter", "Salt and pepper", "1 tbsp olive oil", "Chives (optional)")))
            save(recipe("cake", "Cake", listOf("3 eggs", "20 g butter", "200 g flour", "200 g sugar")))
        }
        val english = repo.look("eggs, butter")
        assertEquals(ids("omelette", "cake"), english.hits.take(2).map { it.recipe.id })
        assertEquals(emptyList(), english.hits[0].missing)
        assertEquals(2, english.hits[1].missing.size)
        // Asked for in one language and named in the other.
        val french = LibrarySearch(language = "fr").also { it.read(repo.all()) }.search("poulet, oignon")
        assertEquals("lait de coco", french.hits.first { it.recipe.id.value == "curry" }.missing.single().lowercase())
    }

    @Test
    fun `never cooked`() {
        val repo = shelf()
        repo.logCook(RecipeId("soup"), 1, "c1")
        val search = LibrarySearch().also { it.read(repo.all()) }
        val records = mapOf(RecipeId("soup") to CookRecord(1, 1))
        val found = search.search("jamais cuisiné", records).hits.map { it.recipe.id.value }
        assertEquals(setOf("quiche", "curry", "beets"), found.toSet())
    }

    @Test
    fun `tags are searched and the name counts for most`() {
        assertEquals(ids("curry"), shelf().search("dinner"))
        val repo = shelf()
        repo.save(recipe("x", "Bread", listOf("10 g quiche crumbs")))
        assertEquals(RecipeId("quiche"), repo.search("quiche").first())
    }

    @Test
    fun `a word nothing matches is reported`() {
        val found = shelf().look("zzzzzz")
        assertTrue(found.hits.isEmpty())
        assertEquals(listOf("zzzzzz"), found.meaning.unknown)
    }

    @Test
    fun `ordering`() {
        val all = shelf().all()
        assertEquals("beets", all.ordered(LibraryOrder.QUICKEST).last().id.value)
        assertEquals("quiche", all.ordered(LibraryOrder.TITLE).first().id.value)
        assertEquals(
            "curry",
            all.ordered(LibraryOrder.LAST_COOKED, mapOf(RecipeId("curry") to CookRecord(1, 5))).first().id.value,
        )
    }
}
