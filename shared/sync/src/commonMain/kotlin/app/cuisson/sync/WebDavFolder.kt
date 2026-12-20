package app.cuisson.sync

import app.cuisson.data.RemoteFile
import app.cuisson.data.SyncException
import app.cuisson.data.SyncFolder
import app.cuisson.data.SyncProblem
import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.parser.Parser
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.Url
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.contentType
import io.ktor.http.decodeURLPart
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import kotlin.coroutines.cancellation.CancellationException
import kotlin.io.encoding.Base64

/**
 * A folder on a NAS, or on anything else that speaks WebDAV.
 *
 * Uses five requests and no more: list, read, write, delete, and make a folder. Everything a
 * server may answer differently is settled here, so the sync itself never meets it.
 */
class WebDavFolder(
    /** Ready made, because trusting a certificate is done differently on each platform. */
    client: HttpClient,
    address: String,
    private val user: String,
    private val password: String,
) : SyncFolder {

    private val base = normalAddress(address)
        ?: throw SyncException(SyncProblem.BAD_ADDRESS, "not an address")

    private val client = client.config {
        // Following one would turn a write into a read and call it a success.
        followRedirects = false
        expectSuccess = false
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 60_000
        }
    }

    override suspend fun list(path: String): List<RemoteFile>? {
        val response = ask("PROPFIND", folder(path)) {
            header("Depth", "1")
            contentType(ContentType.Application.Xml)
            setBody(WANTED.encodeToByteArray())
        }
        when (response.status.value) {
            404 -> return null
            207 -> Unit
            else -> fail(response)
        }
        val entries = Ksoup.parse(response.bodyAsText(), Parser.xmlParser()).all("response")
        val here = entries.firstOrNull() ?: throw SyncException(SyncProblem.NOT_WEBDAV, "empty listing")
        // Some servers say a missing folder is there, with nothing known about it.
        if (entries.size == 1 && here.found() == null) return null

        // The folder itself is listed too. Its address may be written in full, without its port
        // or encoded another way, and behind a proxy it may be another address altogether. What
        // is sure is that it is one level above everything in it.
        val paths = entries.map { segmentsOf(it.all("href").firstOrNull()?.text().orEmpty()) }
        val own = paths.minOf { it.size }
        return entries.zip(paths).mapNotNull { (entry, parts) ->
            if (parts.size <= own) return@mapNotNull null
            val found = entry.found() ?: return@mapNotNull null
            RemoteFile(
                name = parts.last(),
                size = found.all("getcontentlength").firstOrNull()?.text()?.trim()?.toLongOrNull(),
                isFolder = found.all("collection").isNotEmpty(),
            )
        }
    }

    override suspend fun read(path: String): ByteArray? {
        val response = ask("GET", base + path)
        if (response.status.value == 404) return null
        if (response.status.value != 200) fail(response)
        return response.bodyAsBytes()
    }

    override suspend fun write(path: String, bytes: ByteArray) {
        val response = ask("PUT", base + path) {
            // With its length, never in pieces: a cut connection is then a short file, which
            // some servers refuse and the reader can always tell.
            setBody(ByteArrayContent(bytes, ContentType.Application.OctetStream))
        }
        if (!response.status.isSuccess()) fail(response)
    }

    override suspend fun delete(path: String) {
        val response = ask("DELETE", base + path)
        if (!response.status.isSuccess() && response.status.value != 404) fail(response)
    }

    override suspend fun makeFolder(path: String) {
        val response = ask("MKCOL", folder(path))
        if (response.status.isSuccess()) return
        // 405 is the proper way to say it exists, and not the only one in use.
        if (list(path) == null) fail(response)
    }

    private fun folder(path: String) = if (path.isEmpty()) base else "$base${path.trim('/')}/"

    private suspend fun ask(
        method: String,
        url: String,
        more: io.ktor.client.request.HttpRequestBuilder.() -> Unit = {},
    ): HttpResponse = try {
        client.request(url) {
            this.method = HttpMethod(method)
            header("Cache-Control", "no-store")
            if (user.isNotEmpty() || password.isNotEmpty()) {
                header("Authorization", "Basic " + Base64.encode("$user:$password".encodeToByteArray()))
            }
            more()
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        // The app's own objections travel inside whatever the network library throws.
        generateSequence(error) { it.cause }.take(6).filterIsInstance<SyncException>().firstOrNull()?.let { throw it }
        throw SyncException(
            when {
                error.isAbout("Certificate", "CertPath", "PeerUnverified") -> SyncProblem.UNTRUSTED
                error.isAbout("SSL") -> SyncProblem.NO_HTTPS
                else -> SyncProblem.UNREACHABLE
            },
            error.message ?: error::class.simpleName.orEmpty(),
            error,
        )
    }

    private fun fail(response: HttpResponse): Nothing {
        val problem = when (response.status.value) {
            401 -> SyncProblem.REFUSED
            403 -> SyncProblem.NOT_ALLOWED
            404, 409, 410 -> SyncProblem.NO_SUCH_FOLDER
            413 -> SyncProblem.TOO_LARGE
            507 -> SyncProblem.FULL
            423, 429, 502, 503, 504 -> SyncProblem.BUSY
            in 300..399 -> SyncProblem.MOVED
            200, 400, 405, 501 -> SyncProblem.NOT_WEBDAV
            else -> SyncProblem.OTHER
        }
        throw SyncException(problem, "${response.call.request.method.value} answered ${response.status.value}")
    }

    /** Names are compared without their prefix, which every server chooses for itself. */
    private fun Element.all(name: String): List<Element> =
        getAllElements().filter { it !== this && it.tagName().substringAfter(':').equals(name, true) }

    /** The properties the server did have, or null when it had none. */
    private fun Element.found(): Element? = all("propstat").firstOrNull { part ->
        part.all("status").firstOrNull()?.text()?.contains(" 200") == true
    }

    private companion object {
        const val WANTED = """<?xml version="1.0" encoding="utf-8"?>""" +
            """<d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:getcontentlength/></d:prop></d:propfind>"""
    }
}

