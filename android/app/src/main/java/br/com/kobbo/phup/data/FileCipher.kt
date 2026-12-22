package br.com.kobbo.phup.data

import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Cifra um arquivo com uma chave só dele (AES-256-GCM). A chave segue dentro da mensagem,
 * que já é cifrada de ponta a ponta; o servidor guarda apenas o resultado daqui.
 */
object FileCipher {
    private const val NONCE = 12
    private const val TAG_BITS = 128
    private val random = SecureRandom()

    fun newKey(): ByteArray = ByteArray(32).also(random::nextBytes)

    fun seal(plain: ByteArray, key: ByteArray, fileId: String): ByteArray {
        val nonce = ByteArray(NONCE).also(random::nextBytes)
        return nonce + cipher(Cipher.ENCRYPT_MODE, key, nonce, fileId).doFinal(plain)
    }

    /** `null` se o conteúdo foi alterado ou não é o arquivo pedido. */
    fun open(sealed: ByteArray, key: ByteArray, fileId: String): ByteArray? {
        if (sealed.size <= NONCE) return null
        return try {
            cipher(Cipher.DECRYPT_MODE, key, sealed.copyOf(NONCE), fileId).doFinal(sealed, NONCE, sealed.size - NONCE)
        } catch (_: GeneralSecurityException) {
            null
        }
    }

    private fun cipher(mode: Int, key: ByteArray, nonce: ByteArray, fileId: String): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            updateAAD(fileId.toByteArray())
        }
}
