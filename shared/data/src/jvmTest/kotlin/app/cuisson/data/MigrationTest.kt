package app.cuisson.data

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.cuisson.data.db.CuissonDatabase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Runs the migrations against a real SQLite database.
 *
 * This exists because a schema change shipped without a migration made the app unable to
 * open on the only device that had ever held real recipes. A migration nobody has run is
 * not a migration, and the device is the wrong place to find that out.
 */
class MigrationTest {

    /** The schema as version 1 shipped it, written out so the migration has something to migrate. */
    private val version1 = """
        CREATE TABLE recipe (
            id TEXT NOT NULL PRIMARY KEY,
            title TEXT NOT NULL,
            source_kind TEXT NOT NULL,
            source_url TEXT,
            source_name TEXT,
            servings_count REAL,
            servings_unit TEXT,
            prep_minutes INTEGER,
            cook_minutes INTEGER,
            total_minutes INTEGER,
            notes TEXT,
            image_path TEXT,
            language TEXT NOT NULL DEFAULT 'en',
            extraction_tier TEXT NOT NULL,
            extraction_conf REAL NOT NULL DEFAULT 0.0,
            needs_review INTEGER NOT NULL DEFAULT 0,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL
        );
        CREATE TABLE ingredient_line (
            id TEXT NOT NULL PRIMARY KEY,
            recipe_id TEXT NOT NULL,
            position INTEGER NOT NULL,
            raw_text TEXT NOT NULL,
            group_label TEXT,
            quantity_min REAL,
            quantity_max REAL,
            unit_canonical TEXT,
            unit_system TEXT,
            unit_alt_canonical TEXT,
            unit_alt_system TEXT,
            item_text TEXT,
            preparation TEXT,
            optional INTEGER NOT NULL DEFAULT 0,
            canonical_item_id TEXT,
            parse_confidence REAL NOT NULL DEFAULT 0.0
        );
        CREATE TABLE step (
            id TEXT NOT NULL PRIMARY KEY,
            recipe_id TEXT NOT NULL,
            position INTEGER NOT NULL,
            text TEXT NOT NULL,
            duration_seconds INTEGER,
            unresolved_refs TEXT
        );
    """.trimIndent()

