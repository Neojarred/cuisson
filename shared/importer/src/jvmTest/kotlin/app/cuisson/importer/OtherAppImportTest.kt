package app.cuisson.importer

import app.cuisson.domain.SourceKind
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Files in the shapes other apps write, taken from the source of programs that read them:
 * libpaprika, Mealie's migrations and Tandoor's integrations. Packed with Java's own zip, so
 * the unzip here is checked against somebody else's.
 */
class OtherAppImportTest {

    private val jpeg = byteArrayOf(-1, -40, -1) + ByteArray(40) { it.toByte() }

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, data) -> zip.putNextEntry(ZipEntry(name)); zip.write(data); zip.closeEntry() }
        }
        return out.toByteArray()
    }

    private fun gzip(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(text.encodeToByteArray()) }
        return out.toByteArray()
    }

    @Test
    fun `unzips what Java zips`() {
        val random = Random(7)
        listOf(
            ByteArray(0), "a".encodeToByteArray(), ByteArray(300_000) { 'x'.code.toByte() },
            random.nextBytes(200_000),
            buildString { repeat(20_000) { append("step ${it % 97} simmer gently ") } }.encodeToByteArray(),
        ).forEach { data ->
            assertContentEquals(data, Unzip.entries(zip("f" to data)).single().read())
        }
        assertEquals("crème brûlée", Unzip.gunzip(gzip("crème brûlée")).decodeToString())
    }

    @Test
    fun `a damaged file yields nothing and does not crash`() {
        val good = zip("a.json" to """{"name":"x"}""".repeat(50).encodeToByteArray())
        repeat(300) { seed ->
            val bad = good.copyOf().also { b -> repeat(3) { b[Random(seed * 3 + it).nextInt(b.size)] = seed.toByte() } }
            OtherAppImport.read(bad)
            OtherAppImport.read(good.copyOf(seed % good.size))
        }
        assertTrue(OtherAppImport.read("hello".encodeToByteArray()).isEmpty())
        assertFailsWith<UnreadableFile> { Unzip.entries("PK nonsense".encodeToByteArray()) }
    }

    @Test
    fun `paprika`() {
        val one = """{"uid":"1","name":"Daube","ingredients":"1 kg beef\n\nFor the sauce:\n2 onions","directions":"Brown the beef.\n\nSimmer for 3 hours.",
            "servings":"6 people","prep_time":"20 min","cook_time":"3 hrs","total_time":"","source":"Mamie","source_url":"https://example.com/d",
            "notes":"Better the next day","categories":["Winter","Beef"],"photo_data":"${Base64.getEncoder().encodeToString(jpeg)}","rating":5}"""
        val file = zip(
            "Daube.paprikarecipe" to gzip(one),
            "Broken.paprikarecipe" to byteArrayOf(0x1f, 0x8b.toByte(), 8, 0, 0, 0, 0, 0, 0, 0, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9),
            "Soup.paprikarecipe" to gzip(one.replace("Daube", "Soup")),
        )
        val found = OtherAppImport.read(file)
        assertEquals(listOf("Daube", "Soup"), found.map { it.draft.title })
        val daube = found.first()
        assertEquals(listOf("1 kg beef" to null, "2 onions" to "For the sauce"), daube.draft.ingredientLines.map { it.text to it.group })
        assertEquals(listOf("Brown the beef.", "Simmer for 3 hours."), daube.draft.steps.map { it.text })
        assertEquals(200, daube.draft.totalMinutes)
        assertContentEquals(jpeg, daube.picture)
        val recipe = daube.toRecipe("r", Instant.fromEpochMilliseconds(1))
        assertEquals(SourceKind.APP_IMPORT, recipe.source.kind)
        assertEquals("https://example.com/d", recipe.source.url)
        assertEquals("Better the next day", recipe.notes)
        assertEquals(listOf("Winter", "Beef"), recipe.tags)
        assertEquals(6.0, recipe.servings!!.count)
        assertEquals(false, recipe.extraction.needsReview)
    }

    @Test
    fun `mela`() {
        val one = """{"id":"x","title":"Pesto","ingredients":"# Base\n50 g basil\n30 g pine nuts","instructions":"# Make\nPound it.\nServe.",
            "yield":"4","prepTime":"15 min","cookTime":"","totalTime":"","link":"","notes":"","categories":["Quick"],"images":["${Base64.getEncoder().encodeToString(jpeg)}"]}"""
        listOf(one.encodeToByteArray(), zip("Pesto.melarecipe" to one.encodeToByteArray())).forEach { file ->
            val pesto = OtherAppImport.read(file).single()
            assertEquals(listOf("Base", "Base"), pesto.draft.ingredientLines.map { it.group })
            assertEquals(listOf("Pound it.", "Serve."), pesto.draft.steps.map { it.text })
            assertEquals(15, pesto.draft.totalMinutes)
            assertEquals(null, pesto.draft.sourceUrl)
            assertContentEquals(jpeg, pesto.picture)
        }
    }

    @Test
    fun `mealie keeps pictures in separate folders`() {
        fun recipe(name: String) = """{"name":"$name","recipe_yield":"4 servings","org_url":"https://example.com/$name","perform_time":"30 minutes",
            "recipe_ingredient":[{"title":"Dough","note":"","display":"200 g flour"},{"quantity":2,"unit":null,"food":{"name":"eggs"},"note":"beaten"}],
            "recipe_instructions":[{"title":"","text":"Mix."},{"text":"Bake."}],"tags":[{"name":"Baking","slug":"baking"}],"notes":[{"title":"","text":"Rest it"}]}"""
        val file = zip(
            "recipes/cake/cake.json" to recipe("cake").encodeToByteArray(),
            "recipes/cake/images/original.webp" to jpeg,
            "recipes/pie/pie.json" to recipe("pie").encodeToByteArray(),
        )
        val (cake, pie) = OtherAppImport.read(file)
        assertEquals(listOf("200 g flour", "2 eggs, beaten"), cake.draft.ingredientLines.map { it.text })
        assertEquals("Dough", cake.draft.ingredientLines.first().group)
        assertEquals(listOf("Mix.", "Bake."), cake.draft.steps.map { it.text })
        assertEquals("Rest it", cake.note)
        assertEquals(listOf("Baking"), cake.tags)
        assertContentEquals(jpeg, cake.picture)
        assertEquals(null, pie.picture)
    }

    @Test
    fun `nextcloud and plain schema org`() {
        val one = """{"@context":"http://schema.org","@type":"Recipe","name":"Tarte","recipeYield":6,"prepTime":"PT20M","cookTime":"PT40M","keywords":"dessert,pommes",
            "recipeIngredient":["## Pâte","250 g de farine","3 pommes"],"recipeInstructions":["Étaler.","Cuire 40 minutes."],"url":"https://example.com/t"}"""
        val file = zip("Tarte/recipe.json" to one.encodeToByteArray(), "Tarte/full.jpg" to jpeg + jpeg, "Tarte/thumb.jpg" to jpeg)
        val tarte = OtherAppImport.read(file).single()
        assertEquals("Pâte", tarte.draft.ingredientLines.first().group)
        assertEquals(60, tarte.draft.totalMinutes)
        assertEquals("6", tarte.draft.servingsText)
        assertEquals(listOf("dessert", "pommes"), tarte.tags)
        assertEquals((jpeg + jpeg).size, tarte.picture!!.size)
        assertEquals(2, OtherAppImport.read("[$one,$one]".encodeToByteArray()).size)
        val page = """<html><script type="application/ld+json">$one</script></html>"""
        assertEquals("Tarte", OtherAppImport.read(page.encodeToByteArray()).single().draft.title)
    }

    @Test
    fun `tandoor is a zip of zips`() {
        val one = """{"name":"Curry","servings":4,"servings_text":"people","working_time":15,"waiting_time":30,"source_url":null,"keywords":[{"name":"spicy"}],
            "steps":[{"name":"","instruction":"Fry.\n\nSimmer.","ingredients":[{"is_header":true,"note":"Paste"},{"food":{"name":"chilli"},"unit":null,"amount":2.0,"note":"","is_header":false},
            {"food":{"name":"coconut milk"},"unit":{"name":"ml"},"amount":400.0,"note":"tinned","is_header":false}]}]}"""
        val curry = OtherAppImport.read(zip("1.zip" to zip("recipe.json" to one.encodeToByteArray(), "image.jpg" to jpeg))).single()
        assertEquals(listOf("2 chilli", "400 ml coconut milk, tinned"), curry.draft.ingredientLines.map { it.text })
        assertEquals("Paste", curry.draft.ingredientLines.first().group)
        assertEquals(listOf("Fry.", "Simmer."), curry.draft.steps.map { it.text })
        assertEquals("4 people", curry.draft.servingsText)
        assertContentEquals(jpeg, curry.picture)
    }
}
