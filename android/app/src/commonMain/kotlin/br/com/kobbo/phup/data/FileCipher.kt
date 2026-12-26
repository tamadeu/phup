package br.com.kobbo.phup.data

/**
 * Cifra um arquivo com uma chave só dele (AES-256-GCM). A chave segue dentro da mensagem,
 * que já é cifrada de ponta a ponta; o servidor guarda apenas o resultado daqui.
 */
object FileCipher {
    private const val NONCE = 12

    fun newKey(): ByteArray = Crypto.randomBytes(32)

    fun seal(plain: ByteArray, key: ByteArray, fileId: String): ByteArray {
        val nonce = Crypto.randomBytes(NONCE)
        return nonce + Crypto.sealAes(plain, key, nonce, fileId.encodeToByteArray())
    }

    /** `null` se o conteúdo foi alterado ou não é o arquivo pedido. */
    fun open(sealed: ByteArray, key: ByteArray, fileId: String): ByteArray? {
        if (sealed.size <= NONCE) return null
        return Crypto.openAes(sealed.copyOfRange(NONCE, sealed.size), key, sealed.copyOf(NONCE), fileId.encodeToByteArray())
    }
}
