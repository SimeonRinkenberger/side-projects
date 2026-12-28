import SwiftUI

@main
struct CouchApp: App {
    @UIApplicationDelegateAdaptor private var playRequests: PlayRequests
    init() { CouchShortcuts.updateAppShortcutParameters() }
    var body: some Scene { WindowGroup { MainView().preferredColorScheme(.dark) } }
}

extension Color {
    // The same colours as the TV's home screen and remote page.
    static let night = Color(red: 10 / 255, green: 11 / 255, blue: 24 / 255)
    static let panel = Color(red: 21 / 255, green: 22 / 255, blue: 44 / 255)
    static let panel2 = Color(red: 30 / 255, green: 31 / 255, blue: 61 / 255)
    static let ember = Color(red: 1, green: 106 / 255, blue: 61 / 255)
    static let cream = Color(red: 244 / 255, green: 241 / 255, blue: 250 / 255)
    static let dim = Color(red: 169 / 255, green: 163 / 255, blue: 198 / 255)
}
