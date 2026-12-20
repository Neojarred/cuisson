package app.cuisson.android

import android.content.Intent
import app.cuisson.domain.RecipeId
import org.junit.Assert.assertEquals
import org.junit.Test

class CookModeTest : ScreenTest() {

    private fun cook(id: String, factor: Double = 1.0) = open(
        Intent(context, CookModeActivity::class.java).putExtra("recipe", id).putExtra("scale", factor)
    )

    @Test
    fun fiveMoreMinutesStillHasATimer() {
        save("a", "Soup", steps = listOf("Add the greens and cook for 5 more minutes."))
        cook("a")
        see("5:00")
        see("Start")
    }

    @Test
    fun theTimerIsOnThePartOfALongStepThatNamesTheTime() {
        val recipe = save(
            "a", "Soup",
            steps = listOf(
                "Heat the oil in a large heavy pan over a medium heat until it shimmers. " +
                    "Add the onions and the garlic with a good pinch of salt and stir well. " +
                    "Cover with a tight lid and simmer gently for 15 minutes until soft. " +
                    "Take off the heat and scatter the parsley and lemon zest over the top."
            ),
        )
        val timed = cookCardsFor(recipes.find(recipe.id)!!).filter { it.durationSeconds != null }
        assertEquals(listOf(900), timed.map { it.durationSeconds })
        assertEquals(true, timed.single().text.contains("15 minutes"))
    }

    @Test
    fun ingredientsAreScaledAsTheyWereOnTheRecipe() {
        save("a", "Soup")
        cook("a", factor = 2.0)
        tap("Ingredients")
        see("4 onions")
    }

    @Test
    fun finishingWritesACookEntry() {
        save("a", "Soup")
        cook("a")
        tap("I cooked it")
        until("recorded") { recipes.cookCount(RecipeId("a")) == 1 }
    }
}
