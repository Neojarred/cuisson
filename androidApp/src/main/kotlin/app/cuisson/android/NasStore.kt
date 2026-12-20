package app.cuisson.android

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Where the NAS is and how to get in. A null [password] means it has to be typed again. */
internal data class Nas(val address: String, val user: String, val password: String?, val certificate: String? = null) {
    /** Without the password, which must not end up in a log. */
    override fun toString() = "Nas"
}

internal interface Sealer {
    fun seal(plain: ByteArray): ByteArray
    fun open(sealed: ByteArray): ByteArray
}

/**
 * Remembers the NAS on this phone only.
 *
 * In the folder Android leaves out of its own copies, so a phone set up from an old one starts
 * without it and connects afresh. The password is encrypted with a key the phone will not give
 * out, not even to Cuisson.
 */
internal class NasStore(context: Context, private val sealer: Sealer) {

    private val file = File(context.noBackupFilesDir, "nas.json")

    fun load(): Nas? {
        val saved = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return null
        return Nas(
            address = saved.getString("address"),
            user = saved.getString("user"),
            password = runCatching {
                String(sealer.open(Base64.getDecoder().decode(saved.getString("password"))), Charsets.UTF_8)
            }.getOrNull(),
            certificate = saved.optString("certificate").ifEmpty { null },
        )
    }

    fun save(nas: Nas) {
        val sealed = sealer.seal(nas.password.orEmpty().toByteArray(Charsets.UTF_8))
        file.writeText(
            JSONObject().put("address", nas.address).put("user", nas.user)
                .put("password", Base64.getEncoder().encodeToString(sealed))
                .put("certificate", nas.certificate.orEmpty()).toString()
        )
    }

    fun forget() {
        file.delete()
    }
}

internal object KeystoreSealer : Sealer {
    private const val NAME = "nas"
    private const val HOW = "AES/GCM/NoPadding"
    private const val IV = 12

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(NAME, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
        }.generateKey()
    }

    override fun seal(plain: ByteArray): ByteArray =
        Cipher.getInstance(HOW).run { init(Cipher.ENCRYPT_MODE, key()); iv + doFinal(plain) }

    override fun open(sealed: ByteArray): ByteArray = Cipher.getInstance(HOW).run {
        init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, IV))
        doFinal(sealed, IV, sealed.size - IV)
    }
}
