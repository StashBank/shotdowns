import Foundation

enum DtekError: LocalizedError, Equatable {
    case failed(String)
    /// Сторінка ДТЕК не відкрилася, тож інші вулиці теж не завантажаться.
    case page(String)
    case houseNotFound(String)

    var errorDescription: String? {
        switch self {
        case .failed(let message), .page(let message): message
        case .houseNotFound(let house): "Будинок «\(house)» не знайдено на цій вулиці"
        }
    }
}

func queueName(_ group: String?) -> String {
    guard let group, !group.trimmed.isEmpty else { return "Графік" }
    return group.hasPrefix("GPV") ? "Черга " + group.dropFirst(3) : group
}

private let ukrainian = Locale(identifier: "uk_UA")

func sortedUkrainian(_ items: some Sequence<String>) -> [String] {
    items.sorted { $0.compare($1, locale: ukrainian) == .orderedAscending }
}

func parseStreets(_ payload: Payload) -> [String: [String]] {
    var result: [String: [String]] = [:]
    for (city, value) in payload.json.child("streets") ?? [:] {
        guard let items = value as? [Any] else { continue }
        result[city] = sortedUkrainian(Set(items.compactMap(nonBlank)))
    }
    return result
}

func parseHouses(_ payload: Payload) -> [String] {
    (payload.json.child("data") ?? [:]).keys.sorted {
        $0.count != $1.count ? $0.count < $1.count : $0.lowercased() < $1.lowercased()
    }
}

func parseSchedule(_ payload: Payload, house: String) throws -> Schedule {
    let houses = payload.json.child("data") ?? [:]
    let key = houses[house.trimmed] != nil ? house.trimmed : houses.keys.first { $0.same(as: house) }
    guard let key, let info = houses.child(key) else { throw DtekError.houseNotFound(house.trimmed) }
    let fact = payload.json.child("fact")
    let points = factPoints(fact)
    return Schedule(
        lines: reasons(info["sub_type_reason"]).map { group in
            LineSchedule(
                group: group,
                name: queueName(group),
                days: points.map { DaySchedule(date: $0.date, slots: slots($0.groups, group)) }
            )
        },
        type: info.text("type"),
        subType: info.text("sub_type"),
        startDate: info.text("start_date"),
        endDate: info.text("end_date"),
        updated: fact?.text("update")
    )
}

/// Відповідь /api/lookup нашого сервера.
func parseLookup(_ payload: Payload) -> CachedSchedule? {
    guard let rows = payload.json["lines"] as? [[String: Any]],
          let received = payload.json["received"] as? Double else { return nil }
    let info = payload.json.child("info") ?? [:]
    let schedule = Schedule(
        lines: rows.map { row in
            LineSchedule(
                group: row.text("group"),
                name: row.text("name") ?? "Графік",
                days: (row["days"] as? [[String: Any]] ?? []).compactMap { day in
                    guard let date = day.text("date") else { return nil }
                    return DaySchedule(date: date, slots: day["slots"] as? [String] ?? [])
                }
            )
        },
        type: info.text("type"),
        subType: info.text("sub_type"),
        startDate: info.text("start_date"),
        endDate: info.text("end_date"),
        updated: payload.json.text("updated")
    )
    return CachedSchedule(schedule: schedule, savedAt: Date(timeIntervalSince1970: received / 1000))
}

private func reasons(_ raw: Any?) -> [String?] {
    var found: [String] = []
    for item in (raw as? [Any]) ?? [raw as Any] {
        if let text = nonBlank(item), !found.contains(text) { found.append(text) }
    }
    return found.isEmpty ? [nil] : found
}

private struct Point {
    var epoch: Double
    var date: String
    var groups: [String: Any]
}

private func factPoints(_ fact: [String: Any]?) -> [Point] {
    var best: [String: Point] = [:]
    for (key, value) in fact?.child("data") ?? [:] {
        guard let epoch = Double(key), let groups = value as? [String: Any] else { continue }
        let seconds = epoch > 10_000_000_000 ? epoch / 1000 : epoch
        let date = Kyiv.day(Date(timeIntervalSince1970: seconds))
        if let current = best[date], current.epoch > seconds { continue }
        best[date] = Point(epoch: seconds, date: date, groups: groups)
    }
    return best.values.sorted { $0.epoch < $1.epoch }
}

private func slots(_ groups: [String: Any], _ group: String?) -> [String] {
    let hours = group.flatMap { groups.child($0) }
    return (1...24).map { hours?.text(String($0)) ?? "yes" }
}
