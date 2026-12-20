package app.cuisson.android

import android.annotation.SuppressLint
import app.cuisson.data.SyncException
import app.cuisson.data.SyncProblem
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager

/**
 * Talks to one NAS, and is used for nothing else.
 *
 * A NAS at home usually signs its own certificate, so the user may accept one after seeing its
 * fingerprint. [accepted] is that fingerprint, and it stands for that one certificate only.
 * Anything else unknown is refused before the name and password go out, and [refused] says
 * what it was.
 */
internal class NasConnection(private val accepted: String?, private val plain: Boolean = false) {

    @Volatile
    var refused: String? = null

    private val usual = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        .apply { init(null as KeyStore?) }
        .trustManagers.filterIsInstance<X509ExtendedTrustManager>().first()

    private fun accepts(certificate: X509Certificate): Boolean {
        val fingerprint = fingerprintOf(certificate)
        if (fingerprint == accepted) return true
        refused = fingerprint
        return false
    }

    @SuppressLint("CustomX509TrustManager")
    private val trust = object : X509ExtendedTrustManager() {
        private fun check(chain: Array<X509Certificate>, usually: () -> Unit) {
            try {
                usually()
            } catch (unknown: CertificateException) {
                if (!accepts(chain[0])) throw unknown
            }
        }

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket) =
            check(chain) { usual.checkServerTrusted(chain, authType, socket) }

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine) =
            check(chain) { usual.checkServerTrusted(chain, authType, engine) }

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) =
            check(chain) { usual.checkServerTrusted(chain, authType) }

        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket) = throw CertificateException()
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine) = throw CertificateException()
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException()
        override fun getAcceptedIssuers(): Array<X509Certificate> = usual.acceptedIssuers
    }

    val client: HttpClient by lazy {
        val secure = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        val usualNames = OkHttpClient().hostnameVerifier
        HttpClient(OkHttp) {
            engine {
                preconfigured = OkHttpClient.Builder()
                    .followRedirects(false)
                    .followSslRedirects(false)
                    // Through a proxy, the address checked below would be the proxy's.
                    .proxy(Proxy.NO_PROXY)
                    .sslSocketFactory(secure.socketFactory, trust)
                    // At home a NAS often has an address the whole internet can write to as well. Over
                    // plain http the one that only works at home is used.
                    .dns { name ->
                        val all = Dns.SYSTEM.lookup(name)
                        if (plain) all.filter { it.isAtHome() }.ifEmpty { all } else all
                    }
                    // A certificate for the NAS's name on the internet, reached by its number at home.
                    .hostnameVerifier { host, session ->
                        usualNames.verify(host, session) ||
                            (session.peerCertificates.firstOrNull() as? X509Certificate)?.let(::accepts) == true
                    }
                    // Runs once connected and before a word is sent, password included.
                    .addNetworkInterceptor { chain ->
                        val address = chain.connection()?.socket()?.inetAddress
                        if (!chain.request().isHttps && (address == null || !address.isAtHome())) {
                            val why = SyncException(SyncProblem.EXPOSED, "http to a public address")
                            throw IOException(why.message, why)
                        }
                        chain.proceed(chain.request())
                    }
                    .build()
            }
        }
    }

    companion object {
        fun fingerprintOf(certificate: X509Certificate): String =
            MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
                .joinToString(":") { "%02X".format(java.util.Locale.ROOT, it) }
    }
}

/** On a network of one's own: at home, on this device, or through a private network such as Tailscale. */
internal fun InetAddress.isAtHome(): Boolean {
    if (isSiteLocalAddress || isLinkLocalAddress || isLoopbackAddress) return true
    val bytes = address.map { it.toInt() and 0xff }
    return when (bytes.size) {
        4 -> bytes[0] == 100 && bytes[1] in 64..127
        else -> bytes[0] and 0xfe == 0xfc
    }
}
