import Foundation

struct ApiError: LocalizedError, Equatable {
    var status: Int
    var message: String
    var code: String?

    var errorDescription: String? { message }
    var needsLogin: Bool { code == "auth" }

    init(status: Int, body: Data) {
        let json = (try? JSONSerialization.jsonObject(with: body)) as? [String: Any]
        self.status = status
        message = json?.text("detail") ?? "Помилка \(status)"
        code = json?.text("code")
    }
}

struct OfflineError: LocalizedError {
    var errorDescription: String? { "Немає з’єднання з інтернетом" }
}

struct SvitloApi: Sendable {
    var base = URL(string: "https://svitlo-vyshneve.duckdns.org/api/")!
    var session = URLSession.shared

    func login(nickname: String, password: String) async throws -> AuthResponse {
        try await auth("login", nickname, password)
    }

    func register(nickname: String, password: String) async throws -> AuthResponse {
        try await auth("register", nickname, password)
    }

    func logout(token: String) async throws {
        _ = try await call("POST", "logout", token: token)
    }

    func changePassword(token: String, current: String, new: String) async throws {
        let body = try JSONEncoder().encode(["current_password": current, "new_password": new])
        _ = try await call("POST", "password", body: body, token: token)
    }

    func listFilters(token: String) async throws -> [Address] {
        try JSONDecoder().decode([Address].self, from: try await call("GET", "filters", token: token))
    }

    func saveFilter(token: String, address: Address) async throws -> Address {
        let body = try JSONEncoder().encode(address)
        return try JSONDecoder().decode(Address.self, from: try await call("POST", "filters", body: body, token: token))
    }

    func deleteFilter(token: String, id: String) async throws {
        _ = try await call("DELETE", "filters/\(id)", token: token)
    }

    /// Відповідь ДТЕК як є, щоб вебверсія показувала той самий графік.
    func pushSchedule(token: String, city: String, street: String, payload: Payload) async throws {
        let body = try Self.scheduleBody(city: city, street: street, payload: payload)
        _ = try await call("POST", "schedule", body: body, token: token)
    }

    static func scheduleBody(city: String, street: String, payload: Payload) throws -> Data {
        try JSONSerialization.data(withJSONObject: [
            "city": city.trimmed, "street": street.trimmed, "payload": payload.json,
        ] as [String: Any])
    }

    /// Графік, який уже є на сервері. Запасний варіант для фону, коли ДТЕК не відкрився.
    func lookup(_ address: Address) async throws -> CachedSchedule? {
        let data = try await call("GET", "lookup", query: [
            URLQueryItem(name: "city", value: address.city),
            URLQueryItem(name: "street", value: address.street),
            URLQueryItem(name: "house", value: address.house),
        ])
        return Payload(data: data).flatMap(parseLookup)
    }

    private func auth(_ path: String, _ nickname: String, _ password: String) async throws -> AuthResponse {
        let body = try JSONEncoder().encode(["nickname": nickname, "password": password])
        return try JSONDecoder().decode(AuthResponse.self, from: try await call("POST", path, body: body))
    }

    private func call(
        _ method: String, _ path: String, query: [URLQueryItem] = [], body: Data? = nil, token: String = ""
    ) async throws -> Data {
        var url = base.appending(path: path)
        if !query.isEmpty { url.append(queryItems: query) }
        var request = URLRequest(url: url, timeoutInterval: 20)
        request.httpMethod = method
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        if !token.isEmpty { request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        if let body {
            request.httpBody = body
            request.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        }
        do {
            let (data, response) = try await session.data(for: request)
            let status = (response as? HTTPURLResponse)?.statusCode ?? 0
            guard (200..<300).contains(status) else { throw ApiError(status: status, body: data) }
            return data
        } catch let error as URLError {
            if error.code == .cancelled { throw CancellationError() }
            throw OfflineError()
        }
    }
}
