package app.cuisson.android

import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import app.cuisson.importer.ImportPipeline
import app.cuisson.importer.RecipeFetcher
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.get
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** A link shared while an earlier one is still loading. The last one shared is the one wanted. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class SecondShareTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val oldAsked = CountDownLatch(1)
    private val letOldAnswer = CountDownLatch(1)
    private val oldAnswered = CountDownLatch(1)
    private val threads = Executors.newCachedThreadPool()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = threads
        createContext("/old") { exchange ->
            oldAsked.countDown()
            letOldAnswer.await(20, TimeUnit.SECONDS)
            runCatching { exchange.answer("Old soup") }
            oldAnswered.countDown()
        }
        createContext("/new") { it.answer("New pie") }
        start()
    }

    private fun com.sun.net.httpserver.HttpExchange.answer(title: String) {
        val page = """<script type="application/ld+json">{"@type":"Recipe","name":"$title",
            "recipeIngredient":["2 eggs","1 onion"],"recipeInstructions":"Cook it all."}</script>""".toByteArray()
        sendResponseHeaders(200, page.size.toLong())
        responseBody.use { it.write(page) }
    }

    @After
    fun stop() {
        Cuisson.otherPipeline = null
        letOldAnswer.countDown()
        server.stop(0)
        threads.shutdownNow()
    }

    private fun share(path: String) =
        Intent(ApplicationProvider.getApplicationContext(), ImportActivity::class.java)
            .setAction(Intent.ACTION_SEND)
            .putExtra(Intent.EXTRA_TEXT, "http://127.0.0.1:${server.address.port}$path")

    private fun shows(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `no page is fetched without encryption`() {
        val address = "http://127.0.0.1:${server.address.port}/new"
        assertThrows(Exception::class.java) { runBlocking { Cuisson.pageClient().get(address) } }
        assertEquals(200, runBlocking { HttpClient(OkHttp).get(address) }.status.value)
    }

    @Test
    fun `a slow first link does not replace the second`() {
        Cuisson.otherPipeline = ImportPipeline(RecipeFetcher(HttpClient(OkHttp)))
        ActivityScenario.launch<ImportActivity>(share("/old")).use { scenario ->
            check(oldAsked.await(20, TimeUnit.SECONDS)) { "the first link was never asked for" }
            scenario.onActivity { it.deliver(share("/new")) }
            compose.waitUntil(20_000) { shows("New pie") }

            letOldAnswer.countDown()
            check(oldAnswered.await(20, TimeUnit.SECONDS))
            // Long enough for the old answer to be parsed and shown, if anything still wants it.
            runCatching { compose.waitUntil(1_500) { shows("Old soup") } }
            compose.onNodeWithText("New pie").assertExists()
        }
    }
}

/** What Android calls when a running screen is handed another share. */
private fun ImportActivity.deliver(intent: Intent) =
    androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(this, intent)