/** The address with a scheme, an ending slash and nothing a header cannot carry, or null. */
fun normalAddress(typed: String): String? {
    val text = typed.trim().takeIf { it.isNotEmpty() && it.none(Char::isWhitespace) || it.contains("/") }
        ?: return null
    val whole = if (text.startsWith("http://", true) || text.startsWith("https://", true)) text else "https://$text"
    val afterScheme = whole.substringAfter("://")
    val host = afterScheme.substringBefore('/')
    if (host.isEmpty() || host.any { it.isWhitespace() || it == '@' }) return null
    if (runCatching { Url(whole.substringBefore("://") + "://" + host) }.getOrNull() == null) return null
    val path = afterScheme.substringAfter('/', "").split('/').filter { it.isNotEmpty() }
        // Typed as read off the NAS or pasted from a browser, so encoded or not.
        .joinToString("") { decoded(it).encodeURLPathPart() + "/" }
    return whole.substringBefore("://").lowercase() + "://" + host + "/" + path
}

private fun segmentsOf(address: String): List<String> =
    (if ("://" in address) address.substringAfter("://").substringAfter('/', "") else address)
        .split('/').filter { it.isNotEmpty() }
        .map(::decoded)

/** A name such as "100%facile" only looks encoded, and is left as it is. */
private fun decoded(part: String): String =
    runCatching { part.decodeURLPart() }.getOrNull()?.takeIf { '\uFFFD' !in it || '\uFFFD' in part } ?: part

/** By name, because each platform has its own classes for these. */
private fun Throwable.isAbout(vararg names: String): Boolean = generateSequence(this) { it.cause }.take(6)
    .any { error -> names.any { it in error::class.simpleName.orEmpty() } }
