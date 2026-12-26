import CryptoKit
import Foundation
import PhupApp

/// Empresta ao código comum o núcleo em Rust e o AES do sistema. Uma falha volta como nada.
final class Criptografia: SwiftCrypto {
    func createDevice(userId: String, deviceId: String) -> SwiftDevice? {
        (try? Device.create(userId: userId, deviceId: deviceId)).map(Aparelho.init)
    }

    func loadDevice(entries: [SwiftChange]) -> SwiftDevice? {
        (try? Device.load(entries: entries.map { Change(key: $0.key, value: $0.value) })).map(Aparelho.init)
    }

    func deriveBackupKey(password: String, salt: Data) -> Data? {
        try? Phup.deriveBackupKey(password: password, salt: salt)
    }

    func sealAes(plain: Data, key: Data, nonce: Data, context: Data) -> Data? {
        guard let nonce = try? AES.GCM.Nonce(data: nonce),
            let box = try? AES.GCM.seal(plain, using: SymmetricKey(data: key), nonce: nonce, authenticating: context)
        else { return nil }
        return box.ciphertext + box.tag
    }

    func openAes(sealed: Data, key: Data, nonce: Data, context: Data) -> Data? {
        let tag = 16
        guard sealed.count >= tag,
            let nonce = try? AES.GCM.Nonce(data: nonce),
            let box = try? AES.GCM.SealedBox(nonce: nonce, ciphertext: sealed.dropLast(tag), tag: sealed.suffix(tag))
        else { return nil }
        return try? AES.GCM.open(box, using: SymmetricKey(data: key), authenticating: context)
    }
}

private final class Aparelho: SwiftDevice {
    private let device: Device

    init(_ device: Device) {
        self.device = device
    }

    func takeChanges() -> [SwiftChange]? {
        try? device.takeChanges().map { SwiftChange(key: $0.key, value: $0.value) }
    }

    func keyPackages(count: Int32) -> [Data]? {
        try? device.keyPackages(count: UInt32(count))
    }

    func lastResortKeyPackage() -> Data? {
        try? device.lastResortKeyPackage()
    }

    func accepts(userId: String, keyPackage: Data) -> Bool {
        device.accepts(invitee: Invitee(userId: userId, keyPackage: keyPackage))
    }

    func createGroup(invitees: [SwiftInvitee]) -> SwiftNewGroup? {
        guard let new = try? device.createGroup(invitees: invitees.map { Invitee(userId: $0.userId, keyPackage: $0.keyPackage) })
        else { return nil }
        return SwiftNewGroup(group: common(new.group), welcome: new.welcome)
    }

    func joinGroup(welcome: Data, sender: String, pair: Bool) -> CryptoGroup? {
        (try? device.joinGroup(welcome: welcome, sender: sender, pair: pair)).map(common)
    }

    func encrypt(groupId: String, plaintext: Data) -> Data? {
        try? device.encrypt(groupId: groupId, plaintext: plaintext)
    }

    func decrypt(groupId: String, ciphertext: Data) -> SwiftOpened? {
        (try? device.decrypt(groupId: groupId, ciphertext: ciphertext)).map { SwiftOpened(sender: $0.sender, plaintext: $0.plaintext) }
    }

    func deleteGroup(groupId: String) -> Bool {
        (try? device.deleteGroup(groupId: groupId)) != nil
    }

    func safetyNumber(peerUserId: String, peerKey: String) -> String? {
        try? device.safetyNumber(peerUserId: peerUserId, peerKey: peerKey)
    }

    private func common(_ group: Group) -> CryptoGroup {
        CryptoGroup(id: group.id, members: group.members.map { CryptoMember(userId: $0.userId, key: $0.key) })
    }
}
