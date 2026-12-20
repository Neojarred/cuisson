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
import app.cuisson.domain.Step
import app.cuisson.domain.Timings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

class TimelineTest {

    private val database = CuissonDatabase(DatabaseDriverFactory().create())
    private val repo = RecipeRepository(database).also { it.ensureUnfiled() }
    private val id = RecipeId("r")
    private val daube = Recipe(
        id = id,
        title = "Daube",
        rawTitle = null,
        source = Source(SourceKind.WEB, url = "https://example.com/daube"),
        servings = Servings(6.0),
        timings = Timings(totalMinutes = 180),
        ingredients = listOf("1 kg beef", "2 onions", "1 bottle red wine").mapIndexed { i, t ->
            IngredientLine("r-i$i", i, t)
        },
        steps = listOf(Step("r-s0", 0, "Simmer for 3 hours.")),
        notes = null,
        sourceNotes = emptyList(),
        imagePath = "r.img",
        chapterId = null,
        language = "en",
        extraction = Extraction(ExtractionTier.STRUCTURED, 1f, false),
        createdAt = Instant.fromEpochMilliseconds(10),
        updatedAt = Instant.fromEpochMilliseconds(10),
    )

    private fun edit(at: Long, change: Recipe.() -> Recipe) =
        repo.replace(repo.find(id)!!.change().copy(updatedAt = Instant.fromEpochMilliseconds(at)))

    private fun Recipe.say(line: Int, text: String?) = copy(
        ingredients = ingredients.mapIndexed { i, it -> if (i == line) it.copy(amendment = text) else it }
    )

    @Test
    fun `it runs from the day it arrived, newest first`() {
        repo.save(daube)
        repo.logCook(id, 20, "c1")
        edit(30) { say(1, "3 onions") }
        repo.logCook(id, 40, "c2")
        val kinds = repo.timeline(id)
        assertEquals(listOf(40L, 30L, 20L, 10L), kinds.map { it.at })
        assertIs<TimelineEvent.Added>(kinds.last())
        assertEquals(
            listOf(Difference(Difference.Part.INGREDIENT, "2 onions", "3 onions")),
            assertIs<TimelineEvent.Changed>(kinds[1]).what,
        )
    }

    @Test
    fun `saving without changing anything is not an event`() {
        repo.save(daube)
        edit(30) { this }
        assertEquals(1, repo.timeline(id).size)
    }

    @Test
    fun `each change says only what it did`() {
        repo.save(daube)
        edit(20) { say(1, "3 onions") }
        edit(30) { copy(title = "Daube provencale", ingredients = ingredients.dropLast(1)) }
        val (second, first) = repo.timeline(id).filterIsInstance<TimelineEvent.Changed>()
        assertEquals(
            listOf(
                Difference(Difference.Part.TITLE, "Daube", "Daube provencale"),
                Difference(Difference.Part.INGREDIENT, "1 bottle red wine", null),
            ),
            second.what,
        )
        assertEquals(1, first.what.size)
    }

    @Test
    fun `walking back restores the recipe and can itself be walked back`() {
        repo.save(daube)
        repo.setUserImage(id, "mine", 11)
        edit(20) { say(1, "3 onions").copy(steps = listOf(Step("r-s0", 0, "Simmer for 3 hours.", amendment = "Simmer for 4 hours."))) }
        assertEquals(4 * 3600, repo.find(id)!!.steps.single().durationSeconds)
        val change = repo.timeline(id).first() as TimelineEvent.Changed
        repo.walkBack(id, change.id, 30)
        val back = repo.find(id)!!
        assertEquals("2 onions", back.ingredients[1].text)
        assertEquals(3 * 3600, back.steps.single().durationSeconds)
        assertEquals("mine", back.userImagePath)
        assertEquals("r.img", back.imagePath)
        repo.walkBack(id, (repo.timeline(id).first() as TimelineEvent.Changed).id, 40)
        assertEquals("3 onions", repo.find(id)!!.ingredients[1].text)
    }

    @Test
    fun `a cook entry takes a rating and a note later, or goes`() {
        repo.save(daube)
        repo.logCook(id, 20, "c1")
        repo.describeCook("c1", 9, "  Less wine ")
        val cooked = repo.timeline(id).first() as TimelineEvent.Cooked
        assertEquals(5, cooked.rating)
        assertEquals("Less wine", cooked.note)
        repo.deleteCook("c1")
        assertEquals(1, repo.timeline(id).size)
    }

    @Test
    fun `deleting a recipe takes its timeline and tags with it`() {
        repo.save(daube.copy(tags = listOf("Winter")))
        edit(20) { copy(title = "Other") }
        repo.delete(id)
        assertTrue(database.recipeQueries.selectAllChanges().executeAsList().isEmpty())
        assertTrue(database.recipeQueries.selectEveryTag().executeAsList().isEmpty())
    }

    @Test
    fun `an export file carries the timeline, the tags and both pictures`() {
        repo.save(daube.copy(tags = listOf("Winter")))
        repo.setUserImage(id, "mine", 11)
        edit(20) { copy(title = "Daube du dimanche") }
        val files = mutableMapOf("r.img" to byteArrayOf(1), "mine" to byteArrayOf(2))
        val zip = LibraryExport(database, repo).export("t", 1) { files[it] }

        val elsewhere = CuissonDatabase(DatabaseDriverFactory().create())
        val restored = RecipeRepository(elsewhere).also { it.ensureUnfiled() }
        val written = mutableMapOf<String, ByteArray>()
        LibraryExport(elsewhere, restored).restore(zip, { written[it] }) { name, bytes ->
            name.also { written[it] = bytes }
        }
        val found = restored.find(id)!!
        assertEquals(listOf("Winter"), found.tags)
        assertEquals(1, written[found.imagePath]!!.single())
        assertEquals(2, written[found.userImagePath]!!.single())
        val change = restored.timeline(id).first() as TimelineEvent.Changed
        assertEquals("Daube", change.what.single().before)
    }
}
