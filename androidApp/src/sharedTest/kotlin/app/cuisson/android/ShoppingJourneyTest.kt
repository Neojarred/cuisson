package app.cuisson.android

import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import app.cuisson.domain.RecipeId
import org.junit.Assert.assertEquals
import org.junit.Test

class ShoppingJourneyTest : ScreenTest() {

    private val list get() = shopping.lists().single()
    private val items get() = shopping.view(list.id, "en")!!.groups.flatMap { it.items }

    @Test
    fun fromARecipeThroughANewListToTheShop() {
        needsRealDialogs()
        save("a", "Onion soup")
        open()
        tap("Onion soup")
        repeat(4) { tap("+") }
        tap("Add to list")
        see("At 8 servings.")
        tap("New list")
        type("Name", "Saturday")
        tap("Create")
        until("on the list") { shopping.lists().singleOrNull()?.recipeCount == 1 }
        tap("Back")
        tap("Shopping")
        see("Saturday")
        see("Onion")
        see("800 g")
        assertEquals("4", items.first { it.key == "onion" }.amount)
    }

    @Test
    fun addingTheSameRecipeAgainSetsItsServings() {
        save("a", "Onion soup")
        shopping.createList("l", "Saturday", 1)
        shopping.addRecipe("l", RecipeId("a"), 4.0, 1)
        open()
        tap("Onion soup")
        repeat(2) { tap("+") }
        tap("Add to list")
        tap("Saturday")
        until("servings set") {
            shopping.view("l", "en")!!.recipes.singleOrNull()?.servings == 6.0
        }
    }

    @Test
    fun tickingStrikesThroughAndAnyChangeToTheListClearsIt() {
        save("a", "Onion soup")
        shopping.createList("l", "Saturday", 1)
        shopping.addRecipe("l", RecipeId("a"), 4.0, 1)
        open()
        tap("Shopping")
        see("Onion")
        compose.onAllNodes(isToggleable()).onFirst().performClick()
        until("ticked") { items.count { it.ticked } == 1 }
        type("Add something yourself", "bin bags")
        tap("Add")
        see("Bin bags")
        until("unticked") { items.none { it.ticked } }
    }

    @Test
    fun hidingWhatIsInTheBasket() {
        save("a", "Onion soup", ingredients = listOf("2 onions"))
        shopping.createList("l", "Saturday", 1)
        shopping.addRecipe("l", RecipeId("a"), 4.0, 1)
        shopping.setTicked("l", "onion", true)
        open()
        tap("Shopping")
        see("Onion")
        tap("Hide what I've got")
        dontSee("Onion")
        tap("Show all")
        see("Onion")
    }

    @Test
    fun anItemShowsItsWorkingAndTakesAnAmountByHand() {
        needsRealDialogs()
        save("a", "Onion soup")
        shopping.createList("l", "Saturday", 1)
        shopping.addRecipe("l", RecipeId("a"), 4.0, 1)
        open()
        tap("Shopping")
        tap("Onion")
        see("Onion soup · 4 servings")
        tap("Amount")
        type("2", "1 net")
        tap("Save")
        see("1 net · set by you")
        see("The recipes add up to 2.")
    }

    @Test
    fun aListIsArchivedBroughtBackAndDeleted() {
        shopping.createList("l", "Saturday", 1)
        open()
        tap("Shopping")
        tap("Archive")
        see("No shopping list yet", substring = true)
        tap("Archived lists")
        tap("Bring back")
        see("Saturday")
        tap("Delete")
        see("Delete Saturday?")
        compose.onAllNodes(
            androidx.compose.ui.test.hasText("Delete") and
                androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.isDialog())
        ).onFirst().performClick()
        until("gone") { shopping.lists().isEmpty() }
    }
}
