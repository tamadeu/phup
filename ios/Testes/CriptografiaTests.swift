import XCTest

@testable import Phup

/// A mesma criptografia do Android, chamada pelo Swift e rodando no iPhone.
final class CriptografiaTests: XCTestCase {
    private func pair() throws -> (ana: Device, beto: Device, group: String) {
        let ana = try Device.create(userId: "ana", deviceId: "a1")
        let beto = try Device.create(userId: "beto", deviceId: "b1")
        let invitee = Invitee(userId: "beto", keyPackage: try beto.keyPackages(count: 1)[0])
        let new = try ana.createGroup(invitees: [invitee])
        let joined = try beto.joinGroup(welcome: new.welcome, sender: "ana", pair: true)
        XCTAssertEqual(new.group.id, joined.id)
        return (ana, beto, joined.id)
    }

    func testConversaNosDoisSentidos() throws {
        let (ana, beto, group) = try pair()
        let secret = Data("o segredo do bolo".utf8)
        let sealed = try ana.encrypt(groupId: group, plaintext: secret)
        XCTAssertNil(sealed.range(of: secret))
        let opened = try beto.decrypt(groupId: group, ciphertext: sealed)
        XCTAssertEqual(opened.sender, "ana")
        XCTAssertEqual(opened.plaintext, secret)

        let answer = try beto.encrypt(groupId: group, plaintext: Data("anotado".utf8))
        XCTAssertEqual(try ana.decrypt(groupId: group, ciphertext: answer).plaintext, Data("anotado".utf8))
    }

    func testRecusaConteudoAlterado() throws {
        let (ana, beto, group) = try pair()
        var sealed = try ana.encrypt(groupId: group, plaintext: Data("oi".utf8))
        sealed[sealed.count - 1] ^= 1
        XCTAssertThrowsError(try beto.decrypt(groupId: group, ciphertext: sealed))
    }

    func testReabreComOQueFoiGuardado() throws {
        let (ana, beto, group) = try pair()
        let reopened = try Device.load(entries: beto.takeChanges())
        let sealed = try ana.encrypt(groupId: group, plaintext: Data("ainda aqui".utf8))
        XCTAssertEqual(try reopened.decrypt(groupId: group, ciphertext: sealed).plaintext, Data("ainda aqui".utf8))
    }
}
