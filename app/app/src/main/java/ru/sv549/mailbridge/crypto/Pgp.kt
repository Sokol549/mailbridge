package ru.sv549.mailbridge.crypto

import org.bouncycastle.bcpg.ArmoredOutputStream
import org.bouncycastle.openpgp.PGPPublicKeyRing
import org.bouncycastle.openpgp.PGPSecretKeyRing
import org.pgpainless.PGPainless
import org.pgpainless.decryption_verification.ConsumerOptions
import org.pgpainless.encryption_signing.EncryptionOptions
import org.pgpainless.encryption_signing.ProducerOptions
import org.pgpainless.key.info.KeyRingInfo
import org.pgpainless.key.protection.UnprotectedKeysProtector
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * Thin wrapper over PGPainless 1.6.7: own keypair, encrypt/decrypt, contact keys.
 * Text is UTF-8; output is ASCII-armored PGP blocks.
 */
object Pgp {

    data class ImportedKey(val email: String?, val fingerprint: String, val armored: String)

    fun generateKeyPair(displayName: String, email: String): PGPSecretKeyRing =
        PGPainless.generateKeyRing().modernKeyRing("$displayName <$email>", null)

    fun extractCertificate(secretKey: PGPSecretKeyRing): PGPPublicKeyRing =
        KeyRingInfo(secretKey).getViableRecipientKeyRing()
            ?: secretKey.publicKeyRing

    fun exportPublicKey(secretKey: PGPSecretKeyRing): String =
        armorToString(extractCertificate(secretKey))

    fun exportSecretKey(secretKey: PGPSecretKeyRing): String =
        armorToString(secretKey)

    private fun armorToString(obj: Any): String {
        val out = ByteArrayOutputStream()
        val armorOut = ArmoredOutputStream(out)
        when (obj) {
            is PGPPublicKeyRing -> obj.encode(armorOut)
            is PGPSecretKeyRing -> obj.encode(armorOut)
            else -> throw IllegalArgumentException("unsupported key type")
        }
        armorOut.close()
        return out.toString("UTF-8")
    }

    fun parseSecretKey(armored: String): PGPSecretKeyRing {
        val ring = PGPainless.readKeyRing().secretKeyRing(armored.toByteArray())
        return ring ?: throw IllegalStateException("не удалось прочитать секретный ключ")
    }

    fun importPublicKey(armored: String): ImportedKey? {
        return try {
            val ring = PGPainless.readKeyRing().publicKeyRing(armored.toByteArray()) ?: return null
            val info = KeyRingInfo(ring)
            val fp: String = info.fingerprint.toString()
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
            val decStream = PGPainless.decryptAndOrVerify()
                .onInputStream(input)
                .withOptions(
                    ConsumerOptions().addDecryptionKey(secretKey, UnprotectedKeysProtector())
                )
            val buf = ByteArray(8192)
            while (true) {
                val n = decStream.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
            }
            decStream.close()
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
