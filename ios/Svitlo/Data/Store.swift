import Foundation

struct Store: Sendable {
    let file: URL

    init(file: URL = URL.applicationSupportDirectory.appending(path: "svitlo.json")) {
        self.file = file
    }

    /// Кидає помилку, лише якщо файл є, але прочитати його зараз не можна (телефон ще не розблоковували).
    /// Тоді писати поверх нього не можна, щоб не стерти адреси.
    func read() throws -> Persisted {
        guard FileManager.default.fileExists(atPath: file.path) else { return Persisted() }
        let data = try Data(contentsOf: file)
        return (try? JSONDecoder().decode(Persisted.self, from: data)) ?? Persisted()
    }

    func write(_ value: Persisted) throws {
        try FileManager.default.createDirectory(
            at: file.deletingLastPathComponent(), withIntermediateDirectories: true
        )
        // Фонове оновлення читає і пише файл, коли екран заблоковано.
        try JSONEncoder().encode(value).write(
            to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication]
        )
    }
}
