package app.cuisson.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class SourceUrlKeyTest {

    @Test
    fun `the same page shared in different ways matches`() {
        val plain = sourceUrlKey("https://www.marmiton.org/recettes/recette_quiche_30283.aspx")
        assertEquals(plain, sourceUrlKey("http://marmiton.org/recettes/recette_quiche_30283.aspx"))
        assertEquals(plain, sourceUrlKey("https://www.marmiton.org/recettes/recette_quiche_30283.aspx/"))
        assertEquals(
            plain,
            sourceUrlKey("https://www.marmiton.org/recettes/recette_quiche_30283.aspx?utm_source=whatsapp"),
        )
        assertEquals(
            plain,
            sourceUrlKey("https://www.marmiton.org/recettes/recette_quiche_30283.aspx#ingredients"),
        )
    }

    @Test
    fun `different pages stay different`() {
        assertNotEquals(
            sourceUrlKey("https://www.marmiton.org/recettes/recette_quiche_30283.aspx"),
            sourceUrlKey("https://www.marmiton.org/recettes/recette_quiche_18215.aspx"),
        )
        assertNotEquals(
            sourceUrlKey("https://www.bbcgoodfood.com/recipes/classic-lasagne"),
            sourceUrlKey("https://www.bbcgoodfood.com/recipes/chicken-tikka-masala"),
        )
    }

    @Test
    fun `a recipe with no address has no key`() {
        assertNull(sourceUrlKey(null))
        assertNull(sourceUrlKey("  "))
    }

    @Test
    fun `a page named by its query is its own page`() {
        assertNotEquals(sourceUrlKey("https://example.com/recipe.php?id=12"), sourceUrlKey("https://example.com/recipe.php?id=13"))
        assertEquals(
            sourceUrlKey("https://example.com/recipe.php?id=12&lang=fr"),
            sourceUrlKey("https://www.example.com/recipe.php?utm_medium=x&lang=fr&id=12&fbclid=abc"),
        )
    }

    @Test
    fun `one video is one video however it was shared`() {
        val video = sourceUrlKey("https://www.youtube.com/watch?v=aBcDeFgHi-1")
        listOf(
            "https://youtu.be/aBcDeFgHi-1?si=xyz",
            "https://m.youtube.com/watch?app=desktop&v=aBcDeFgHi-1&t=30s",
            "https://youtube.com/shorts/aBcDeFgHi-1",
        ).forEach { assertEquals(video, sourceUrlKey(it), it) }
        assertNotEquals(video, sourceUrlKey("https://www.youtube.com/watch?v=ZZcDeFgHi-1"))
        assertNotEquals(video, sourceUrlKey("https://www.youtube.com/watch?v=abcdefghi-1"))
    }
}
