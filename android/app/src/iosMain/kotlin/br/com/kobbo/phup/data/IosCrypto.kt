@file:OptIn(ExperimentalForeignApi::class)

package br.com.kobbo.phup.data

import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CC_MD5
import platform.CoreCrypto.CC_SHA256
import platform.Foundation.NSData
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecSuccess
import platform.Security.kSecRandomDefault

/**
 * O que o app em Swift empresta ao código comum: o núcleo em Rust e o AES do sistema, que o Kotlin
 * não alcança daqui. Uma falha volta como nada, para nenhum erro de um lado precisar atravessar para o outro.
 */
interface SwiftCrypto {
    fun createDevice(userId: String, deviceId: String): SwiftDevice?
    fun loadDevice(entries: List<SwiftChange>): SwiftDevice?
    fun deriveBackupKey(password: String, salt: NSData): NSData?
    fun sealAes(plain: NSData, key: NSData, nonce: NSData, context: NSData): NSData?
    fun openAes(sealed: NSData, key: NSData, nonce: NSData, context: NSData): NSData?
}

interface SwiftDevice {
    fun takeChanges(): List<SwiftChange>?
    fun keyPackages(count: Int): List<NSData>?
    fun lastResortKeyPackage(): NSData?
    fun accepts(userId: String, keyPackage: NSData): Boolean
    fun createGroup(invitees: List<SwiftInvitee>): SwiftNewGroup?
    fun joinGroup(welcome: NSData, sender: String, pair: Boolean): CryptoGroup?
    fun encrypt(groupId: String, plaintext: NSData): NSData?
    fun decrypt(groupId: String, ciphertext: NSData): SwiftOpened?

    /** `false` se não deu. */
    fun deleteGroup(groupId: String): Boolean
    fun safetyNumber(peerUserId: String, peerKey: String): String?
}

class SwiftChange(val key: NSData, val value: NSData?)
class SwiftInvitee(val userId: String, val keyPackage: NSData)
class SwiftNewGroup(val group: CryptoGroup, val welcome: NSData)
class SwiftOpened(val sender: String, val plaintext: NSData)

/** Ligada uma vez, antes de qualquer tela. */
private lateinit var swift: SwiftCrypto

fun useCrypto(crypto: SwiftCrypto) {
    swift = crypto
}

private fun <T : Any> T?.orFail(): T = this ?: throw CryptoException("a criptografia recusou o pedido")

actual object Crypto {
    actual fun createDevice(userId: String, deviceId: String): CryptoDevice = IosDevice(swift.createDevice(userId, deviceId).orFail())

    actual fun loadDevice(entries: List<KeyChange>): CryptoDevice =
        IosDevice(swift.loadDevice(entries.map { SwiftChange(it.key.toNSData(), it.value?.toNSData()) }).orFail())

    actual fun deriveBackupKey(password: String, salt: ByteArray): ByteArray =
        swift.deriveBackupKey(password, salt.toNSData()).orFail().toByteArray()

    actual fun randomBytes(count: Int): ByteArray {
        val bytes = ByteArray(count)
        val result = bytes.usePinned { SecRandomCopyBytes(kSecRandomDefault, count.convert(), it.addressOf(0)) }
        // Sem sorte de verdade não há segredo: melhor parar do que seguir com zeros.
        check(result == errSecSuccess) { "sem números aleatórios" }
        return bytes
    }

    actual fun sha256(content: ByteArray): ByteArray = digest(content, 32) { data, size, out -> CC_SHA256(data, size, out) }

    @Suppress("DEPRECATION") // só para calcular ids, nunca para proteger algo
    actual fun md5(content: ByteArray): ByteArray = digest(content, 16) { data, size, out -> CC_MD5(data, size, out) }

    actual fun sealAes(plain: ByteArray, key: ByteArray, nonce: ByteArray, context: ByteArray): ByteArray =
        swift.sealAes(plain.toNSData(), key.toNSData(), nonce.toNSData(), context.toNSData()).orFail().toByteArray()

    actual fun openAes(sealed: ByteArray, key: ByteArray, nonce: ByteArray, context: ByteArray): ByteArray? =
        swift.openAes(sealed.toNSData(), key.toNSData(), nonce.toNSData(), context.toNSData())?.toByteArray()
}

private inline fun digest(content: ByteArray, size: Int, hash: (COpaquePointer?, UInt, CPointer<UByteVar>) -> Unit): ByteArray {
    val result = UByteArray(size)
    result.usePinned { out ->
        // Um conteúdo vazio não tem endereço para passar.
        if (content.isEmpty()) hash(null, 0u, out.addressOf(0)) else content.usePinned { hash(it.addressOf(0), content.size.toUInt(), out.addressOf(0)) }
    }
    return result.asByteArray()
}

private class IosDevice(private val device: SwiftDevice) : CryptoDevice {
    override fun takeChanges() = device.takeChanges().orFail().map { KeyChange(it.key.toByteArray(), it.value?.toByteArray()) }

    override fun keyPackages(count: Int) = device.keyPackages(count).orFail().map { it.toByteArray() }

    override fun lastResortKeyPackage() = device.lastResortKeyPackage().orFail().toByteArray()

    override fun accepts(invitee: Invitee) = device.accepts(invitee.userId, invitee.keyPackage.toNSData())

    override fun createGroup(invitees: List<Invitee>): NewGroup =
        device.createGroup(invitees.map { SwiftInvitee(it.userId, it.keyPackage.toNSData()) }).orFail()
            .let { NewGroup(it.group, it.welcome.toByteArray()) }

    override fun joinGroup(welcome: ByteArray, sender: String, pair: Boolean) =
        device.joinGroup(welcome.toNSData(), sender, pair).orFail()

    override fun encrypt(groupId: String, plaintext: ByteArray) = device.encrypt(groupId, plaintext.toNSData()).orFail().toByteArray()

    override fun decrypt(groupId: String, ciphertext: ByteArray) =
        device.decrypt(groupId, ciphertext.toNSData()).orFail().let { OpenedText(it.sender, it.plaintext.toByteArray()) }

    override fun deleteGroup(groupId: String) {
        if (!device.deleteGroup(groupId)) throw CryptoException("a criptografia recusou o pedido")
    }

    override fun safetyNumber(peerUserId: String, peerKey: String) = device.safetyNumber(peerUserId, peerKey).orFail()
}
