import Foundation

struct Address: Codable, Equatable, Identifiable, Sendable {
    var id: String
    var name: String
    var city: String
    var street: String
    var house: String
    /// Чи сповіщати про зміни цього графіка.
    var notify = true

    func samePlace(as other: Address) -> Bool {
        city == other.city && street == other.street && house == other.house
    }
}

extension Address {
    /// Без notify приходять адреси, збережені старою версією, і відповіді старого сервера.
    init(from decoder: Decoder) throws {
        let box = try decoder.container(keyedBy: CodingKeys.self)
        id = try box.decode(String.self, forKey: .id)
        name = try box.decode(String.self, forKey: .name)
        city = try box.decode(String.self, forKey: .city)
        street = try box.decode(String.self, forKey: .street)
        house = try box.decode(String.self, forKey: .house)
        notify = try box.decodeIfPresent(Bool.self, forKey: .notify) ?? true
    }
}

struct DaySchedule: Codable, Equatable, Sendable {
    /// Дата за Києвом, yyyy-MM-dd.
    var date: String
    var slots: [String] = []
}

struct LineSchedule: Codable, Equatable, Sendable {
    var group: String?
    var name = "Графік"
    var days: [DaySchedule] = []
}

struct Schedule: Codable, Equatable, Sendable {
    var lines: [LineSchedule] = []
    var type: String?
    var subType: String?
    var startDate: String?
    var endDate: String?
    var updated: String?
}

struct CachedSchedule: Codable, Sendable {
    var schedule: Schedule
    var savedAt: Date
}

struct AccountUser: Codable, Equatable, Sendable {
    var id: String
    var nickname: String
}

struct AuthResponse: Codable, Sendable {
    var token: String
    var user: AccountUser
}

struct Persisted: Codable, Sendable {
    var addresses: [Address] = []
    var schedules: [String: CachedSchedule] = [:]
    var streets: [String: [String]] = [:]
    var streetsSavedAt: Date?
    var sessionToken = ""
    var user: AccountUser?
    var guestAddresses: [Address] = []

    init() {}

    /// Поле, додане в новій версії, не має стирати збережене старою.
    init(from decoder: Decoder) throws {
        let box = try decoder.container(keyedBy: CodingKeys.self)
        addresses = try box.decodeIfPresent([Address].self, forKey: .addresses) ?? []
        schedules = try box.decodeIfPresent([String: CachedSchedule].self, forKey: .schedules) ?? [:]
        streets = try box.decodeIfPresent([String: [String]].self, forKey: .streets) ?? [:]
        streetsSavedAt = try box.decodeIfPresent(Date.self, forKey: .streetsSavedAt)
        sessionToken = try box.decodeIfPresent(String.self, forKey: .sessionToken) ?? ""
        user = try box.decodeIfPresent(AccountUser.self, forKey: .user)
        guestAddresses = try box.decodeIfPresent([Address].self, forKey: .guestAddresses) ?? []
    }
}
