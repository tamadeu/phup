package br.com.kobbo.phup.data

import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import uniffi.phup_crypto.Change
import uniffi.phup_crypto.Device
import uniffi.phup_crypto.InternalException
import uniffi.phup_crypto.Invitee as NativeInvitee

actual object Crypto {
    private const val TAG_BITS = 128
    private val random = SecureRandom()

    actual fun createDevice(userId: String, deviceId: String): CryptoDevice = native { NativeDevice(Device.create(userId, deviceId)) }

    actual fun loadDevice(entries: List<KeyChange>): CryptoDevice =
        native { NativeDevice(Device.load(entries.map { Change(it.key, it.value) })) }

    actual fun deriveBackupKey(password: String, salt: ByteArray): ByteArray =
        native { uniffi.phup_crypto.deriveBackupKey(password, salt) }

    actual fun randomBytes(count: Int): ByteArray = ByteArray(count).also(random::nextBytes)

    actual fun sha256(content: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(content)

    actual fun md5(content: ByteArray): ByteArray = MessageDigest.getInstance("MD5").digest(content)

    actual fun sealAes(plain: ByteArray, key: ByteArray, nonce: ByteArray, context: ByteArray): ByteArray =
        cipher(Cipher.ENCRYPT_MODE, key, nonce, context).doFinal(plain)

    actual fun openAes(sealed: ByteArray, key: ByteArray, nonce: ByteArray, context: ByteArray): ByteArray? = try {
        cipher(Cipher.DECRYPT_MODE, key, nonce, context).doFinal(sealed)
    } catch (_: GeneralSecurityException) {
        null
    }

    private fun cipher(mode: Int, key: ByteArray, nonce: ByteArray, context: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            updateAAD(context)
        }
}

private class NativeDevice(private val device: Device) : CryptoDevice {
    override fun takeChanges() = native { device.takeChanges().map { KeyChange(it.key, it.value) } }

    override fun keyPackages(count: Int) = native { device.keyPackages(count.toUInt()) }

    override fun lastResortKeyPackage() = native { device.lastResortKeyPackage() }

    override fun accepts(invitee: Invitee) = native { device.accepts(NativeInvitee(invitee.userId, invitee.keyPackage)) }

    override fun createGroup(invitees: List<Invitee>) = native {
        val new = device.createGroup(invitees.map { NativeInvitee(it.userId, it.keyPackage) })
        NewGroup(new.group.toCommon(), new.welcome)
    }

    override fun joinGroup(welcome: ByteArray, sender: String, pair: Boolean) =
        native { device.joinGroup(welcome, sender, pair).toCommon() }

    override fun encrypt(groupId: String, plaintext: ByteArray) = native { device.encrypt(groupId, plaintext) }

    override fun decrypt(groupId: String, ciphertext: ByteArray) =
        native { device.decrypt(groupId, ciphertext).let { OpenedText(it.sender, it.plaintext) } }

    override fun deleteGroup(groupId: String) = native { device.deleteGroup(groupId) }

    override fun safetyNumber(peerUserId: String, peerKey: String) = native { device.safetyNumber(peerUserId, peerKey) }

    private fun uniffi.phup_crypto.Group.toCommon() = CryptoGroup(id, members.map { CryptoMember(it.userId, it.key) })
}

private inline fun <T> native(block: () -> T): T = try {
    block()
} catch (e: uniffi.phup_crypto.CryptoException) {
    throw CryptoException(e.message.orEmpty(), e)
} catch (e: InternalException) {
    throw CryptoException(e.message.orEmpty(), e)
}
