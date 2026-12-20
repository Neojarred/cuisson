package app.cuisson.android

import android.content.Intent
import app.cuisson.domain.SourceKind
import org.junit.Assert.assertEquals
import org.junit.Test

class ImportJourneyTest : ScreenTest() {

    @Test
    fun aRecipeTypedByHandIsReadReviewedAndSaved() {
        open(Intent(context, ImportActivity::class.java))
        tap("Paste or type the recipe instead")
        type("Title", "Crêpes de mamie")
        type("Ingredients and method", "250 g de farine\n3 oeufs\n50 cl de lait\n\nMélanger, puis laisser reposer une heure.")
        tap("Continue")
        see("3 oeufs")
        tap("Save")
        until("saved") { recipes.count() == 1L }
        val saved = recipes.all().single()
        assertEquals("Crêpes de mamie", saved.title)
        assertEquals(3, saved.ingredients.size)
        assertEquals(3600, saved.steps.single().durationSeconds)
        assertEquals("unfiled-ch", saved.chapterId)
        assertEquals(true, saved.source.kind != SourceKind.WEB)
    }

    @Test
    fun halfATypedRecipeSurvivesTurningThePhone() {
        val screen = open(Intent(context, ImportActivity::class.java))
        tap("Paste or type the recipe instead")
        type("Title", "Crêpes de mamie")
        screen.recreate()
        see("Crêpes de mamie")
    }
}
