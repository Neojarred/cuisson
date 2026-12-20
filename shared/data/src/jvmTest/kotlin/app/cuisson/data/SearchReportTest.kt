package app.cuisson.data

import kotlin.test.Test

/** What a real library answers to the searches a person would type. Read it. */
class SearchReportTest {
    @Test
    fun `report searches over a real library`() {
        val recipes = realLibrary()?.let { RecipeRepository(it).all() } ?: return
        val search = LibrarySearch().also { it.read(recipes) }
        listOf(
            "poulet", "chicken", "tomato", "tomate", "oignon", "quick", "rapide sans viande",
            "beef under 1 hour", "soup without cream", "lasagna", "lasange", "cookeis", "chocolat",
            "beef, tomato, onion", "poulet, riz, coco", "lentils, tomatoes, carrots",
            "something with eggs", "never cooked", "moins de 30 minutes", "chicken without coconut",
        ).forEach { query ->
            val found = search.search(query)
            println("SEARCH  $query  ${found.meaning}")
            found.hits.take(6).forEach {
                println("SEARCH      ${it.matched ?: " "} ${it.recipe.title} (${it.recipe.timings.totalMinutes}) ${it.missing}")
            }
            if (found.hits.size > 6) println("SEARCH      and ${found.hits.size - 6} more")
        }
        val began = System.nanoTime()
        repeat(50) { search.search("chiken withot creme") }
        println("SEARCH  ${(System.nanoTime() - began) / 50_000_000.0} ms for a misspelled search")
        val many = LibrarySearch()
        val thousand = (0 until 40).flatMap { n ->
            recipes.map { it.copy(id = app.cuisson.domain.RecipeId("${it.id.value}$n")) }
        }
        val read = System.nanoTime()
        many.read(thousand)
        println("SEARCH  ${(System.nanoTime() - read) / 1_000_000} ms to read ${thousand.size} recipes")
        val one = System.nanoTime()
        many.search("chiken withot creme")
        println("SEARCH  ${(System.nanoTime() - one) / 1_000_000} ms to search them")
    }
}
