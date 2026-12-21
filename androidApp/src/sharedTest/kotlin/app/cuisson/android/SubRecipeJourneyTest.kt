package app.cuisson.android

import android.content.Intent
import app.cuisson.domain.RecipeId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SubRecipeJourneyTest : ScreenTest() {

    private fun pastryAndQuiche() {
        save("pastry", "Shortcrust pastry", ingredients = listOf("250 g flour", "125 g butter"), servings = 1.0)
        save("quiche", "Quiche", ingredients = listOf("1 shortcrust pastry", "200 g bacon"))
    }

    @Test
    fun aLineThatNamesARecipeOpensItAtTheAmountAndComesBack() {
        pastryAndQuiche()
        open()
        tap("Quiche")
        repeat(4) { tap("+") }
        see("400 g bacon")
        tap("2 shortcrust pastry")
        // Twice the quiche is twice the pastry.
        see("500 g flour")
        tap("Back")
        see("400 g bacon")
        see("Quiche")
    }

    @Test
    fun turningThePhoneInsideARecipeKeepsTheWayBack() {
        pastryAndQuiche()
        val screen = open()
        tap("Quiche")
        repeat(4) { tap("+") }
        tap("2 shortcrust pastry")
        see("500 g flour")
        screen.recreate()
        see("500 g flour")
        tap("Back")
        see("400 g bacon")
    }

    @Test
    fun notThisRecipeIsKept() {
        pastryAndQuiche()
        open()
        tap("Quiche")
        tap("Edit")
        see("Stands for your recipe Shortcrust pastry")
        tap("Not this recipe")
        see("Not linked to your recipe Shortcrust pastry")
        tap("Save")
        until("the no is saved") { recipes.find(RecipeId("quiche"))?.ingredients?.first()?.notLinkedTo != null }
        tap("Edit")
        see("Not linked to your recipe Shortcrust pastry")
        tap("Link it again")
        tap("Save")
        until("the yes is saved") { recipes.find(RecipeId("quiche"))?.ingredients?.first()?.notLinkedTo == null }
    }

    @Test
    fun cookModeMakesTheRecipeInsideFirst() {
        pastryAndQuiche()
        open(Intent(context, CookModeActivity::class.java).putExtra("recipe", "quiche").putExtra("scale", 1.0))
        see("BEFORE YOU START")
        see("Make this recipe first.")
        see("Shortcrust pastry")
        see("Open it")
    }

    @Test
    fun aRecipeCookedFromInsideAnotherGoesBackToIt() {
        pastryAndQuiche()
        open(
            Intent(context, CookModeActivity::class.java)
                .putExtra("recipe", "pastry").putExtra("scale", 2.0).putExtra("returnTo", "Quiche")
        )
        see("Back to Quiche")
        tap("Back to Quiche")
        // Not a meal of its own, so nothing goes in the record.
        assertEquals(emptyMap<RecipeId, Any>(), runBlocking { recipes.observeCookRecords().first() })
    }
}
