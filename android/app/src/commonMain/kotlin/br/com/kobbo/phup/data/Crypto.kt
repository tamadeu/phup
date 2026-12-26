package br.com.kobbo.phup.data

/** Um valor do estado da criptografia a gravar. Sem [value], a chave deve ser apagada. */
class KeyChange(val key: ByteArray, val value: ByteArray?)

/** Pacote de chaves que o servidor entregou em nome de [userId]. */
class Invitee(val userId: String, val keyPackage: ByteArray)

/** Outra pessoa do grupo. Se a [key] mudar, o aparelho dela mudou. */
class CryptoMember(val userId: String, val key: String)

class CryptoGroup(val id: String, val members: List<CryptoMember>)

class NewGroup(val group: CryptoGroup, val welcome: ByteArray)

class OpenedText(val sender: String, val plaintext: ByteArray)

/** O conteúdo não abriu, as chaves são de outra pessoa ou o núcleo falhou. */
class CryptoException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * A criptografia deste aparelho, feita pelo núcleo em Rust (crypto/). Cada celular chega a ele
 * pela sua ponte. Tudo aqui falha com [CryptoException].
 */
interface CryptoDevice {
    /** O que mudou desde a última vez. Precisa ser gravado junto com o resultado da operação. */
    fun takeChanges(): List<KeyChange>
    fun keyPackages(count: Int): List<ByteArray>
    fun lastResortKeyPackage(): ByteArray
    fun accepts(invitee: Invitee): Boolean
    fun createGroup(invitees: List<Invitee>): NewGroup
    fun joinGroup(welcome: ByteArray, sender: String, pair: Boolean): CryptoGroup
    fun encrypt(groupId: String, plaintext: ByteArray): ByteArray
    fun decrypt(groupId: String, ciphertext: ByteArray): OpenedText
    fun deleteGroup(groupId: String)
    fun safetyNumber(peerUserId: String, peerKey: String): String
}

expect object Crypto {
    fun createDevice(userId: String, deviceId: String): CryptoDevice
    fun loadDevice(entries: List<KeyChange>): CryptoDevice

    /** Demora de propósito, para a senha aguentar tentativas. */
    fun deriveBackupKey(password: String, salt: ByteArray): ByteArray
    fun randomBytes(count: Int): ByteArray
    fun sha256(content: ByteArray): ByteArray
    fun md5(content: ByteArray): ByteArray

    /** AES-256-GCM. O resultado leva o código de verificação no fim. */
    fun sealAes(plain: ByteArray, key: ByteArray, nonce: ByteArray, context: ByteArray): ByteArray

    /** `null` se o conteúdo, a chave ou o [context] não conferem. */
    fun openAes(sealed: ByteArray, key: ByteArray, nonce: ByteArray, context: ByteArray): ByteArray?
}
