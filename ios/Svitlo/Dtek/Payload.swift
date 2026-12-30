import Foundation

/// Розібрана відповідь JSON. Після створення не змінюється, тому її можна передавати між потоками.
struct Payload: @unchecked Sendable {
    let json: [String: Any]

    init(_ json: [String: Any]) { self.json = json }

    init?(data: Data) {
        guard let json = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else { return nil }
        self.json = json
    }

    init?(text: String) { self.init(data: Data(text.utf8)) }
}

extension [String: Any] {
    func child(_ key: String) -> [String: Any]? { self[key] as? [String: Any] }

    func text(_ key: String) -> String? { nonBlank(self[key]) }

    func flag(_ key: String, default fallback: Bool) -> Bool { self[key] as? Bool ?? fallback }
}

func nonBlank(_ value: Any?) -> String? {
    let text = (value as? String) ?? (value as? NSNumber)?.stringValue
    guard let text, !text.trimmed.isEmpty else { return nil }
    return text
}

extension String {
    var trimmed: String { trimmingCharacters(in: .whitespacesAndNewlines) }

    func same(as other: String) -> Bool { trimmed.lowercased() == other.trimmed.lowercased() }
}
