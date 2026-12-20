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
}
