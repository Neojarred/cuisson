package app.cuisson.android

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import app.cuisson.domain.PagePhoto
import app.cuisson.domain.SourceKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** A photographed page, from the share sheet to the recipe and back to the photograph. */
class PageJourneyTest : ScreenTest() {

    @After
    fun clear() { File(context.cacheDir, "pages").deleteRecursively() }

    /** A page typeset on the spot, so nobody's cookbook is in the repository. */
    private fun photo(name: String, vararg lines: Pair<Float, String>): Uri {
        val page = Bitmap.createBitmap(1500, 2000, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(page).apply { drawColor(Color.rgb(250, 247, 240)); rotate(2f) }
        var y = 220f
        lines.forEach { (size, text) ->
            y += size * 1.7f
            canvas.drawText(text, 150f, y, Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; color = Color.BLACK })
        }
        val file = File(context.cacheDir, name)
        file.outputStream().use { page.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return Uri.fromFile(file)
    }

    private fun share(vararg photos: Uri) = open(
        Intent(context, ImportActivity::class.java).setType("image/jpeg").apply {
            if (photos.size == 1) setAction(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, photos.single())
            else setAction(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(*photos))
        }
    )

    /** Robolectric neither decodes a photo nor runs the engine that reads one. */
    private fun needsAPhone() = assumeTrue(Build.FINGERPRINT != "robolectric")

    @Test
    fun twoSharedPhotosBecomeOneRecipeThatKeepsItsPages() {
        needsAPhone()
        val one = photo("one.jpg", 90f to "Gratin de courgettes", 44f to "Pour 4 personnes", 52f to "Ingrédients", 44f to "1 kg de courgettes", 44f to "3 œufs", 44f to "½ bouquet de ciboulette")
        val two = photo("two.jpg", 52f to "Préparation", 44f to "Coupez les courgettes en rondelles.", 44f to "Enfournez pour 35 minutes.")
        share(one, two)
        see("Page 2")
        tap("Read the recipe")
        see("Gratin de courgettes")
        see("Enfournez pour 35 minutes.", substring = true)
        tap("Save")
        until("saved") { recipes.count() == 1L }

        val saved = recipes.all().single()
        assertEquals(listOf("1 kg de courgettes", "3 œufs", "½ bouquet de ciboulette"), saved.ingredients.map { it.text })
        assertEquals(SourceKind.PHOTO, saved.source.kind)
        assertEquals(listOf(0, 1), saved.pagePhotos.map { it.position })
        saved.pagePhotos.forEach { assertTrue(File(it.path).length() > 1000) }
        assertNull("the page is not the picture of the dish", saved.coverPath)
        until("the copies are gone") { File(context.cacheDir, "pages").listFiles().orEmpty().isEmpty() }
    }

    @Test
    fun pagesCanBePutInOrderAndTakenOut() {
        needsAPhone()
        val screen = share(photo("one.jpg", 60f to "one"), photo("two.jpg", 60f to "two"), photo("three.jpg", 60f to "three"))
        see("Page 3")
        tap("Move up")
        tap("Remove")
        dontSee("Page 3")
        see("Page 2")
        // The camera often takes our place in memory, so coming back has to find them again.
        screen.recreate()
        see("Page 2")
    }

    @Test
    fun turningThePhoneAnywhereLosesNothingAndSavesOnce() {
        needsAPhone()
        val screen = share(*Array(3) { photo("p$it.jpg", 90f to "Gratin $it", 52f to "Ingrédients", 44f to "3 œufs", 44f to "250 g de farine") })
        screen.recreate()
        see("Page 3")
        tap("Read the recipe")
        screen.recreate()
        see("Save")
        screen.recreate()
        tap("Save")
        runCatching { screen.recreate() }
        until("saved") { recipes.count() == 1L }
        assertEquals(3, recipes.all().single().pagePhotos.size)
        until("the copies are gone") { File(context.cacheDir, "pages").listFiles().orEmpty().isEmpty() }
        assertEquals(1L, recipes.count())
    }

    @Test
    fun oneImportDoesNotTouchThePhotosOfAnother() {
        needsAPhone()
        share(photo("one.jpg", 90f to "Gratin", 52f to "Ingrédients", 44f to "3 œufs"))
        see("Page 1")
        val before = File(context.cacheDir, "pages").walk().filter { it.isFile }.toList()
        assertEquals(1, before.size)
        // The one a share from the gallery would open beside it. A test can only show one at a time.
        val other = PageImport(context.applicationContext as android.app.Application)
        val second = photo("two.jpg", 90f to "Tarte")
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync { other.add(listOf(second)) }
        until("copied") { (other.state as? ImportState.Pages)?.let { !it.adding && it.paths.size == 1 } == true }
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync { other.drop() }
        assertTrue(before.single().isFile)
        assertEquals(1, File(context.cacheDir, "pages").walk().count { it.isFile })
    }

    @Test
    fun photosThatDoNotGoInAreCounted() {
        needsAPhone()
        val broken = File(context.cacheDir, "broken.jpg").apply { writeText("not a photo") }
        share(*Array(10) { photo("p$it.jpg", 60f to "$it") }, Uri.fromFile(broken))
        see("The other photos were left out.", substring = true)
        see("Page 10")
        dontSee("Photograph the next page")
    }

    @Test
    fun aPhotoWithNothingOnItSaysSo() {
        needsAPhone()
        share(photo("blank.jpg"))
        see("Page 1")
        tap("Read the recipe")
        see("No text could be read in the photo.", substring = true)
    }

    @Test
    fun theImportScreenOffersThePage() {
        open(Intent(context, ImportActivity::class.java))
        see("Take a photo of a cookbook page")
        see("Choose photos of a cookbook page")
    }

    @Test
    fun thePageIsOneTapFromTheRecipeAndCanBeDeleted() {
        val file = File(context.filesDir, "images").apply { mkdirs() }.resolve("r-page0.img")
        File(photo("one.jpg", 60f to "Gratin").path!!).copyTo(file, overwrite = true)
        recipes.save(save("r", "Gratin").copy(pagePhotos = listOf(PagePhoto(0, file.path))))
        open()
        tap("Gratin")
        tap("See the page")
        tap("Delete the photos")
        see("The recipe stays.", substring = true)
        tap("Delete")
        until("deleted") { recipes.all().single().pagePhotos.isEmpty() }
        until("the file too") { !file.exists() }
        dontSee("See the page")
        assertEquals(1L, recipes.count())
    }
}
