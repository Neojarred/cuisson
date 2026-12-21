package app.cuisson.data

import app.cuisson.data.db.CuissonDatabase
import app.cuisson.domain.Extraction
import app.cuisson.domain.ExtractionTier
import app.cuisson.domain.IngredientLine
import app.cuisson.domain.Recipe
import app.cuisson.domain.RecipeId
import app.cuisson.domain.Servings
import app.cuisson.domain.Source
import app.cuisson.domain.SourceKind
import app.cuisson.domain.Timings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class RecipeLinksTest {

    private fun recipe(
        id: String,
        title: String,
        vararg lines: String,
        servings: Servings? = Servings(4.0),
        created: Long = 1,
    ) = Recipe(
        id = RecipeId(id),
        title = title,
        rawTitle = null,
        source = Source(SourceKind.MANUAL),
        servings = servings,
        timings = Timings(),
        ingredients = lines.mapIndexed { i, text -> IngredientLine(id = "$id-i$i", position = i, rawText = text) },
        steps = emptyList(),
        notes = null,
        sourceNotes = emptyList(),
        imagePath = null,
        chapterId = null,
        language = "fr",
        extraction = Extraction(ExtractionTier.HAND_WRITTEN, 1f, false),
        createdAt = Instant.fromEpochMilliseconds(created),
        updatedAt = Instant.fromEpochMilliseconds(created),
    )

    private val pastry = recipe("pate", "Pâte brisée", "250 g de farine", "125 g de beurre", servings = Servings(1.0, "pâte"))
    private val quiche = recipe("quiche", "Quiche lorraine", "1 pâte brisée", "200 g de lardons", "3 oeufs")

    @Test
    fun `a line that names a recipe in the library stands for it`() {
        val links = RecipeLinks.of(listOf(pastry, quiche))
        assertEquals(mapOf("quiche-i0" to pastry), links.linksIn(quiche))
    }

    @Test
    fun `a name is matched whole and never by its first words`() {
        val curry = recipe("curry", "Chicken tikka masala", "6 tbsp chicken tikka masala paste")
        val other = recipe("other", "Butter chicken", "6 tbsp chicken tikka masala paste")
        val links = RecipeLinks.of(listOf(curry, other))
        assertEquals(emptyMap(), links.linksIn(other))
    }

    @Test
    fun `a quality word on either side does not stop a match`() {
        val homemade = recipe("pate", "Pâte brisée maison", "250 g de farine")
        val tart = recipe("tart", "Tarte aux pommes", "1 pâte brisée", "1 sheet of puff pastry, thawed")
        val puff = recipe("puff", "Puff pastry", "250 g flour")
        val links = RecipeLinks.of(listOf(homemade, tart, puff))
        assertEquals(mapOf("tart-i0" to homemade, "tart-i1" to puff), links.linksIn(tart))
    }

    @Test
    fun `a title with and in it is one name`() {
        val fish = recipe("fish", "Fish and chips", "500 g cod")
        val soup = recipe("soup", "Fish soup", "500 g fish")
        assertEquals(emptyMap(), RecipeLinks.of(listOf(fish, soup)).linksIn(soup))
    }

    @Test
    fun `a recipe never stands for itself`() {
        val odd = recipe("pate", "Pâte brisée", "1 pâte brisée", "250 g de farine")
        assertEquals(emptyMap(), RecipeLinks.of(listOf(odd)).linksIn(odd))
    }

    @Test
    fun `of two recipes with one name the older is the one meant`() {
        val newer = recipe("b-newer", "Pâte brisée", "300 g de farine", created = 9)
        val older = recipe("z-older", "Pâte brisée", "250 g de farine", created = 2)
        assertEquals(older, RecipeLinks.of(listOf(newer, older, quiche)).linksIn(quiche)["quiche-i0"])
    }

    @Test
    fun `a line the user said no to stays an ingredient`() {
        val refused = quiche.copy(
            ingredients = quiche.ingredients.mapIndexed { i, line ->
                if (i == 0) line.copy(notLinkedTo = "pate brisee") else line
            },
        )
        assertEquals(emptyMap(), RecipeLinks.of(listOf(pastry, refused)).linksIn(refused))
        // Still no after the recipe gains a "maison", which is the same pâte brisée.
        val renamed = pastry.copy(title = "Pâte brisée maison")
        assertEquals(emptyMap(), RecipeLinks.of(listOf(renamed, refused)).linksIn(refused))
    }

    @Test
    fun `a no to one recipe is not a no to another the line comes to name`() {
        val sweet = recipe("sucree", "Pâte sucrée", "250 g de farine")
        val tart = recipe("tart", "Tarte", "1 pâte sucrée").let { tart ->
            tart.copy(ingredients = tart.ingredients.map { it.copy(notLinkedTo = "pate brisee") })
        }
        assertEquals(mapOf("tart-i0" to sweet), RecipeLinks.of(listOf(pastry, sweet, tart)).linksIn(tart))
    }

    @Test
    fun `a line asks for as many of the recipe as it says`() {
        fun batches(line: String, sub: Recipe, factor: Double = 1.0) =
            batchesOf(IngredientLine("x", 0, line), sub, factor)
        val forSix = pastry.copy(servings = Servings(6.0, "personnes"))
        val crepes = recipe("crepes", "Crêpes", "250 g de farine", servings = Servings(24.0, "crêpes"))
        val sauce = recipe("sauce", "Sauce tomate", "1 kg de tomates", servings = Servings(500.0, "g"))
        assertEquals(1.0, batches("1 pâte brisée", pastry))
        // A count against a recipe for people cannot be measured, so it is the recipe made once.
        assertEquals(1.0, batches("2 pâtes brisées", forSix))
        assertEquals(2.0, batches("2 pâtes brisées", pastry))
        assertEquals(1.0, batches("12 crêpes", crepes.copy(servings = Servings(4.0, "personnes"))))
        assertEquals(0.75, batches("6 burger buns", recipe("buns", "Buns", "500 g flour", servings = Servings(8.0, "buns"))))
        assertEquals(0.5, batches("12 crêpes", crepes))
        assertEquals(0.5, batches("250 g de sauce tomate", sauce))
        assertEquals(0.4, batches("0,2 kg de sauce tomate", sauce), 1e-9)
        assertEquals(1.0, batches("200 g de pâte brisée", forSix))
        assertEquals(3.0, batches("pâte brisée", forSix, factor = 3.0))
        assertEquals(4.0, batches("2 pâtes brisées", pastry, factor = 2.0))
    }

    @Test
    fun `a list buys what a recipe inside a recipe is made of`() {
        val groups = consolidate(
            recipes = listOf(RecipeOnList(quiche, 8.0)),
            own = emptyList(),
            language = "fr",
            links = RecipeLinks.of(listOf(pastry, quiche)),
        )
        val items = groups.flatMap { it.items }
        val names = items.map { it.name.lowercase() }
        assertTrue("farine" in names && "beurre" in names, "$names")
        assertTrue(names.none { "pâte" in it }, "$names")
        // Twice the quiche is twice the pastry.
        assertEquals("500 g", items.single { it.name.lowercase() == "farine" }.amount)
        val flour = items.single { it.name.lowercase() == "farine" }.contributions.single() as Contribution.FromRecipe
        assertEquals("Quiche lorraine", flour.within)
        assertEquals("Pâte brisée", flour.title)
    }

    @Test
    fun `recipes inside each other are followed once and no further`() {
        val a = recipe("a", "Pâte à choux", "1 crème pâtissière", "100 g de beurre")
        val b = recipe("b", "Crème pâtissière", "1 pâte à choux", "50 cl de lait")
        val items = consolidate(listOf(RecipeOnList(a, null)), emptyList(), language = "fr", links = RecipeLinks.of(listOf(a, b)))
            .flatMap { it.items }.map { it.name.lowercase() }
        assertTrue("beurre" in items && "lait" in items, "$items")
    }

    @Test
    fun `a recipe deleted leaves the line that named it as an ingredient`() {
        val items = consolidate(listOf(RecipeOnList(quiche, null)), emptyList(), language = "fr", links = RecipeLinks.of(listOf(quiche)))
            .flatMap { it.items }.map { it.name.lowercase() }
        assertTrue(items.any { "pâte" in it }, "$items")
    }

    private val database = CuissonDatabase(DatabaseDriverFactory().create())
    private val recipes = RecipeRepository(database).also { it.ensureUnfiled() }
    private val shopping = ShoppingRepository(database, recipes)

    @Test
    fun `the list follows a recipe inside a recipe from the database`() {
        recipes.save(pastry); recipes.save(quiche)
        shopping.createList("week", "Cette semaine", now = 1)
        shopping.addRecipe("week", quiche.id, 4.0, now = 2)
        val names = shopping.view("week", "fr")!!.groups.flatMap { it.items }.map { it.name.lowercase() }
        assertTrue("farine" in names, "$names")
    }

    @Test
    fun `changing a recipe inside one on a list clears the list's ticks`() {
        recipes.save(pastry); recipes.save(quiche)
        shopping.createList("week", "Cette semaine", now = 1)
        shopping.addRecipe("week", quiche.id, 4.0, now = 2)
        val flour = shopping.view("week", "fr")!!.groups.flatMap { it.items }.single { it.name.lowercase() == "farine" }
        shopping.setTicked("week", flour.key, true)
        assertTrue(shopping.view("week", "fr")!!.groups.flatMap { it.items }.single { it.key == flour.key }.ticked)
        recipes.replace(pastry.copy(ingredients = pastry.ingredients + IngredientLine("pate-i9", 9, "1 oeuf")))
        assertTrue(shopping.view("week", "fr")!!.groups.flatMap { it.items }.none { it.ticked })
    }

    @Test
    fun `a no is kept through saving, the Export File and sync`() {
        val refused = quiche.copy(
            ingredients = quiche.ingredients.mapIndexed { i, line ->
                if (i == 0) line.copy(notLinkedTo = "pate brisee") else line
            },
        )
        recipes.save(refused)
        assertEquals("pate brisee", recipes.find(quiche.id)!!.ingredients[0].notLinkedTo)
        val back = recipes.find(quiche.id)!!.toExport(image = null).toRecipe(imagePath = null, chapterId = null)
        assertEquals("pate brisee", back.ingredients[0].notLinkedTo)
        val words = SyncRecords.JSON.encodeToString(ExportRecipe.serializer(), recipes.find(quiche.id)!!.toExport(image = null))
        assertEquals("pate brisee", SyncRecords.JSON.decodeFromString(ExportRecipe.serializer(), words).toRecipe(imagePath = null, chapterId = null).ingredients[0].notLinkedTo)
        // A line nobody said no to is written exactly as before, so no recipe looks changed.
        val plain = SyncRecords.JSON.encodeToString(ExportRecipe.serializer(), pastry.toExport(image = null))
        assertTrue("notLinkedTo" !in plain)
    }

    @Test
    fun `the search says what a recipe needs from inside its recipes`() {
        recipes.save(pastry); recipes.save(quiche)
        val search = LibrarySearch(language = "fr")
        search.read(recipes.all())
        val hit = search.search("lardons, oeufs").hits.single { it.recipe.id == quiche.id }
        val missing = hit.missing.map { it.lowercase() }
        assertTrue("farine" in missing && "beurre" in missing, "$missing")
        assertTrue(missing.none { "pâte" in it }, "$missing")
    }

    @Test
    fun `a recipe the search has read is read again when a recipe inside it changes`() {
        recipes.save(pastry); recipes.save(quiche)
        val search = LibrarySearch(language = "fr")
        search.read(recipes.all())
        recipes.replace(pastry.copy(ingredients = listOf(IngredientLine("pate-i0", 0, "250 g de farine"), IngredientLine("pate-i1", 1, "1 citron"))))
        search.read(recipes.all())
        val missing = search.search("lardons, oeufs").hits.single { it.recipe.id == quiche.id }.missing.map { it.lowercase() }
        assertTrue("citron" in missing && "beurre" !in missing, "$missing")
    }

    private fun linksIn(vararg library: Recipe, of: Recipe) = RecipeLinks.of(library.toList() + of).linksIn(of)

    @Test
    fun `a dish named after an ingredient does not claim that ingredient`() {
        val cook = recipe("cook", "Weeknight dinner", "4 cloves garlic, minced", "1 salade", "400 g pasta", "1 red pepper, diced")
        val dishes = arrayOf(
            recipe("g", "Roasted garlic", "3 heads garlic"), recipe("s", "Grosse salade", "1 laitue"),
            recipe("p", "Fresh pasta", "300 g flour"), recipe("r", "Roasted red peppers", "4 red peppers"),
        )
        assertEquals(emptyMap(), linksIn(*dishes, of = cook))
    }

    @Test
    fun `a line that says to buy it never stands for the user's recipe`() {
        val crust = recipe("crust", "Pie crust", "250 g flour")
        val pesto = recipe("pesto", "Pesto", "1 bunch basil")
        val pie = recipe("pie", "Pie", "1 store-bought pie crust", "1 pâte brisée du commerce", "1 pot de pesto", "1 jar of pesto")
        assertEquals(emptyMap(), linksIn(crust, pesto, pastry, of = pie))
    }

    @Test
    fun `how much of a recipe is said in front of its name`() {
        val pesto = recipe("pesto", "Pesto", "1 bunch basil")
        val dough = recipe("dough", "Pizza dough", "500 g flour")
        val dish = recipe("dish", "Dish", "1 recette de pâte brisée", "2 c. à soupe de pesto", "1 batch pizza dough")
        assertEquals(mapOf("dish-i0" to pastry, "dish-i1" to pesto, "dish-i2" to dough), linksIn(pastry, pesto, dough, of = dish))
    }

    @Test
    fun `a no survives the recipe losing a word of its name`() {
        val homemade = recipe("pate", "Pâte brisée maison", "250 g de farine")
        val links = RecipeLinks.of(listOf(homemade, quiche))
        val no = links.refusal(quiche, quiche.ingredients[0])
        val refused = quiche.copy(ingredients = quiche.ingredients.mapIndexed { i, l -> if (i == 0) l.copy(notLinkedTo = no) else l })
        assertEquals(emptyMap(), RecipeLinks.of(listOf(homemade.copy(title = "Pâte brisée"), refused)).linksIn(refused))
    }

    @Test
    fun `the original is meant rather than its copy`() {
        val copy = recipe("a-copy", "Pâte brisée (copy)", "300 g de farine")
        assertEquals(pastry, linksIn(copy, pastry, of = quiche)["quiche-i0"])
    }

    @Test
    fun `a recipe with no ingredients written down does not swallow the line`() {
        val empty = recipe("pate", "Pâte brisée")
        val names = consolidate(listOf(RecipeOnList(quiche, null)), emptyList(), language = "fr", links = RecipeLinks.of(listOf(empty, quiche)))
            .flatMap { it.items }.map { it.name.lowercase() }
        assertTrue(names.any { "pâte" in it }, "$names")
    }

    private fun tickedFlour(): String {
        shopping.createList("week", "Cette semaine", now = 1)
        shopping.addRecipe("week", quiche.id, 4.0, now = 2)
        val key = shopping.view("week", "fr")!!.groups.flatMap { it.items }.first().key
        shopping.setTicked("week", key, true)
        return key
    }

    private fun anyTicked() = shopping.view("week", "fr")!!.groups.flatMap { it.items }.any { it.ticked }

    @Test
    fun `importing the recipe a listed line names clears the list's ticks`() {
        recipes.save(quiche)
        tickedFlour()
        assertTrue(anyTicked())
        recipes.saveAll(listOf(pastry))
        assertTrue(!anyTicked())
    }

    @Test
    fun `renaming a recipe out from under a listed line clears the list's ticks`() {
        recipes.save(pastry); recipes.save(quiche)
        tickedFlour()
        recipes.replace(pastry.copy(title = "Pâte sablée"))
        assertTrue(!anyTicked())
    }

    @Test
    fun `a recipe nothing on a list uses changes no ticks`() {
        recipes.save(pastry); recipes.save(quiche)
        tickedFlour()
        recipes.saveAll(listOf(recipe("soup", "Soupe", "1 poireau")))
        assertTrue(anyTicked())
    }

    @Test
    fun `walking back an edit keeps a no`() {
        recipes.save(pastry); recipes.save(quiche)
        recipes.replace(quiche.copy(ingredients = quiche.ingredients + IngredientLine("quiche-i9", 9, "1 oignon"), updatedAt = Instant.fromEpochMilliseconds(5)))
        val edited = recipes.find(quiche.id)!!
        recipes.replace(edited.copy(ingredients = edited.ingredients.mapIndexed { i, l -> if (i == 0) l.copy(notLinkedTo = "pate brisee") else l }, updatedAt = Instant.fromEpochMilliseconds(6)))
        val change = recipes.timeline(quiche.id).filterIsInstance<TimelineEvent.Changed>().first()
        recipes.walkBack(quiche.id, change.id, 7)
        assertEquals("pate brisee", recipes.find(quiche.id)!!.ingredients[0].notLinkedTo)
    }
}
