import SwiftUI

@main
struct LingJingMatrixApp: App {
    var body: some Scene {
        WindowGroup {
            MainMatrixView()
                .preferredColorScheme(.dark)
        }
    }
}
