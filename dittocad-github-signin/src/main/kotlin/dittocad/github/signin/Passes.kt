package dittocad.github.signin

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * What stays signed in on one computer: the person's [access] with its end, the [renewal] GitHub gave for it, and the
 * [repositories] connected with it. The person holds it, sealed, and the endpoint alone can read it, so nothing is kept
 * here and no token of GitHub's that reaches more than one repository ever reaches an app. Times are in seconds.
 */
@Serializable
data class Pass(val access: String, val until: Long, val renewal: String, val signedIn: Long, val repositories: List<Long> = emptyList())

/**
 * Seals passes with the first of [keys] and opens those of any, so that a key is changed by putting a new one first.
 * Taking an old one away signs out whoever's pass it sealed: they pass GitHub again.
 */
class Passes(keys: List<ByteArray>) {
    private val keys = keys.map { SecretKeySpec(it, "AES") }

    init {
        require(keys.isNotEmpty() && keys.all { it.size == KEY_BYTES }) { "a key for passes is $KEY_BYTES bytes" }
    }

    /** [pass] as [app]'s: sealed for one app, it opens for no other. */
    fun seal(pass: Pass, app: String): String {
        val once = ByteArray(NONCE_BYTES).also(RANDOM::nextBytes)
        val sealed = cipher(Cipher.ENCRYPT_MODE, keys.first(), once, app).doFinal(Json.encodeToString(pass).encodeToByteArray())
        return Base64.getUrlEncoder().withoutPadding().encodeToString(once + sealed)
    }

    /** The pass [sealed] holds; null where it is none of [app]'s, or was changed. */
    fun open(sealed: String, app: String): Pass? {
        val bytes = runCatching { Base64.getUrlDecoder().decode(sealed) }.getOrNull()?.takeIf { it.size > NONCE_BYTES } ?: return null
        val once = bytes.copyOf(NONCE_BYTES)
        return keys.firstNotNullOfOrNull { key ->
            try {
                Json.decodeFromString<Pass>(
                    cipher(Cipher.DECRYPT_MODE, key, once, app).doFinal(bytes, NONCE_BYTES, bytes.size - NONCE_BYTES).decodeToString(),
                )
            } catch (_: GeneralSecurityException) {
                null
            }
        }
    }

    private fun cipher(mode: Int, key: SecretKeySpec, once: ByteArray, app: String) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, key, GCMParameterSpec(TAG_BITS, once))
        updateAAD(app.encodeToByteArray())
    }

    private companion object {
        const val KEY_BYTES = 32
        const val NONCE_BYTES = 12
        const val TAG_BITS = 128
        val RANDOM = SecureRandom()
    }
}
