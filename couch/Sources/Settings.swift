import Foundation
import Security

/// What the person sets up once. The Claude key lives in the Keychain; the rest in UserDefaults.
enum Settings {
    static let model = "claude-sonnet-5-6"

    /// host:port of the TV's remote.
    static var tvAddress: String {
        get { stored("tvAddress") ?? bundled("DefaultTVAddress") }
        set { store("tvAddress", cleanAddress(newValue)) }
    }

    /// The search page of the site they watch on, with {title} where the title goes. Empty when they have none.
    static var siteSearch: String {
        get { stored("siteSearch") ?? bundled("DefaultSiteSearch") }
        set { store("siteSearch", newValue.trimmingCharacters(in: .whitespacesAndNewlines)) }
    }

    /// The apps the TV listed last time, so Siri knows their names.
    static var tvApps: [TVApp] {
        get { UserDefaults.standard.data(forKey: "tvApps").flatMap { try? JSONDecoder().decode([TVApp].self, from: $0) } ?? [] }
        set {
            guard !newValue.isEmpty, newValue != tvApps else { return }
            UserDefaults.standard.set(try? JSONEncoder().encode(newValue), forKey: "tvApps")
            CouchShortcuts.updateAppShortcutParameters()
        }
    }

    static func cleanAddress(_ s: String) -> String {
        var a = s.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if let r = a.range(of: "://") { a = String(a[r.upperBound...]) }
        a = String(a.prefix { $0 != "/" })
        return a.isEmpty || a.contains(":") ? a : a + ":8080"
    }

    /// The site's search page for a title, or nil if there's no usable site.
    static func siteURL(for title: String, template: String = siteSearch) -> URL? {
        guard template.contains("{title}") else { return nil }
        var allowed = CharacterSet.alphanumerics
        allowed.insert(charactersIn: "-._~")
        guard let t = title.addingPercentEncoding(withAllowedCharacters: allowed),
              let u = URL(string: template.replacingOccurrences(of: "{title}", with: t)), u.host != nil else { return nil }
        return u
    }

    private static func stored(_ k: String) -> String? { UserDefaults.standard.string(forKey: k) }
    private static func store(_ k: String, _ v: String) { UserDefaults.standard.set(v, forKey: k) }
    private static func bundled(_ k: String) -> String { Bundle.main.object(forInfoDictionaryKey: k) as? String ?? "" }

    // MARK: Claude key

    private static let query: [String: Any] = [
        kSecClass as String: kSecClassGenericPassword,
        kSecAttrService as String: "com.simeon.couch",
        kSecAttrAccount as String: "claude-key",
    ]

    static var claudeKey: String? {
        get {
            var q = query
            q[kSecReturnData as String] = true
            var out: CFTypeRef?
            guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let d = out as? Data else { return nil }
            return String(data: d, encoding: .utf8)
        }
        set {
            SecItemDelete(query as CFDictionary)
            guard let v = newValue?.trimmingCharacters(in: .whitespacesAndNewlines), !v.isEmpty else { return }
            var q = query
            q[kSecValueData as String] = Data(v.utf8)
            // Readable while the phone is locked, so "Hey Siri" works from across the room. Never leaves this phone.
            q[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
            SecItemAdd(q as CFDictionary, nil)
        }
    }
}
