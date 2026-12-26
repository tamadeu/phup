import PhupApp
import XCTest

@testable import Phup

/// Duas contas de verdade em um servidor de teste: código do e-mail, cadastro, mensagem cifrada e resposta.
/// Precisa do servidor no ar, com PHUP_DEV_LOG_CODES; o workflow "iPhone" cuida disso.
@MainActor
final class ContaTests: XCTestCase {
    private let environment = ProcessInfo.processInfo.environment

    func testDuasPessoasConversam() async throws {
        guard let server = environment["PHUP_SERVIDOR"], let log = environment["PHUP_REGISTRO"] else {
            throw XCTSkip("sem servidor de teste")
        }
        let folder = NSTemporaryDirectory() + UUID().uuidString
        // Ana fica no lugar da conta do app, para ele abrir já com a conversa.
        let ana = try await enter(PhupPhone(server: server, folder: nil), "ana", "Ana Souza", log)
        let betoPhone = PhupPhone(server: server, folder: folder)
        let beto = try await enter(betoPhone, "beto", "Beto Lima", log)

        let chat = try await ana.startChat(username: "beto")
        ana.send(chatId: chat, text: "Oi, Beto! Chegou aí? 👋", replyTo: nil, preview: false)
        try await wait("a mensagem não chegou") { self.texts(beto, chat).contains("Oi, Beto! Chegou aí? 👋") }
        beto.send(chatId: chat, text: "Chegou! Estou no iPhone.", replyTo: nil, preview: false)
        try await wait("a resposta não chegou") { self.texts(ana, chat).contains("Chegou! Estou no iPhone.") }

        // Fechar e abrir o app não pode perder a conversa nem as chaves.
        let again = PhupPhone(server: server, folder: folder)
        let reopened = try XCTUnwrap(repository(again))
        XCTAssertEqual(texts(reopened, chat), ["Oi, Beto! Chegou aí? 👋", "Chegou! Estou no iPhone."])
    }

    private func enter(_ phone: PhupPhone, _ username: String, _ name: String, _ log: String) async throws -> ChatRepository {
        let accounts = try XCTUnwrap(phone.accounts)
        let email = "\(username)@exemplo.com"
        try await accounts.requestCode(email: email)
        try await accounts.verify(email: email, code: try code(email, log))
        try await accounts.updateProfile(name: name, username: username)
        return try XCTUnwrap(repository(phone))
    }

    /// O servidor de teste escreve o código no registro em vez de mandar o e-mail.
    private func code(_ email: String, _ log: String) throws -> String {
        let text = try String(contentsOfFile: log, encoding: .utf8)
        let found = try XCTUnwrap(text.components(separatedBy: "código de login de \(email): ").last)
        return String(found.prefix(6))
    }

    private func repository(_ phone: PhupPhone) -> ChatRepository? {
        (phone.accounts?.state.value as? AccountStateReady)?.repository
    }

    private func texts(_ repository: ChatRepository, _ chat: String) -> [String] {
        let chats = repository.chats.value as? [Chat] ?? []
        return chats.first { $0.contact.id == chat }?.messages.compactMap { ($0.content as? ContentText)?.text } ?? []
    }

    private func wait(_ problem: String, until done: () -> Bool) async throws {
        for _ in 0..<150 {
            if done() { return }
            try await Task.sleep(nanoseconds: 200_000_000)
        }
        XCTFail(problem)
    }
}
