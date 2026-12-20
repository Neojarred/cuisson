package app.cuisson.android

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.IdlingPolicies
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ApplicationProvider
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
import org.junit.After
import org.junit.Before
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit
import kotlin.time.Instant

/**
 * Drives the real activities, against a real database, from what is written on the screen.
 *
 * Three features have shipped here written, tested and unreachable: the filing dialog, the
 * step timers and deleting a cookbook. A test that taps its way to a feature cannot pass
 * while no screen leads there, which is the whole reason these exist beside the tests of the
 * shared code.
 *
 * What they cannot see is how anything looks. A label squeezed to nothing is still on the
 * screen as far as a test knows.
 */
@RunWith(AndroidJUnit4::class)
abstract class ScreenTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    protected val context: Context get() = ApplicationProvider.getApplicationContext()
    protected val recipes get() = Cuisson.repository(context)
    protected val shopping get() = Cuisson.shopping(context)

    private var scenario: ActivityScenario<*>? = null

    @Before
    fun freshLibrary() {
        Cuisson.forget()
        context.deleteDatabase("cuisson.db")
        IdlingPolicies.setMasterPolicyTimeout(8, TimeUnit.SECONDS)
    }

    @After
    fun closeScreen() {
        scenario?.close()
    }

    protected fun open(intent: Intent = Intent(context, MainActivity::class.java)): ActivityScenario<*> =
        ActivityScenario.launch<MainActivity>(intent).also { scenario = it }

    protected fun save(
        id: String,
        title: String,
        ingredients: List<String> = listOf("2 onions", "400 g tomatoes"),
        steps: List<String> = listOf("Cook for 20 minutes."),
        servings: Double? = 4.0,
        url: String? = null,
        notes: String? = null,
        needsReview: Boolean = false,
    ): Recipe = Recipe(
        id = RecipeId(id),
        title = title,
        rawTitle = title,
        source = Source(if (url == null) SourceKind.MANUAL else SourceKind.WEB, url),
        servings = servings?.let { Servings(it) },
        timings = Timings(totalMinutes = 30),
        ingredients = ingredients.mapIndexed { i, text -> IngredientLine("$id-i$i", i, text) },
        steps = steps.mapIndexed { i, text -> Step("$id-s$i", i, text) },
        notes = notes,
        sourceNotes = emptyList(),
        imagePath = null,
        chapterId = null,
        language = "en",
        extraction = Extraction(ExtractionTier.STRUCTURED, 1f, needsReview),
        createdAt = Instant.fromEpochMilliseconds(1),
        updatedAt = Instant.fromEpochMilliseconds(1),
    ).also { recipes.save(it) }

    /** Waits for [text], scrolling a long screen to it when it is not composed yet. */
    protected fun see(text: String, substring: Boolean = false) {
        until("'$text' on the screen") { present(text, substring) || scrolledTo(text, substring) }
    }

    protected fun tap(text: String, substring: Boolean = false) {
        see(text, substring)
        val node = compose.onAllNodesWithText(text, substring).onFirst()
        runCatching { node.performScrollTo() }
        node.performClick()
        settle()
    }

    protected fun dontSee(text: String, substring: Boolean = false) {
        until("'$text' gone") { !present(text, substring) }
    }

    /**
     * Types into the field whose label, placeholder or current text is [field].
     */
    protected fun type(field: String, text: String) {
        see(field)
        compose.onAllNodes(hasSetTextAction() and hasText(field)).onFirst()
            .performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(text)) }
        settle()
    }

    /**
     * Skips a journey on the JVM. A text field inside a dialog resizes its window without end
     * under Robolectric, so those run on the emulator only. On a device the same dialog draws
     * twice a second, which is the cursor blinking.
     */
    protected fun needsRealDialogs() =
        assumeTrue("dialogs with a text field need a device", Build.FINGERPRINT != "robolectric")

    protected fun until(what: String, check: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000
        while (!check()) {
            kotlin.check(System.nanoTime() < deadline) { "Never happened: $what" }
            settle()
            // Writes go through Dispatchers.IO, which no test clock moves.
            Thread.sleep(10)
        }
    }

    private fun settle() {
        compose.waitForIdle()
    }

    private fun present(text: String, substring: Boolean): Boolean =
        compose.onAllNodesWithText(text, substring).fetchSemanticsNodes(false).isNotEmpty()

    private fun scrolledTo(text: String, substring: Boolean): Boolean {
        val scrollers = compose.onAllNodes(hasScrollToNodeAction() and LISTS)
        return (0 until scrollers.fetchSemanticsNodes(false).size).any { index ->
            runCatching { scrollers[index].performScrollToNode(hasText(text, substring)) }.isSuccess
        }
    }

    private companion object {
        val LISTS = SemanticsMatcher("scrolls vertically") {
            it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null &&
                it.config.getOrNull(SemanticsActions.ScrollToIndex) != null
        }
    }
}
