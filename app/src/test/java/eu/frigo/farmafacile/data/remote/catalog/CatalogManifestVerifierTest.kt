package eu.frigo.farmafacile.data.remote.catalog

import net.i2p.crypto.eddsa.EdDSAEngine
import net.i2p.crypto.eddsa.EdDSAPrivateKey
import net.i2p.crypto.eddsa.EdDSAPublicKey
import net.i2p.crypto.eddsa.spec.EdDSANamedCurveTable
import net.i2p.crypto.eddsa.spec.EdDSAPrivateKeySpec
import net.i2p.crypto.eddsa.spec.EdDSAPublicKeySpec
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64

class CatalogManifestVerifierTest {

    private val ed25519Spec = EdDSANamedCurveTable.getByName(EdDSANamedCurveTable.ED_25519)

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.replace(" ", "").replace("\n", "")
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    @Test
    fun `verifies official RFC 8032 Section 7_1 Ed25519 test vectors`() {
        // RFC 8032 Section 7.1 TEST 1 (empty message)
        val pub1 = Base64.getEncoder().encodeToString(
            hexToBytes("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a")
        )
        val sig1 = Base64.getEncoder().encodeToString(
            hexToBytes(
                "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155" +
                    "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b"
            )
        )
        assertTrue(CatalogManifestVerifier.verify(ByteArray(0), sig1, pub1))
        assertFalse(CatalogManifestVerifier.verify(byteArrayOf(0x00), sig1, pub1))

        // RFC 8032 Section 7.1 TEST 2 (1-byte message 0x72)
        val pub2 = Base64.getEncoder().encodeToString(
            hexToBytes("3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c")
        )
        val sig2 = Base64.getEncoder().encodeToString(
            hexToBytes(
                "92a009a9f0d4cab8720e820b5f642540a2b27b5416503f8fb3762223ebdb69da" +
                    "085ac1e43e15996e458f3613d0f11d8c387b2eaeb4302aeeb00d291612bb0c00"
            )
        )
        assertTrue(CatalogManifestVerifier.verify(byteArrayOf(0x72), sig2, pub2))
        assertFalse(CatalogManifestVerifier.verify(byteArrayOf(0x73), sig2, pub2))
    }

    @Test
    fun `accepts valid signature with raw 32-byte and X509 SPKI 44-byte public keys and rejects tampering`() {
        val seed = ByteArray(32) { (it + 7).toByte() }
        val privSpec = EdDSAPrivateKeySpec(seed, ed25519Spec)
        val privKey = EdDSAPrivateKey(privSpec)
        val pubKey = EdDSAPublicKey(EdDSAPublicKeySpec(privSpec.a, ed25519Spec))

        val manifestBytes = """{"manifestVersion":1,"version":"2026.12"}""".toByteArray(StandardCharsets.UTF_8)
        val engine = EdDSAEngine(MessageDigest.getInstance(ed25519Spec.hashAlgorithm))
        engine.initSign(privKey)
        engine.update(manifestBytes)
        val sigB64 = Base64.getEncoder().encodeToString(engine.sign()) + "\n"

        val rawPubB64 = Base64.getEncoder().encodeToString(pubKey.abyte)
        val spkiPubB64 = Base64.getEncoder().encodeToString(pubKey.encoded)

        assertTrue(CatalogManifestVerifier.verify(manifestBytes, sigB64, rawPubB64))
        assertTrue(CatalogManifestVerifier.verify(manifestBytes, sigB64, spkiPubB64))

        // Tampered manifest fails
        val tampered = """{"manifestVersion":1,"version":"2026.13"}""".toByteArray(StandardCharsets.UTF_8)
        assertFalse(CatalogManifestVerifier.verify(tampered, sigB64, rawPubB64))

        // Corrupted signature fails
        val badSigBytes = Base64.getDecoder().decode(sigB64.trim()).apply { this[0] = (this[0].toInt() xor 0xFF).toByte() }
        val badSigB64 = Base64.getEncoder().encodeToString(badSigBytes)
        assertFalse(CatalogManifestVerifier.verify(manifestBytes, badSigB64, rawPubB64))
    }

    @Test(expected = IOException::class)
    fun `verifyOrThrow throws IOException on invalid signature`() {
        val pub1 = Base64.getEncoder().encodeToString(
            hexToBytes("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a")
        )
        CatalogManifestVerifier.verifyOrThrow("{}".toByteArray(), "not-a-valid-signature", pub1)
    }
}