    private fun driver(): SqlDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)

    @Test
    fun `a version 1 database migrates without losing its recipes`() {
        val driver = driver()
        version1.split(";").map { it.trim() }.filter { it.isNotEmpty() }.forEach {
            driver.execute(null, "$it;", 0)
        }
        driver.execute(
            null,
            """
            INSERT INTO recipe (id, title, source_kind, extraction_tier, created_at, updated_at)
            VALUES ('keep-me', 'Quiche lorraine maison', 'WEB', 'STRUCTURED', 1, 1);
            """.trimIndent(),
            0,
        )

        CuissonDatabase.Schema.migrate(driver, 1L, CuissonDatabase.Schema.version)

        val database = CuissonDatabase(driver)
        val recipes = database.recipeQueries.selectAllRecipes().executeAsList()
        assertEquals(1, recipes.size, "the migration lost the recipe it was meant to preserve")
        assertEquals("Quiche lorraine maison", recipes.single().title)
        // The whole point of version 2.
        assertEquals(null, recipes.single().title_raw)
        // And of version 3: the table exists and is queryable on a migrated database.
        assertEquals(
            0,
            database.recipeQueries.selectNotesForRecipe("keep-me").executeAsList().size,
        )
    }

    /**
     * Version 7 adds the amendment columns. A migration that forgets one of them does not
     * fail here at the ALTER, it fails on the first screen that reads the column, which on
     * a phone is every screen.
     */
    @Test
    fun `a version 1 database gains somewhere to keep an edit`() {
        val driver = driver()
        version1.split(";").map { it.trim() }.filter { it.isNotEmpty() }.forEach {
            driver.execute(null, "$it;", 0)
        }
        driver.execute(
            null,
            """
            INSERT INTO recipe (id, title, source_kind, extraction_tier, created_at, updated_at)
            VALUES ('r', 'Daube', 'WEB', 'STRUCTURED', 1, 1);
            """.trimIndent(),
            0,
        )
        driver.execute(
            null,
            """
            INSERT INTO ingredient_line (id, recipe_id, position, raw_text)
            VALUES ('r-i0', 'r', 0, '2 onions');
            """.trimIndent(),
            0,
        )
        driver.execute(
            null,
            """
            INSERT INTO step (id, recipe_id, position, text)
            VALUES ('r-s0', 'r', 0, 'Brown the beef.');
            """.trimIndent(),
            0,
        )

        CuissonDatabase.Schema.migrate(driver, 1L, CuissonDatabase.Schema.version)

        val repository = RecipeRepository(CuissonDatabase(driver))
        val line = repository.ingredientsFor(app.cuisson.domain.RecipeId("r")).single()
        assertEquals("2 onions", line.rawText)
        assertEquals(null, line.amendment, "nothing was edited, so nothing is amended")
        assertEquals("2 onions", line.text)
        assertEquals(null, repository.stepsFor(app.cuisson.domain.RecipeId("r")).single().amendment)
    }

    /**
     * Version 8 adds shopping lists. Nothing is seeded, so the only thing to prove is that
     * a database which predates them ends up able to hold one.
     */
    @Test
    fun `a version 1 database can hold a shopping list`() {
        val driver = driver()
        version1.split(";").map { it.trim() }.filter { it.isNotEmpty() }.forEach {
            driver.execute(null, "$it;", 0)
        }

        CuissonDatabase.Schema.migrate(driver, 1L, CuissonDatabase.Schema.version)

        val shopping = CuissonDatabase(driver).shoppingQueries
        shopping.insertList("week", "This week", 1, 1)
        shopping.insertListRecipe("week", "keep-me", 4.0, 1)
        shopping.upsertAlias("yuzu kosho", "chilli-flakes", 1)
        assertEquals("This week", shopping.selectList("week").executeAsOne().name)
        assertEquals(1, shopping.selectListRecipes("week").executeAsList().size)
        assertEquals(1, shopping.selectAliases().executeAsList().size)
    }

    /** Version 12: the printed pages a recipe was read from. */
    @Test
    fun `a version 1 recipe can be given pages and is deleted with them`() {
        val driver = driver()
        version1.split(";").map { it.trim() }.filter { it.isNotEmpty() }.forEach { driver.execute(null, "$it;", 0) }
        driver.execute(null, "INSERT INTO recipe (id, title, source_kind, extraction_tier, created_at, updated_at) VALUES ('r', 'Daube', 'WEB', 'STRUCTURED', 1, 1);", 0)
        CuissonDatabase.Schema.migrate(driver, 1L, CuissonDatabase.Schema.version)
        val database = CuissonDatabase(driver)
        val repository = RecipeRepository(database).also { it.ensureUnfiled() }
        val id = app.cuisson.domain.RecipeId("r")
        val pages = listOf(app.cuisson.domain.PagePhoto(0, "one"), app.cuisson.domain.PagePhoto(1, "two"))
        repository.replace(repository.find(id)!!.copy(pagePhotos = pages))
        assertEquals(pages, repository.find(id)!!.pagePhotos)
        assertEquals(pages, repository.all().single().pagePhotos)
        repository.replace(repository.find(id)!!.copy(title = "Daube de ma mère"))
        repository.walkBack(id, repository.timeline(id).filterIsInstance<TimelineEvent.Changed>().single().id, 4)
        assertEquals(pages, repository.find(id)!!.pagePhotos)
        repository.delete(id)
        assertEquals(0, database.recipeQueries.selectEveryPage().executeAsList().size)
    }

    /** Version 9: tags, the Timeline, a photograph of one's own, settings. */
    @Test
    fun `a version 1 recipe can be tagged, changed, walked back and photographed`() {
        val driver = driver()
        version1.split(";").map { it.trim() }.filter { it.isNotEmpty() }.forEach {
            driver.execute(null, "$it;", 0)
        }
        driver.execute(
            null,
            """
            INSERT INTO recipe (id, title, source_kind, extraction_tier, created_at, updated_at)
            VALUES ('r', 'Daube', 'WEB', 'STRUCTURED', 1, 1);
            """.trimIndent(),
            0,
        )
        CuissonDatabase.Schema.migrate(driver, 1L, CuissonDatabase.Schema.version)

        val database = CuissonDatabase(driver)
        val repository = RecipeRepository(database).also { it.ensureUnfiled() }
        val id = app.cuisson.domain.RecipeId("r")
        repository.setTags(id, listOf("Winter", "winter", " "), 2)
        repository.setUserImage(id, "mine.jpg", 3)
        assertEquals(listOf("Winter"), repository.find(id)!!.tags)
        assertEquals("mine.jpg", repository.find(id)!!.coverPath)
        repository.replace(repository.find(id)!!.copy(title = "Daube de ma mère"))
        val change = repository.timeline(id).filterIsInstance<TimelineEvent.Changed>().single()
        repository.walkBack(id, change.id, 4)
        assertEquals("Daube", repository.find(id)!!.title)
        assertEquals(listOf("Winter"), repository.find(id)!!.tags)
        val settings = SettingsRepository(database)
        assertEquals(app.cuisson.text.MeasureSystem.METRIC, settings.measures())
        settings.setMeasures(app.cuisson.text.MeasureSystem.IMPERIAL)
        assertEquals(app.cuisson.text.MeasureSystem.IMPERIAL, settings.measures())
    }

    @Test
    fun `a fresh database is created at the current version and is queryable`() {
        val driver = driver()
        CuissonDatabase.Schema.create(driver)
        val database = CuissonDatabase(driver)
        assertEquals(0, database.recipeQueries.countRecipes().executeAsOne())
        assertTrue(CuissonDatabase.Schema.version >= 3L)
    }
}
