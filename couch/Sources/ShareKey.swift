import CoreImage.CIFilterBuiltins
import LocalAuthentication
import SwiftUI

/// Hands the Claude key from one phone to another: this one shows a code, and the other's Camera opens it in Couch.
enum KeyCode {
    static let scheme = "com.simeon.couch"

    static func link(for key: String) -> String { "\(scheme)://key#\(key)" }

    /// The key in a scanned link, or nil when it isn't one. Anyone can make such a link, so Couch asks before using it.
    static func key(from url: URL) -> String? {
        guard url.scheme?.lowercased() == scheme, url.host() == "key", let k = url.fragment(), k.hasPrefix("sk-ant-"), k.count < 300,
              k.allSatisfy({ $0.isASCII && ($0.isLetter || $0.isNumber || $0 == "-" || $0 == "_") }) else { return nil }
        return k
    }

    static func image(for key: String) -> UIImage? {
        let f = CIFilter.qrCodeGenerator()
        f.message = Data(link(for: key).utf8)
        guard let o = f.outputImage?.transformed(by: CGAffineTransform(scaleX: 10, y: 10)), let c = CIContext().createCGImage(o, from: o.extent) else { return nil }
        return UIImage(cgImage: c)
    }

    /// Face ID or the passcode, so someone who picks up an unlocked phone can't take the key. A phone without a passcode has nothing to ask.
    static func ownerIsHere() async -> Bool {
        let c = LAContext()
        guard c.canEvaluatePolicy(.deviceOwnerAuthentication, error: nil) else { return true }
        return (try? await c.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: "Show your Claude key to another phone")) ?? false
    }
}

struct ShareKeyView: View {
    let key: String
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scene

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 24) {
                    if let i = KeyCode.image(for: key) {
                        Image(uiImage: i).interpolation(.none).resizable().scaledToFit().padding(16)
                            .background(.white, in: RoundedRectangle(cornerRadius: 20)).frame(maxWidth: 320)
                            .accessibilityLabel("Code with your Claude key")
                    }
                    VStack(alignment: .leading, spacing: 12) {
                        Text("1. Install Couch on the other phone.")
                        Text("2. Open its Camera and point it at this code.")
                        Text("3. Tap the yellow button, then Use this key.")
                    }
                    Text("What they ask Couch goes on your Claude bill. Show the code only to someone you trust with that, and don't send a picture of it.")
                        .font(.footnote).foregroundStyle(.secondary)
                }
                .padding(24)
            }
            .navigationTitle("Share your key")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { SwiftUI.Button("Done") { dismiss() } } }
        }
        .tint(.ember)
        .onChange(of: scene) { _, now in if now == .background { dismiss() } }
    }
}
