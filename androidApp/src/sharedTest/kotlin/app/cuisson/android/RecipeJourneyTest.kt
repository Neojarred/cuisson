package app.cuisson.android

import android.content.Intent
import app.cuisson.domain.RecipeId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class RecipeJourneyTest : ScreenTest() {

    @Test
    fun anEmptyLibrarySaysHowToFillItAndStillOffersRestore() {
        open()
        see("Nothing here yet.")
        see("Restore")
        dontSee("Export")
    }

    @Test
    fun aRecipeOpensFromTheLibraryAndScales() {
        save("a", "Onion soup")
        open()
        tap("Onion soup")
        see("2 onions")
        repeat(4) { tap("+") }
        see("4 onions")
        tap("written for 4")
        see("2 onions")
    }

    @Test
    fun theNoteYouWroteIsOnTheRecipeNotOnlyWhereYouTypedIt() {
        save("a", "Onion soup", notes = "Half the salt next time")
        open()
        tap("Onion soup")
        see("Half the salt next time")
    }

    @Test
    fun editingALineKeepsThePublishedOneAndUpdatesTheListReading() {
        save("a", "Onion soup", needsReview = true)
        open()
        tap("Onion soup")
        tap("Edit")
        type("2 onions", "5 shallots")
        see("Published as: 2 onions")
        tap("Save")
        see("5 shallots")
        val line = recipes.find(RecipeId("a"))!!.ingredients.first()
        assertEquals("2 onions", line.rawText)
        assertEquals("5 shallots", line.amendment)
        assertEquals(5.0, line.quantity?.min)
        assertFalse(recipes.find(RecipeId("a"))!!.extraction.needsReview)
    }

    @Test
    fun deletingAsksFirstThenGoesBackToTheLibrary() {
        save("a", "Onion soup")
        open()
        tap("Onion soup")
        tap("Edit")
        tap("Delete this recipe")
        see("Delete Onion soup?")
        tap("Delete")
        see("Nothing here yet.")
        assertNull(recipes.find(RecipeId("a")))
    }

    @Test
    fun filingReachesTheCookbook() {
        save("a", "Onion soup")
        recipes.createCookbook("b", "Winter", 1)
        open()
        tap("Onion soup")
        tap("File in")
        tap("Winter")
        until("filed") { recipes.find(RecipeId("a"))?.chapterId == "b-ch" }
        tap("Back")
        tap("Cookbooks")
        tap("Winter")
        see("Onion soup")
    }

    @Test
    fun openItFromAPageAlreadySavedShowsThatRecipe() {
        save("a", "Onion soup")
        open(
            Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN_RECIPE, "a")
        )
        see("2 onions")
    }

    @Test
    fun turningThePhoneKeepsYourPlace() {
        save("a", "Onion soup")
        val screen = open()
        tap("Onion soup")
        tap("Edit")
        type("2 onions", "3 onions")
        screen.recreate()
        see("3 onions")
        see("Published as: 2 onions")
    }

    @Test
    fun searchingFindsARecipeByWhatGoesInIt() {
        save("a", "Onion soup")
        save("b", "Plain rice", ingredients = listOf("200 g rice"))
        open()
        type("Search recipes and ingredients", "tomat")
        see("1 of 2")
        see("Onion soup")
        dontSee("Plain rice")
    }

}
