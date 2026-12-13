package ru.sv549.mailbridge.crypto

import org.bouncycastle.openpgp.PGPSecretKeyRing
import org.pgpainless.PGPainless
import org.pgpainless.decryption_verification.ConsumerOptions
import org.pgpainless.key.protection.UnprotectedKeysProtector
import org.pgpainless.key.util.ArmorUtils
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * Thin wrapper over PGPainless: own keypair, encrypt/decrypt, contact keys.
 * Text is UTF-8; output is ASCII-armored PGP blocks.
 */
object Pgp {

    data class ImportedKey(val email: String?, val fingerprint: String, val armored: String)

    fun generateKeyPair(displayName: String, email: String): PGPSecretKeyRing =
        PGPainless.generateKeyRing().modernKeyRing("$displayName <$email>", null)

    fun exportPublicKey(secretKey: PGPSecretKeyRing): String =
        ArmorUtils.toArmoredString(PGPainless.extractCertificate(secretKey))

    fun exportSecretKey(secretKey: PGPSecretKeyRing): String =
        ArmorUtils.toArmoredString(secretKey)

    fun parseSecretKey(armored: String): PGPSecretKeyRing =
        PGPainless.readKeyRing().secretKeyRing(armored.toByteArray())

    fun importPublicKey(armored: String): ImportedKey? {
        return try {
            val ring = PGPainless.readKeyRing().publicKeyRing(armored.toByteArray()) ?: return null
            val fp = ring.fingerprint.toString()
            val email = userIdEmail(ring.userIds.asSequence().toList())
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
            .toRecipients(recipient)
        stream.use { it.write(plainText.toByteArray(Charsets.UTF_8)) }
        return out.toString("UTF-8")
    }

    fun decrypt(secretKey: PGPSecretKeyRing, armored: String): String? {
        return try {
            val input = ByteArrayInputStream(armored.toByteArray(Charsets.UTF_8))
            val stream = PGPainless.decryptAndOrVerify()
                .onInputStream(input)
                .withOptions(
                    ConsumerOptions().addDecryptionKey(secretKey, UnprotectedKeysProtector())
                )
            val out = ByteArrayOutputStream()
            input.copyTo(stream)
            stream.close()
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
