package app.cuisson.android

import android.app.Activity
import android.content.Intent
import app.cuisson.domain.RecipeId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadOnlyTest : ScreenTest() {

    private val notice = "Your seven-day trial is over"

    /** Becomes an app bought from the shop whose Trial began [days] ago. */
    private fun trialStarted(days: Int) {
        // Opened as a build from source first, which notes no beginning of its own.
        Cuisson.sold = false
        recipes
        Cuisson.sold = true
        Cuisson.trial(context).begin(System.currentTimeMillis() - days * 24 * 60 * 60 * 1000L)
    }

    @After
    fun notSold() {
        Cuisson.sold = BuildConfig.SOLD
    }

    private fun refuses(button: String) {
        tap(button)
        see(notice, substring = true)
        tap("Close")
        dontSee(notice, substring = true)
    }

    @Test
    fun everythingIsThereToReadAndNothingCanBeChanged() {
        trialStarted(8)
        save("a", "Onion soup")
        open()
        see("Cuisson is read-only")
        refuses("Import")
        refuses("Restore")
        tap("Onion soup")
        see("2 onions")
        listOf("Edit", "Add to list", "File in", "Tags", "Your photo").forEach { refuses(it) }
        tap("Share")
        see("As text")
        tap("Cancel")
        tap("Back")
        tap("Cookbooks")
        refuses("New")
        tap("Shopping")
        refuses("New list")
        assertEquals(emptyList<String>(), shopping.lists().map { it.name })
    }

    @Test
    fun aListMadeBeforeCanBeTickedOffAndNotChanged() {
        trialStarted(8)
        save("a", "Onion soup")
        shopping.createList("l", "Saturday", 1)
        shopping.addRecipe("l", RecipeId("a"), 4.0, 1)
        open()
        tap("Shopping")
        see("Saturday")
        refuses("Remove")
        assertEquals(1, shopping.lists().single().recipeCount)
    }

    @Test
    fun cookingWorksAndAddsNothingToTheRecord() {
        trialStarted(8)
        save("a", "Onion soup")
        lateinit var cooking: Activity
        open(Intent(context, CookModeActivity::class.java).putExtra("recipe", "a"))
            .onActivity { cooking = it }
        tap("I cooked it")
        until("Cook Mode closed") { cooking.isFinishing }
        assertEquals(0, recipes.cookCount(RecipeId("a")))
    }

    @Test
    fun aSharedRecipeIsToldToo() {
        trialStarted(8)
        open(
            Intent(context, ImportActivity::class.java).setAction(Intent.ACTION_SEND)
                .putExtra(Intent.EXTRA_TEXT, "Eggs\n2 eggs\n10 g butter\nFry them.")
        )
        see(notice, substring = true)
        assertEquals(0L, recipes.count())
    }

    @Test
    fun theTrialItselfHoldsNothingBack() {
        trialStarted(5)
        save("a", "Onion soup")
        open()
        tap("Settings")
        see("2 days left in your trial.")
        tap("Back")
        tap("Onion soup")
        tap("Edit")
        see("Save")
    }
}
