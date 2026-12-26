import PhupApp
import SwiftUI

@main
struct PhupMain: App {
    private let phone: PhupPhone

    init() {
        IosCryptoKt.useCrypto(crypto: Criptografia())
        // Nos testes, outro servidor pode ser pedido ao abrir o app. Vazio, ele mostra dados fictícios.
        let server = ProcessInfo.processInfo.environment["PHUP_SERVIDOR"] ?? Bundle.main.object(forInfoDictionaryKey: "PhupServidor") as? String
        phone = PhupPhone(server: server, folder: nil)
    }

    var body: some Scene {
        WindowGroup {
            // As telas cuidam sozinhas do espaço do teclado e das barras.
            Screens(phone: phone).ignoresSafeArea()
        }
    }
}

private struct Screens: UIViewControllerRepresentable {
    let phone: PhupPhone

    func makeUIViewController(context: Context) -> UIViewController {
        phone.screen()
    }

    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}
