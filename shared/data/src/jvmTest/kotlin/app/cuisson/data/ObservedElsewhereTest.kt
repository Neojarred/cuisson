package app.cuisson.data

import app.cash.sqldelight.Query
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.cuisson.data.db.CuissonDatabase
import app.cuisson.domain.RecipeId
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.util.Collections
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Screens collect these on their own thread, and a large library read there freezes them. */
class ObservedElsewhereTest {

    @Test
    fun `nothing observed is read on the thread that asked`() {
        val threads = Collections.synchronizedList(mutableListOf<String>())
        val real = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { CuissonDatabase.Schema.create(it) }
        val watched = object : SqlDriver by real {
            override fun <R> executeQuery(
                identifier: Int?, sql: String, mapper: (SqlCursor) -> QueryResult<R>,
                parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?,
            ): QueryResult<R> {
                threads += Thread.currentThread().name
                return real.executeQuery(identifier, sql, mapper, parameters, binders)
            }

            override fun addListener(vararg queryKeys: String, listener: Query.Listener) =
                real.addListener(*queryKeys, listener = listener)
        }
        val database = CuissonDatabase(watched)
        val recipes = RecipeRepository(database).apply { ensureUnfiled(); save(rec("r1", "Soup")) }
        val shopping = ShoppingRepository(database, recipes)
        val id = RecipeId("r1")
        val book = recipes.createCookbook("k1", "Book", 1)
        val list = shopping.lists().firstOrNull()?.id ?: "none"

        val observed: Map<String, () -> Flow<Any?>> = mapOf(
            "library" to { recipes.observeAll() },
            "cookbooks" to { recipes.observeCookbooks() },
            "chapters" to { recipes.observeChapters(book.id) },
            "cook record" to { recipes.observeCookRecord(id) },
            "cook records" to { recipes.observeCookRecords() },
            "Timeline" to { recipes.observeTimeline(id) },
            "lists" to { shopping.observeLists() },
            "list" to { shopping.observeList(list, "en") },
            "measures" to { SettingsRepository(database).observeMeasures() },
        )
        val screen = Executors.newSingleThreadExecutor { Thread(it, "screen") }.asCoroutineDispatcher()
        val onScreen = screen.use {
            observed.filter { (_, flow) ->
                threads.clear()
                runBlocking { withContext(screen) { flow().first() } }
                assertTrue(threads.isNotEmpty())
                threads.any { "screen" in it }
            }.keys
        }
        assertEquals(emptySet(), onScreen)
    }
}
