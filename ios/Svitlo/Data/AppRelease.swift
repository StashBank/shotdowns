import Foundation

/// Реліз ios-latest оновлює .github/workflows/ios.yml. Ті самі адреси використовують AltStore і сайт.
enum AppRelease {
    static let page = URL(string: "https://github.com/StashBank/shotdowns/releases/tag/ios-latest")!
    private static let source = URL(string: "https://github.com/StashBank/shotdowns/releases/download/ios-latest/altstore.json")!

    static var installed: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "0"
    }

    /// nil, якщо встановлено останню версію.
    static func newer() async throws -> String? {
        let request = URLRequest(url: source, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 15)
        let (data, _) = try await URLSession.shared.data(for: request)
        guard let latest = Payload(data: data).flatMap(version(in:)), isNewer(latest, than: installed) else { return nil }
        return latest
    }

    static func version(in source: Payload) -> String? {
        let app = (source.json["apps"] as? [[String: Any]])?.first
        return (app?["versions"] as? [[String: Any]])?.first?.text("version")
    }

    static func isNewer(_ latest: String, than current: String) -> Bool {
        latest.compare(current, options: .numeric) == .orderedDescending
    }
}
