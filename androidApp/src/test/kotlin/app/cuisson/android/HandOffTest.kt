package app.cuisson.android

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** What Cuisson asks other apps to do. Only Robolectric can look at the request itself. */
class HandOffTest : ScreenTest() {

    @Test
    fun `the original page is one tap away`() {
        save("a", "Onion soup", url = "https://www.example.com/soup")
        open()
        tap("Onion soup")
        tap("example.com")
        val sent = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, sent.action)
        assertEquals("https://www.example.com/soup", sent.dataString)
    }

    @Test
    fun `an export is offered as a cuisson file`() {
        save("a", "Onion soup")
        open()
        tap("Export")
        val sent = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, sent.action)
        // application/zip makes Android append .zip to the name.
        assertEquals("application/octet-stream", sent.type)
        assertTrue(sent.getStringExtra(Intent.EXTRA_TITLE)!!.endsWith(".cuisson"))
    }

    @Test
    fun `the library can be saved as text files`() {
        save("a", "Onion soup")
        open()
        tap("Settings")
        tap("Save as Markdown")
        val sent = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, sent.action)
        assertEquals("application/zip", sent.type)
    }

    /** What the app being shared with is handed, inside Android's own chooser. */
    @Suppress("DEPRECATION")
    private fun shared(): Intent {
        until("something shared") {
            shadowOf(RuntimeEnvironment.getApplication()).peekNextStartedActivity() != null
        }
        return shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
            .getParcelableExtra(Intent.EXTRA_INTENT)!!
    }

    @Test
    fun `a recipe is shared as the words on the screen`() {
        save("a", "Onion soup", url = "https://www.example.com/soup", notes = "mine alone")
        open()
        tap("Onion soup")
        repeat(4) { tap("+") }
        tap("Share")
        tap("As text")
        val text = shared().getStringExtra(Intent.EXTRA_TEXT)!!
        assertTrue(text, "- 4 onions" in text && "https://www.example.com/soup" in text)
        assertTrue("mine alone" !in text)
    }

    private fun file(name: String, text: String): android.net.Uri =
        android.net.Uri.parse("content://elsewhere/$name").also {
            shadowOf(context.contentResolver)
                .registerInputStreamSupplier(it) { text.byteInputStream() }
        }

    private fun mela(title: String, link: String = "") =
        """{"title":"$title","ingredients":"50 g basil","instructions":"Pound it.","link":"$link","notes":"Less garlic","categories":["Quick"]}"""

    @Test
    fun `recipes from another app are chosen and then saved`() {
        save("a", "Onion soup", url = "https://www.example.com/soup")
        val uri = file("x.json", "[${mela("Pesto")},${mela("Soup again", "https://example.com/soup")},${mela("Salad")}]")
        val screen = open(
            Intent(context, ImportActivity::class.java).setAction(Intent.ACTION_SEND)
                .putExtra(Intent.EXTRA_STREAM, uri)
        )
        see("3 recipes in this file")
        see("Already in Cuisson")
        screen.recreate()
        see("Save 2")
        tap("Salad")
        tap("Save 1")
        until("saved") { recipes.count() == 2L }
        val pesto = recipes.all().single { it.title == "Pesto" }
        assertEquals("Less garlic", pesto.notes)
        assertEquals(listOf("Quick"), pesto.tags)
        assertEquals("unfiled-ch", pesto.chapterId)
    }

    @Test
    fun `restore hands another app's file to the import screen`() {
        val uri = file("y.json", mela("Pesto"))
        open(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(uri))
        tap("Add")
        until("handed over") { shadowOf(RuntimeEnvironment.getApplication()).peekNextStartedActivity() != null }
        val sent = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertEquals(ImportActivity::class.java.name, sent.component!!.className)
        assertEquals(uri, sent.data)
    }

    @Test
    fun `a file with no recipe in it says so`() {
        open(
            Intent(context, ImportActivity::class.java).setAction(Intent.ACTION_VIEW)
                .setData(file("z", "nothing here"))
        )
        see("There is no recipe in that file", substring = true)
    }

    @Test
    @Suppress("DEPRECATION")
    fun `a recipe is sent as a file another Cuisson opens`() {
        save("a", "Onion / soup")
        val screen = open()
        tap("Onion / soup")
        tap("Share")
        tap("For another Cuisson")
        val uri = shared().getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM)!!
        assertEquals("Onion soup.cuisson", uri.lastPathSegment)
        val bytes = context.contentResolver.openInputStream(uri)!!.readBytes()
        screen.close()

        Cuisson.forget()
        context.deleteDatabase("cuisson.db")
        shadowOf(context.contentResolver).registerInputStream(uri, bytes.inputStream())
        open(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(uri))
        see("Add these recipes?")
        tap("Add")
        see("2 onions")
    }
}
