package app.cuisson.sync

import app.cuisson.data.RemoteFile
import app.cuisson.data.SyncException
import app.cuisson.data.SyncProblem
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * Against a real Apache, the one that comes with macOS, with a folder and a password full of
 * accents. Skipped where there is none.
 */
class WebDavFolderTest {

    private var server: Apache? = null

    @AfterTest
    fun stop() {
        server?.close()
    }

    private fun withApache(test: suspend (Apache) -> Unit) {
        val running = Apache.start() ?: return println("no Apache here, skipped")
        server = running
        runBlocking { test(running) }
    }

    private fun Apache.folder(path: String = "Mes recettes été", user: String = "zoé", password: String = "pâte#1") =
        WebDavFolder(HttpClient(OkHttp), "http://127.0.0.1:$port/dav/$path", user, password)

    @Test
    fun `writes lists reads and deletes`() = withApache { apache ->
        val folder = apache.folder()
        assertEquals(emptyList(), folder.list(""))
        assertNull(folder.list("devices"))
        folder.makeFolder("devices")
        folder.makeFolder("devices")
        folder.makeFolder("devices/a1")
        val bytes = Random(1).nextBytes(300_000)
        folder.write("devices/a1/one.json", bytes)
        folder.write("devices/a1/empty", ByteArray(0))
        File(apache.files, "Mes recettes été/devices/a1/.DS_Store").writeText("junk")
        assertContentEquals(bytes, folder.read("devices/a1/one.json"))
        assertNull(folder.read("devices/a1/two.json"))
        assertEquals(
            setOf(RemoteFile("one.json", 300_000, false), RemoteFile("empty", 0, false)),
            folder.list("devices/a1")!!.filterNot { it.name.startsWith(".") }.toSet(),
        )
        assertEquals(listOf(RemoteFile("a1", null, true)), folder.list("devices"))
        folder.delete("devices/a1/one.json")
        folder.delete("devices/a1/one.json")
        assertNull(folder.read("devices/a1/one.json"))
    }

    @Test
    fun `says what is wrong`() = withApache { apache ->
        suspend fun problem(folder: WebDavFolder) =
            assertFailsWith<SyncException> { folder.makeFolder("x") }.problem
        assertEquals(SyncProblem.REFUSED, problem(apache.folder(password = "wrong")))
        assertEquals(SyncProblem.NO_SUCH_FOLDER, problem(apache.folder(path = "elsewhere")))
        assertEquals(
            SyncProblem.NOT_WEBDAV,
            problem(WebDavFolder(HttpClient(OkHttp), "http://127.0.0.1:${apache.port}/page", "", "")),
        )
        assertEquals(
            SyncProblem.NO_HTTPS,
            problem(WebDavFolder(HttpClient(OkHttp), "https://127.0.0.1:${apache.port}/dav", "", "")),
        )
        val free = ServerSocket(0).use { it.localPort }
        assertEquals(
            SyncProblem.UNREACHABLE,
            problem(WebDavFolder(HttpClient(OkHttp), "http://127.0.0.1:$free/", "", "")),
        )
    }
}

/** A throwaway WebDAV server with its own folder, port and password. */
internal class Apache private constructor(val port: Int, val files: File, private val root: File, private val process: Process) {

    fun close() {
        // Run with -X it has no children to leave behind, and takes seconds to stop politely.
        process.destroyForcibly().waitFor()
        root.deleteRecursively()
    }

    companion object {
        private const val HTTPD = "/usr/sbin/httpd"
        private const val MODULES = "/usr/libexec/apache2"

        fun start(): Apache? {
            if (!File(HTTPD).canExecute() || !File(MODULES, "mod_dav.so").exists()) return null
            val root = Files.createTempDirectory("cuisson-dav").toFile()
            val files = File(root, "files").apply { File(this, "Mes recettes été").mkdirs() }
            val page = File(root, "page").apply { mkdirs(); File(this, "index.html").writeText("<h1>My NAS</h1>") }
            ProcessBuilder("/usr/sbin/htpasswd", "-bc", "$root/users", "zoé", "pâte#1")
                .redirectErrorStream(true).start().waitFor()
            val port = ServerSocket(0).use { it.localPort }
            val modules = listOf(
                "mpm_prefork", "authn_core", "authn_file", "authz_core", "authz_user", "auth_basic",
                "dav", "dav_fs", "dir", "mime", "unixd", "alias",
            ).filter { File(MODULES, "mod_$it.so").exists() }
            File(root, "httpd.conf").writeText(
                modules.joinToString("\n") { "LoadModule ${it}_module $MODULES/mod_$it.so" } + """

                ServerRoot "$root"
                ServerName 127.0.0.1
                Listen 127.0.0.1:$port
                PidFile "$root/pid"
                ErrorLog "$root/log"
                Mutex file:$root
                TypesConfig /dev/null
                DocumentRoot "$page"
                DavLockDB "$root/locks"
                Alias /dav "$files"
                Alias /page "$page"
                <Directory "$page">
                  Require all granted
                </Directory>
                <Directory "$files">
                  Dav On
                  AuthType Basic
                  AuthName nas
                  AuthUserFile "$root/users"
                  Require valid-user
                </Directory>
                """.trimIndent()
            )
            val process = ProcessBuilder(HTTPD, "-X", "-f", "$root/httpd.conf")
                .redirectErrorStream(true).redirectOutput(File(root, "out")).start()
            val deadline = System.nanoTime() + 10_000_000_000
            while (System.nanoTime() < deadline && process.isAlive) {
                if (runCatching { Socket("127.0.0.1", port).close() }.isSuccess) return Apache(port, files, root, process)
                Thread.sleep(20)
            }
            process.destroyForcibly()
            error("Apache did not start: " + File(root, "out").readText() + File(root, "log").takeIf { it.exists() }?.readText())
        }
    }
}
