package app.cuisson.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.cuisson.data.db.CuissonDatabase
import java.io.File

/**
 * A real device's library, from the gitignored corpus, brought up to the current schema.
 *
 * Works on a copy, so the original stays as the phone wrote it, and migrates from whatever
 * version that was. Null where there is no corpus.
 */
fun realLibrary(): CuissonDatabase? {
    val original = File("../../corpus/library.db").takeIf { it.exists() } ?: return null
    val copy = File.createTempFile("library", ".db").apply { deleteOnExit() }
    original.copyTo(copy, overwrite = true)
    val driver = JdbcSqliteDriver("jdbc:sqlite:${copy.absolutePath}")
    val version = driver.executeQuery(
        null, "PRAGMA user_version", { QueryResult.Value(if (it.next().value) it.getLong(0) else null) }, 0,
    ).value ?: error("no version")
    CuissonDatabase.Schema.migrate(driver, version, CuissonDatabase.Schema.version)
    return CuissonDatabase(driver).also {
        RecipeRepository(it).apply {
            backfillStepDurations(all = true)
            backfillIngredientParse(all = true)
        }
    }
}
