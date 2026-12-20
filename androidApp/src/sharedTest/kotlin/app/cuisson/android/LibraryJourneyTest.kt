package app.cuisson.android

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import app.cuisson.data.TimelineEvent
import app.cuisson.domain.RecipeId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Finding things, and what a recipe gathers once it has been lived with. */
class LibraryJourneyTest : ScreenTest() {

    private val id = RecipeId("a")

    @Test
    fun measuresFollowTheSetting() {
        save("a", "Bread", ingredients = listOf("3 cups flour"), steps = listOf("Bake at 375°F."))
        open()
        tap("Bread")
        see("380 g flour")
        see("Bake at 190°C.")
        tap("Back")
        tap("Settings")
        tap("As written")
        tap("Back")
        tap("Bread")
        see("3 cups flour")
        see("Bake at 375°F.")
    }

    @Test
    fun aSentenceIsUnderstoodAndSaidBack() {
        save("a", "Onion soup")
        save("b", "Creamy pasta", ingredients = listOf("20 cl cream", "400 g pasta"))
        open()
        type("Search recipes and ingredients", "sans crème")
        see("Without creme")
        see("Onion soup")
        dontSee("Creamy pasta")
        tap("Clear")
        type("Search recipes and ingredients", "cream, pasta, leeks")
        see("Uses 2 of 3\nNeeds nothing else")
        tap("Clear")
        type("Search recipes and ingredients", "cream, leeks")
        see("Uses 1 of 2\nAlso needs: pasta")
    }

    @Test
    fun aTagIsAddedAndNarrowsTheLibrary() {
        needsRealDialogs()
        save("a", "Onion soup")
        save("b", "Plain rice", ingredients = listOf("200 g rice"))
        open()
        tap("Onion soup")
        tap("Tags")
        type("New tags, separated by commas", "Winter, quick")
        tap("Save")
        until("tagged") { recipes.find(id)!!.tags == listOf("quick", "Winter") }
        tap("Back")
        tap("Winter")
        see("1 of 2")
        dontSee("Plain rice")
        tap("Winter")
        see("Plain rice")
    }

    @Test
    fun orderCanBeChanged() {
        save("a", "Zucchini")
        save("b", "Apple pie")
        open()
        tap("Newest first")
        tap("A to Z")
        see("A to Z")
        see("Apple pie")
    }

    @Test
    fun aChangeIsWalkedBackFromTheTimeline() {
        save("a", "Onion soup")
        open()
        tap("Onion soup")
        tap("Edit")
        type("2 onions", "5 shallots")
        tap("Save")
        tap("Timeline · 2")
        tap("Go back to before this")
        until("walked back") { recipes.find(id)!!.ingredients.first().text == "2 onions" }
        assertNull(recipes.find(id)!!.ingredients.first().amendment)
        until("and that is an event too") { recipes.timeline(id).size == 3 }
    }

    @Test
    fun aCookEntryIsRated() {
        needsRealDialogs()
        save("a", "Onion soup")
        recipes.logCook(id, 5, "c")
        open()
        tap("Onion soup")
        tap("Timeline · 2")
        tap("Rate it or add a note")
        compose.onAllNodes(hasText("4") and hasAnyAncestor(isDialog())).onFirst().performClick()
        type("How did it go?", "More thyme")
        tap("Save")
        see("Cooked · 4 out of 5")
        see("More thyme")
        assertEquals(4, recipes.timeline(id).filterIsInstance<TimelineEvent.Cooked>().single().rating)
    }

    @Test
    fun backLeavesTheTabBeforeTheApp() {
        save("a", "Onion soup")
        val screen = open()
        tap("Cookbooks")
        see("Unfiled")
        screen.onActivity { (it as MainActivity).onBackPressedDispatcher.onBackPressed() }
        see("Onion soup")
    }

    @Test
    fun aRecipeWithNoMethodCanStillBeCooked() {
        save("a", "Salad", steps = emptyList())
        open(android.content.Intent(context, CookModeActivity::class.java).putExtra("recipe", "a"))
        tap("I cooked it")
        until("recorded") { recipes.cookCount(id) == 1 }
    }
}
