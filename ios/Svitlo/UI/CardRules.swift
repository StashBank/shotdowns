import Foundation

struct ScheduleCard: Equatable, Identifiable {
    var address: Address
    var schedule: Schedule?
    var savedAt: Date?
    var loading = false
    /// Оновити не вдалося, показано збережене.
    var stale = false
    var error: String?

    var id: String { address.id }

    /// Чи треба тягнути графік з ДТЕК, чи вистачить збереженого.
    func needsRefresh(_ now: Date) -> Bool {
        guard schedule != nil, !stale, let savedAt else { return true }
        return !(0..<30 * 60).contains(now.timeIntervalSince(savedAt))
    }
}

func oldestSavedAt(_ cards: [ScheduleCard]) -> Date? {
    cards.filter { $0.schedule != nil }.compactMap(\.savedAt).min()
}

func guestAddressesToUpload(_ local: [Address], known: Set<String>) -> [Address] {
    local.filter { address in
        !known.contains(address.id)
            && [address.id, address.name, address.city, address.street, address.house].allSatisfy { !$0.trimmed.isEmpty }
    }
}

func applyRemote(_ cards: [ScheduleCard], _ remote: [Address], _ cache: [String: CachedSchedule]) -> [ScheduleCard] {
    remote.map { address in
        guard var card = cards.first(where: { $0.id == address.id }) else {
            let cached = cache[address.id]
            return ScheduleCard(
                address: address, schedule: cached?.schedule, savedAt: cached?.savedAt, stale: cached != nil
            )
        }
        guard card.address.samePlace(as: address) else { return ScheduleCard(address: address) }
        card.address = address
        return card
    }
}

func visibleSuggestions(_ all: [String], _ query: String, whenBlank: Bool = true) -> [String] {
    let query = query.trimmed
    if query.isEmpty { return whenBlank ? Array(all.prefix(8)) : [] }
    let matched = all.filter { $0.localizedCaseInsensitiveContains(query) }
    if matched.count == 1, matched[0].same(as: query) { return [] }
    return Array(matched.prefix(8))
}
