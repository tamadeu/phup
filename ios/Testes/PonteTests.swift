import XCTest

@testable import Phup

/// A ponte que o código comum usa: o que sai dela precisa abrir no Android, e o contrário também.
final class PonteTests: XCTestCase {
    private let ponte = Criptografia()
    private let key = Data(repeating: 7, count: 32)
    private let nonce = Data(repeating: 9, count: 12)
    private let context = Data("arquivo".utf8)

    func testAesIgualAoDoAndroid() throws {
        let sealed = try XCTUnwrap(ponte.sealAes(plain: Data("foto da praia".utf8), key: key, nonce: nonce, context: context))
        // Feito com o AES/GCM/NoPadding do Java, com a mesma chave.
        XCTAssertEqual(sealed.base64EncodedString(), "Qerw+56UoEHQEKpRh+ACAUa4YtHGE5OUIbF9WAk=")
        XCTAssertEqual(ponte.openAes(sealed: sealed, key: key, nonce: nonce, context: context), Data("foto da praia".utf8))
    }

    func testAesRecusaOQueNaoConfere() throws {
        let sealed = try XCTUnwrap(ponte.sealAes(plain: Data([1, 2, 3]), key: key, nonce: nonce, context: context))
        XCTAssertNil(ponte.openAes(sealed: sealed, key: key, nonce: nonce, context: Data("outro".utf8)))
        XCTAssertNil(ponte.openAes(sealed: sealed, key: Data(repeating: 8, count: 32), nonce: nonce, context: context))
        XCTAssertNil(ponte.openAes(sealed: sealed.dropLast(), key: key, nonce: nonce, context: context))
        XCTAssertNil(ponte.openAes(sealed: Data([1]), key: key, nonce: nonce, context: context))
    }

    func testConversaPelaPonte() throws {
        let ana = try XCTUnwrap(ponte.createDevice(userId: "ana", deviceId: "a1"))
        let beto = try XCTUnwrap(ponte.createDevice(userId: "beto", deviceId: "b1"))
        let package = try XCTUnwrap(beto.keyPackages(count: 1)?.first)
        XCTAssertTrue(ana.accepts(userId: "beto", keyPackage: package))
        XCTAssertFalse(ana.accepts(userId: "carla", keyPackage: package))
        let new = try XCTUnwrap(ana.createGroup(invitees: [.init(userId: "beto", keyPackage: package)]))
        let joined = try XCTUnwrap(beto.joinGroup(welcome: new.welcome, sender: "ana", pair: true))
        XCTAssertEqual(joined.id, new.group.id)
        XCTAssertEqual(joined.members.map(\.userId), ["ana"])

        let sealed = try XCTUnwrap(ana.encrypt(groupId: joined.id, plaintext: Data("oi".utf8)))
        let reopened = try XCTUnwrap(ponte.loadDevice(entries: try XCTUnwrap(beto.takeChanges())))
        let opened = try XCTUnwrap(reopened.decrypt(groupId: joined.id, ciphertext: sealed))
        XCTAssertEqual(opened.sender, "ana")
        XCTAssertEqual(opened.plaintext, Data("oi".utf8))
        XCTAssertNil(reopened.decrypt(groupId: "nenhum", ciphertext: sealed))
        XCTAssertNotNil(ana.safetyNumber(peerUserId: "beto", peerKey: new.group.members[0].key))
        XCTAssertTrue(ana.deleteGroup(groupId: joined.id))
        XCTAssertNil(ana.encrypt(groupId: joined.id, plaintext: Data("oi".utf8)))
    }

    func testChaveDoBackup() throws {
        let salt = Data(repeating: 1, count: 16)
        let derived = try XCTUnwrap(ponte.deriveBackupKey(password: "senha bem comprida", salt: salt))
        XCTAssertEqual(derived.count, 32)
        XCTAssertNotEqual(derived, ponte.deriveBackupKey(password: "outra senha comprida", salt: salt))
    }
}
