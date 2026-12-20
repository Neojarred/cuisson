package app.cuisson.sync

import app.cuisson.data.RemoteFile
import app.cuisson.data.SyncException
import app.cuisson.data.SyncProblem
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The same listing the way different servers write it, and the answers that mean trouble. */
class WebDavAnswersTest {

    private fun folder(status: Int, body: String = "", address: String = "https://nas.example/dav/Été") =
        WebDavFolder(
            HttpClient(MockEngine { respond(body, HttpStatusCode.fromValue(status), headersOf("Location", "https://elsewhere.example/")) }),
            address, "zoé", "pâte",
        )

    private val expected = listOf(RemoteFile("one.json", 12, false), RemoteFile("a1", null, true))

    @Test
    fun readsNextcloud() = runTest {
        val body = """<?xml version="1.0"?>
            <d:multistatus xmlns:d="DAV:" xmlns:s="http://sabredav.org/ns">
            <d:response><d:href>/dav/%C3%89t%C3%A9/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat><d:propstat><d:prop><d:getcontentlength/></d:prop><d:status>HTTP/1.1 404 Not Found</d:status></d:propstat></d:response>
            <d:response><d:href>/dav/%C3%89t%C3%A9/one.json</d:href><d:propstat><d:prop><d:resourcetype/><d:getcontentlength>12</d:getcontentlength></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
            <d:response><d:href>/dav/%C3%89t%C3%A9/a1/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat><d:propstat><d:prop><d:getcontentlength/></d:prop><d:status>HTTP/1.1 404 Not Found</d:status></d:propstat></d:response>
            </d:multistatus>"""
        assertEquals(expected, folder(207, body).list(""))
    }

    @Test
    fun readsFullAddressesLowercaseHexAndNoPrefix() = runTest {
        // Without the port, as a server behind port forwarding writes them.
        val body = """<multistatus xmlns="DAV:">
            <response><href>http://nas/dav/%c3%89t%c3%a9</href><propstat><prop><resourcetype><collection/></resourcetype></prop><status>HTTP/1.1 200 OK</status></propstat></response>
            <response><href>http://nas/dav/%c3%89t%c3%a9/one.json</href><propstat><prop><getcontentlength>12</getcontentlength><resourcetype/></prop><status>HTTP/1.1 200 OK</status></propstat></response>
            <response><href>http://nas/dav/%c3%89t%c3%a9/a1</href><propstat><prop><resourcetype><collection/></resourcetype></prop><status>HTTP/1.1 200 OK</status></propstat></response>
            </multistatus>"""
        assertEquals(expected, folder(207, body).list(""))
    }

    @Test
    fun readsMixedPrefixes() = runTest {
        val body = """<D:multistatus xmlns:D="DAV:" xmlns:ns0="DAV:">
            <D:response xmlns:lp1="DAV:"><D:href>/dav/%C3%89t%C3%A9/</D:href><D:propstat><D:prop><lp1:resourcetype><D:collection/></lp1:resourcetype></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>
            <D:response xmlns:lp1="DAV:"><D:href>/dav/%C3%89t%C3%A9/one.json</D:href><D:propstat><D:prop><lp1:resourcetype/><lp1:getcontentlength>12</lp1:getcontentlength></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>
            <ns0:response><ns0:href>/dav/%C3%89t%C3%A9/a1/</ns0:href><ns0:propstat><ns0:prop><ns0:resourcetype><ns0:collection/></ns0:resourcetype></ns0:prop><ns0:status>HTTP/1.1 200 OK</ns0:status></ns0:propstat></ns0:response>
            </D:multistatus>"""
        assertEquals(expected, folder(207, body).list(""))
    }

    @Test
    fun readsAListingFromBehindAProxyThatKnowsTheFolderByAShorterAddress() = runTest {
        val body = """<D:multistatus xmlns:D="DAV:">
            <D:response><D:href>/r/one.json</D:href><D:propstat><D:prop><D:resourcetype/><D:getcontentlength>12</D:getcontentlength></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>
            <D:response><D:href>/r/</D:href><D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>
            <D:response><D:href>/r/a1/</D:href><D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>
            </D:multistatus>"""
        assertEquals(expected, folder(207, body, "https://nas.example/home/nas/r").list(""))
    }

    @Test
    fun aFolderSaidToBeThereWithNothingKnownAboutItIsMissing() = runTest {
        val body = """<D:multistatus xmlns:D="DAV:"><D:response><D:href>/dav/%C3%89t%C3%A9/devices/</D:href><D:propstat><D:prop><D:resourcetype/></D:prop><D:status>HTTP/1.1 404 Not Found</D:status></D:propstat></D:response></D:multistatus>"""
        assertNull(folder(207, body).list("devices"))
        assertNull(folder(404).list("devices"))
    }

    @Test
    fun aWebPageIsNotAFolder() = runTest {
        listOf("<html><body>NAS</body></html>" to 207, "<html/>" to 200, "" to 405).forEach { (body, status) ->
            assertEquals(SyncProblem.NOT_WEBDAV, assertFailsWith<SyncException> { folder(status, body).list("") }.problem)
        }
    }

    @Test
    fun aRedirectIsNeverFollowedSoAWriteNeverOnlyLooksDone() = runTest {
        assertEquals(
            SyncProblem.MOVED,
            assertFailsWith<SyncException> { folder(301).write("a", byteArrayOf(1)) }.problem,
        )
        assertEquals(SyncProblem.TOO_LARGE, assertFailsWith<SyncException> { folder(413).write("a", byteArrayOf(1)) }.problem)
        assertEquals(SyncProblem.FULL, assertFailsWith<SyncException> { folder(507).write("a", byteArrayOf(1)) }.problem)
    }

    @Test
    fun aPasswordNeverShowsUpInAnError() = runTest {
        val said = assertFailsWith<SyncException> { folder(401).read("a") }.toString()
        assertTrue("pâte" !in said && "Basic" !in said && "nas.example" !in said, said)
    }

    @Test
    fun addressesAreTakenHoweverTheyAreTyped() {
        assertEquals("https://nas.local:5006/Mes%20recettes/", normalAddress(" nas.local:5006/Mes recettes "))
        assertEquals("https://nas.local:5006/Mes%20recettes/", normalAddress("https://nas.local:5006//Mes%20recettes/"))
        assertEquals("https://nas/100%25facile/", normalAddress("nas/100%facile"))
        assertEquals("https://nas/100%25%20maison/", normalAddress("nas/100% maison"))
        assertEquals("http://192.168.1.4/", normalAddress("HTTP://192.168.1.4"))
        listOf("", "   ", "my nas", "https://", "https://user:pw@nas/x").forEach { assertNull(normalAddress(it), it) }
    }
}
