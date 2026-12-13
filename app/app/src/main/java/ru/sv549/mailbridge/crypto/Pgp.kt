package ru.sv549.mailbridge.crypto

import org.bouncycastle.openpgp.PGPSecretKeyRing
import org.pgpainless.PGPainless
import org.pgpainless.decryption_verification.ConsumerOptions
import org.pgpainless.encryption_signing.EncryptionOptions
import org.pgpainless.encryption_signing.ProducerOptions
import org.pgpainless.key.protection.UnprotectedKeysProtector
import org.pgpainless.util.ArmorUtils
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * Thin wrapper over PGPainless: own keypair, encrypt/decrypt, contact keys.
 * Text is UTF-8; output is ASCII-armored PGP blocks.
 */
object Pgp {

    data class ImportedKey(val email: String?, val fingerprint: String, val armored: String)

    fun generateKeyPair(displayName: String, email: String): PGPSecretKeyRing =
        PGPainless.generateKeyRing().modernKeyRing("$displayName <$email>", null)!!

    fun exportPublicKey(secretKey: PGPSecretKeyRing): String =
        ArmorUtils.toArmoredString(PGPainless.extractCertificate(secretKey))

    fun exportSecretKey(secretKey: PGPSecretKeyRing): String =
        ArmorUtils.toArmoredString(secretKey)

    fun parseSecretKey(armored: String): PGPSecretKeyRing =
        PGPainless.readKeyRing().secretKeyRing(armored.toByteArray())

    fun importPublicKey(armored: String): ImportedKey? {
        return try {
            val ring = PGPainless.readKeyRing().publicKeyRing(armored.toByteArray()) ?: return null
            val info = PGPainless.inspectKeyRing(ring)
            val fp = info.fingerprint
            val email = userIdEmail(info.userIds)
            ImportedKey(email, fp, armored.trim())
        } catch (_: Exception) {
            null
        }
    }

    private fun userIdEmail(userIds: List<String>): String? {
        val re = Regex("<([^>]+)>")
        for (uid in userIds) {
            re.find(uid)?.groupValues?.get(1)?.let { return it.lowercase() }
        }
        return null
    }

    fun encrypt(armoredPublicKey: String, plainText: String): String {
        val recipient = PGPainless.readKeyRing().publicKeyRing(armoredPublicKey.toByteArray())
            ?: throw IllegalStateException("неверный ключ получателя")
        val out = ByteArrayOutputStream()
        val stream = PGPainless.encryptAndOrSign()
            .onOutputStream(out)
            .withOptions(ProducerOptions.encrypt(EncryptionOptions().addRecipient(recipient)))
        stream.write(plainText.toByteArray(Charsets.UTF_8))
        stream.close()
        return out.toString("UTF-8")
    }

    fun decrypt(secretKey: PGPSecretKeyRing, armored: String): String? {
        return try {
            val input = ByteArrayInputStream(armored.toByteArray(Charsets.UTF_8))
            val out = ByteArrayOutputStream()
            PGPainless.decryptAndOrVerify()
                .onInputStream(input)
                .withOptions(
                    ConsumerOptions().addDecryptionKey(secretKey, UnprotectedKeysProtector())
                )
                .use { it.copyTo(out) }
            out.toString("UTF-8")
        } catch (_: Exception) {
            null
        }
    }

    /** Extracts the first ASCII-armored public key block from arbitrary text. */
    fun extractPublicKeyBlock(text: String): String? {
        val re = Regex(
            "-----BEGIN PGP PUBLIC KEY BLOCK-----[\\s\\S]*?-----END PGP PUBLIC KEY BLOCK-----"
        )
        return re.find(text)?.value
    }
}
