import PhupApp
import SwiftUI

@main
struct PhupMain: App {
    init() {
        IosCryptoKt.useCrypto(crypto: Criptografia())
    }

    var body: some Scene {
        WindowGroup {
            // As telas cuidam sozinhas do espaço do teclado e das barras.
            Screens().ignoresSafeArea()
        }
    }
}

private struct Screens: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}
