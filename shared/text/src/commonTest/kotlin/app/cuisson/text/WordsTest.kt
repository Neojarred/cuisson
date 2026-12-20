package app.cuisson.text

import kotlin.test.Test
import kotlin.test.assertEquals

class WordsTest {
    private val english = Words.of("en")
    private val french = Words.of("fr")

    @Test
    fun `each language counts its own way`() {
        assertEquals(listOf("0 recipes", "1 recipe", "2 recipes"), listOf(0, 1, 2).map(english::recipeCount))
        assertEquals(listOf("0 recette", "1 recette", "2 recettes"), listOf(0, 1, 2).map(french::recipeCount))
        assertEquals("1 serving", english.servings("1"))
        assertEquals("1.5 portion", french.servings("1.5"))
        assertEquals("12 portions", french.servings("12"))
    }

    @Test
    fun `restoring says what happened`() {
        assertEquals("Restored. 2 added, 1 kept as a copy.", english.restored(2, 0, 1))
        assertEquals("Restauration termin\u00e9e. 2 ajout\u00e9es, 1 gard\u00e9e en copie.", french.restored(2, 0, 1))
        assertEquals("minuteur 1 h 05", french.timerFor(3900))
    }

    @Test
    fun `any other language reads English`() {
        assertEquals("Save", Words.of("de").save)
    }
}
