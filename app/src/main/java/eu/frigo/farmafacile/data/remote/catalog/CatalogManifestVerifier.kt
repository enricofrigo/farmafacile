package eu.frigo.farmafacile.data.remote.catalog

import net.i2p.crypto.eddsa.EdDSAEngine
import net.i2p.crypto.eddsa.EdDSAPublicKey
import net.i2p.crypto.eddsa.spec.EdDSANamedCurveTable
import net.i2p.crypto.eddsa.spec.EdDSAPublicKeySpec
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64

/**
 * Pure-JVM RFC 8032 Ed25519 verifier for `manifest.json` + `manifest.json.sig`.
 *
 * Compatible with Android API 26+ (where JDK/Conscrypt native Ed25519 is unavailable)
 * and 100% FOSS (`net.i2p.crypto:eddsa`, CC0 1.0).
 */
object CatalogManifestVerifier {

    private const val ED25519_RAW_PUBLIC_KEY_BYTES = 32
    private const val ED25519_SIGNATURE_BYTES = 64

    // ASN.1 DER SubjectPublicKeyInfo prefix for Ed25519 (OID 1.3.101.112)
    private val ED25519_SPKI_PREFIX = byteArrayOf(
        0x30, 0x2A, 0x30, 0x05, 0x06, 0x03, 0x2B, 0x65, 0x70, 0x03, 0x21, 0x00
    )

    private val ed25519Spec = EdDSANamedCurveTable.getByName(EdDSANamedCurveTable.ED_25519)

    /**
     * Verifies [manifestBytes] against a base64-encoded 64-byte Ed25519 signature and a
     * base64-encoded Ed25519 public key (either 32-byte raw or 44-byte X.509 SPKI DER).
     */
    fun verify(
        manifestBytes: ByteArray,
        signatureBase64: String,
        publicKeyBase64: String
    ): Boolean {
        val rawPublicKey = decodeRawPublicKey(publicKeyBase64) ?: return false
        val signatureBytes = decodeBase64Strict(signatureBase64) ?: return false
        if (signatureBytes.size != ED25519_SIGNATURE_BYTES) return false

        return runCatching {
            val publicKey = EdDSAPublicKey(EdDSAPublicKeySpec(rawPublicKey, ed25519Spec))
            val engine = EdDSAEngine(MessageDigest.getInstance(ed25519Spec.hashAlgorithm))
            engine.initVerify(publicKey)
            engine.update(manifestBytes)
            engine.verify(signatureBytes)
        }.getOrDefault(false)
    }

    /**
     * Throws [IOException] if the Ed25519 signature is missing, malformed, or invalid.
     */
    fun verifyOrThrow(
        manifestBytes: ByteArray,
        signatureBase64: String,
        publicKeyBase64: String
    ) {
        if (!verify(manifestBytes, signatureBase64, publicKeyBase64)) {
            throw IOException(
                "Verifica della firma crittografica Ed25519 del manifest fallita. " +
                    "Aggiornamento annullato per sicurezza."
            )
        }
    }

    internal fun decodeRawPublicKey(publicKeyBase64: String): ByteArray? {
        val decoded = decodeBase64Strict(publicKeyBase64) ?: return null
        return when {
            decoded.size == ED25519_RAW_PUBLIC_KEY_BYTES -> decoded
            decoded.size == ED25519_SPKI_PREFIX.size + ED25519_RAW_PUBLIC_KEY_BYTES &&
                decoded.copyOfRange(0, ED25519_SPKI_PREFIX.size).contentEquals(ED25519_SPKI_PREFIX) ->
                decoded.copyOfRange(ED25519_SPKI_PREFIX.size, decoded.size)
            else -> null
        }
    }

    private fun decodeBase64Strict(value: String): ByteArray? {
        val cleaned = value.trim().replace("\n", "").replace("\r", "")
        if (cleaned.isEmpty()) return null
        return runCatching { Base64.getDecoder().decode(cleaned) }.getOrNull()
    }
}
