package app.cuisson.android

import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import app.cuisson.data.RemoteFile
import app.cuisson.data.SyncException
import app.cuisson.data.SyncFolder
import app.cuisson.data.SyncProblem
import app.cuisson.domain.RecipeId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class SyncJourneyTest : ScreenTest() {

    /** A NAS that is a map. */
    private class PretendNas(private val password: String = "secret") {
        val files = ConcurrentHashMap<String, ByteArray>()
        private val folders = ConcurrentHashMap.newKeySet<String>()

        @Volatile
        var problem: SyncProblem? = null

        /** Held shut while a test does something in the middle of an exchange. */
        @Volatile
        var gate = CountDownLatch(0)

        /** Signs its own certificate, and lets nobody in who has not accepted it. */
        @Volatile
        var certificate: String? = null

        val reachedAt = ConcurrentHashMap.newKeySet<String>()

        fun reachedWith(nas: Nas, connection: NasConnection) = object : SyncFolder {
            private fun knock() {
                gate.await(20, TimeUnit.SECONDS)
                if (certificate != null && nas.certificate != certificate) {
                    connection.refused = certificate
                    throw SyncException(SyncProblem.UNTRUSTED, "pretend")
                }
                reachedAt += nas.address
                problem?.let { throw SyncException(it, "pretend") }
                if (nas.password != password) throw SyncException(SyncProblem.REFUSED, "pretend")
            }

            override suspend fun list(path: String): List<RemoteFile>? {
                knock()
                if (path !in folders) return null
                return files.filterKeys { it.substringBeforeLast('/') == path }
                    .map { (name, bytes) -> RemoteFile(name.substringAfterLast('/'), bytes.size.toLong(), false) } +
                    folders.filter { it.substringBeforeLast('/', "") == path }
                        .map { RemoteFile(it.substringAfterLast('/'), null, true) }
            }

            override suspend fun read(path: String): ByteArray? { knock(); return files[path] }
            override suspend fun write(path: String, bytes: ByteArray) { knock(); files[path] = bytes }
            override suspend fun delete(path: String) { knock(); files.remove(path) }
            override suspend fun makeFolder(path: String) { knock(); folders += path }
        }
    }

    private val nas = PretendNas()
    private val reach = Syncing.reach

    @Before
    fun pretend() {
        if (!Syncing.mayReachHome(context)) {
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .grantRuntimePermission(context.packageName, Syncing.LOCAL_NETWORK)
        }
        Syncing.stop(context)
        Syncing.reach = nas::reachedWith
        // The JVM has no key store. On a device the real one is used.
        if (Build.FINGERPRINT == "robolectric") Syncing.sealer = object : Sealer {
            override fun seal(plain: ByteArray) = plain.reversedArray()
            override fun open(sealed: ByteArray) = sealed.reversedArray()
        }
    }

    @After
    fun stop() {
        Syncing.stop(context)
        Syncing.reach = reach
        Syncing.sealer = KeystoreSealer
    }

    private fun connect(password: String = "secret") {
        type("Address of the folder", "https://nas:5006/recipes")
        type("User name", "me")
        type("Password", password)
        tap("Connect")
    }

    @Test
    fun recipesGoToTheNasAndComeBackToAnEmptyPhone() {
        save("a", "Onion soup")
        open()
        tap("Settings")
        tap("Set up")
        connect()
        see("Connected to https://nas:5006/recipes/")
        see("Last synced", substring = true)
        assertTrue(nas.files.keys.any { "/bundles/" in it })

        // Another phone, as far as the NAS can tell.
        closeScreen()
        Syncing.stop(context)
        freshLibrary()
        assertEquals(0L, recipes.count())
        open()
        tap("Settings")
        tap("Set up")
        connect()
        see("Last synced", substring = true)
        until("the recipe to arrive") { recipes.count() == 1L }
        tap("Back")
        tap("Back")
        see("Onion soup")
    }

    @Test
    fun aWrongPasswordIsSaidAndNothingIsRemembered() {
        open()
        tap("Settings")
        tap("Set up")
        connect("wrong")
        see("The NAS didn't accept this name and password.")
        assertNull(NasStore(context, Syncing.sealer).load())
        connect()
        see("Last synced", substring = true)
        assertEquals("secret", NasStore(context, Syncing.sealer).load()?.password)
        // Not where it could be read.
        assertFalse("secret" in File(context.noBackupFilesDir, "nas.json").readText())
    }

    @Test
    fun aNasThatIsOffIsSaidInSettingsAndStoppingKeepsTheRecipes() {
        save("a", "Onion soup")
        open()
        tap("Settings")
        tap("Set up")
        connect()
        see("Last synced", substring = true)
        nas.problem = SyncProblem.BUSY
        tap("Sync now")
        see("The NAS is busy. Cuisson will try again later.")
        tap("Back")
        see("The NAS is busy. Cuisson will try again later.")
        tap("Details")
        tap("Stop syncing")
        see("Connect")
        assertNull(NasStore(context, Syncing.sealer).load())
        assertNotNull(recipes.find(RecipeId("a")))
    }

    @Test
    fun aNasThatMovedAndSignsItsOwnCertificateIsConnectedAtItsNewAddress() {
        open()
        tap("Settings")
        tap("Set up")
        connect()
        see("Last synced", substring = true)
        nas.problem = SyncProblem.MOVED
        tap("Sync now")
        see("The NAS now answers at another address. Set it up again.")
        nas.problem = null
        nas.certificate = "AA:BB"
        type("Address of the folder", "https://nas:7000/recipes")
        type("Password", "secret")
        tap("Connect")
        see("That is normal for a NAS at home", substring = true)
        tap("It is mine")
        see("Connected to https://nas:7000/recipes/")
        see("Last synced", substring = true)
        val kept = NasStore(context, Syncing.sealer).load()!!
        assertEquals("https://nas:7000/recipes/", kept.address)
        assertEquals("AA:BB", kept.certificate)

        // Another certificate at the same address is not presented as normal.
        nas.certificate = "CC:DD"
        tap("Sync now")
        see("It shows a different certificate from last time.", substring = true)
        tap("Cancel")
        assertEquals("AA:BB", NasStore(context, Syncing.sealer).load()!!.certificate)
    }

    @Test
    fun turningThePhoneAtTheCertificateQuestionLosesNothing() {
        nas.certificate = "AA:BB"
        val screen = open()
        tap("Settings")
        tap("Set up")
        connect()
        see("Is this your NAS?")
        screen.recreate()
        see("Is this your NAS?")
        tap("It is mine")
        see("Last synced", substring = true)
        assertEquals("secret", NasStore(context, Syncing.sealer).load()!!.password)
    }

    @Test
    fun whatCannotBeAnAddressIsSaid() {
        open()
        tap("Settings")
        tap("Set up")
        type("Address of the folder", "https://me@nas:5006/recipes")
        tap("Connect")
        see("That isn't an address Cuisson can use.")
    }

    @Test
    fun aChangeMadeDuringASyncGoesOutRightAfter() {
        save("a", "Onion soup")
        open()
        tap("Settings")
        tap("Set up")
        connect()
        see("Last synced", substring = true)
        fun bundles() = nas.files.keys.count { "/bundles/" in it }
        val before = bundles()
        nas.gate = CountDownLatch(1)
        tap("Sync now")
        save("b", "Bread")
        Syncing.now(context)
        save("c", "Cake")
        Syncing.now(context)
        nas.gate.countDown()
        until("the new recipes on the NAS") { !Syncing.status.value.running && bundles() > before }
        val text = nas.files.filterKeys { "/bundles/" in it }.values.joinToString { String(it) }
        assertTrue("Bread" in text && "Cake" in text)
    }

    @Test
    fun aRecipeInTheEditorIsLeftAloneUntilItIsClosed() {
        save("a", "Onion soup")
        open()
        tap("Onion soup")
        assertNull(Syncing.editing)
        tap("Edit")
        until("sync to keep away") { Syncing.editing == RecipeId("a") }
        tap("Cancel")
        until("sync to be let back") { Syncing.editing == null }
        tap("Edit")
        tap("Save")
        until("sync to be let back") { Syncing.editing == null }
    }

    @Test
    fun plainHttpIsWarnedAbout() {
        open()
        tap("Settings")
        tap("Set up")
        type("Address of the folder", "http://nas:5005/recipes")
        see("This address starts with http,", substring = true)
        type("Address of the folder", "https://nas:5006/recipes")
        dontSee("This address starts with http,", substring = true)
    }

    @Test
    fun onlyAddressesAtHomeCountAsHome() {
        listOf("192.168.1.4", "10.0.2.2", "172.20.1.1", "127.0.0.1", "169.254.3.3", "100.100.1.1", "fd12::1", "fe80::1")
            .forEach { assertTrue(it, InetAddress.getByName(it).isAtHome()) }
        listOf("8.8.8.8", "172.32.0.1", "100.128.0.1", "193.168.1.1", "2001:db8::1")
            .forEach { assertFalse(it, InetAddress.getByName(it).isAtHome()) }
    }
}
