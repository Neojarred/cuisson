package app.cuisson.android

import android.content.Context
import app.cuisson.data.Access
import app.cuisson.data.DatabaseDriverFactory
import app.cuisson.data.LibraryExport
import app.cuisson.data.LibrarySync
import app.cuisson.data.RecipeRepository
import app.cuisson.data.SettingsRepository
import app.cuisson.data.ShoppingRepository
import app.cuisson.data.Trial
import app.cuisson.data.db.CuissonDatabase
import app.cuisson.importer.ImportPipeline
import app.cuisson.importer.RecipeFetcher
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.ConnectionSpec

/**
 * The application's few long-lived objects.
 *
 * There is no dependency injection framework here on purpose. Nothing in this app talks
 * to a network service of ours or needs swapping out at runtime, so a couple of lazily
 * built singletons say what is going on more clearly than a graph would.
 */
object Cuisson {

    private var database: CuissonDatabase? = null

    fun repository(context: Context): RecipeRepository {
        val existing = database
        val db = existing ?: CuissonDatabase(
            DatabaseDriverFactory(context.applicationContext).create()
        ).also { database = it }
        val repository = RecipeRepository(db)
        // Here rather than in MainActivity, because a share on a fresh install reaches
        // ImportActivity first and would otherwise save a recipe with nowhere to live.
        if (existing == null) {
            repository.ensureUnfiled()
            Trial(db, sold).begin(System.currentTimeMillis())
        }
        return repository
    }

    /** Tests run many libraries in one process, and each has to start from its own. */
    internal fun forget() {
        database = null
    }

    fun settings(context: Context): SettingsRepository {
        repository(context)
        return SettingsRepository(database!!)
    }

    /** Whether this is the build the shop sells. Tests turn it on. */
    internal var sold = BuildConfig.SOLD

    fun trial(context: Context): Trial {
        repository(context)
        return Trial(database!!, sold)
    }

    fun mayWrite(context: Context): Boolean =
        trial(context).access(System.currentTimeMillis()) != Access.READ_ONLY

    fun exports(context: Context): LibraryExport {
        val recipes = repository(context)
        return LibraryExport(database!!, recipes)
    }

    fun sync(context: Context): LibrarySync {
        val recipes = repository(context)
        return LibrarySync(database!!, recipes, ImageStore(context)) { it == Syncing.editing }
    }

    fun shopping(context: Context): ShoppingRepository {
        val recipes = repository(context)
        return ShoppingRepository(database!!, recipes)
    }

    /**
     * Fetches recipe pages and their pictures, and never unencrypted. Android used to see to
     * that by itself, and cannot any more now that a NAS at home may be reached over plain http.
     */
    internal fun pageClient() = HttpClient(OkHttp) {
        engine { config { connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.COMPATIBLE_TLS)) } }
    }

    /** Set by tests on a computer, where the engine that reads pages does not run. */
    internal var otherPageReading: ((Context) -> PageReading)? = null

    fun pageReading(context: Context): PageReading = otherPageReading?.invoke(context) ?: PageReading(context)

    private val usualPipeline by lazy { ImportPipeline(RecipeFetcher(pageClient())) }

    /** Set by tests that serve their own pages. */
    internal var otherPipeline: ImportPipeline? = null

    val importPipeline: ImportPipeline get() = otherPipeline ?: usualPipeline

    /**
     * For work that must outlive the screen that started it.
     *
     * Downloading a recipe's picture belongs here rather than in an activity's scope: the
     * user presses Save and the screen closes immediately, and tying the download to that
     * screen cancels it the moment it starts.
     */
    val background: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}
