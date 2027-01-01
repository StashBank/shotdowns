import Foundation

/// Текст сповіщення, якщо графік на сьогодні чи завтра змінився. Інакше nil.
///
/// Години, що вже минули, не рахуються. День, якого раніше не було, порівнюється з днем
/// без відключень: поява порожнього графіка на завтра нікому не цікава.
func scheduleChange(from old: Schedule, to new: Schedule, now: Date) -> String? {
    let days = [(Kyiv.day(now), "Сьогодні", Kyiv.minute(now) / 30), (Kyiv.nextDay(now), "Завтра", 0)]
    var notes: [String] = []
    for (date, label, from) in days {
        for line in new.lines {
            guard let day = line.days.first(where: { $0.date == date }) else { continue }
            let before = old.lines.first { $0.group == line.group }?.days.first { $0.date == date }
            let was = before.map(dayHalves) ?? Array(repeating: .on, count: 48)
            let halves = dayHalves(day)
            guard was.dropFirst(from) != halves.dropFirst(from) else { continue }
            let prefix = new.lines.count > 1 ? "\(line.name). " : ""
            notes.append("\(prefix)\(label) \(outages(halves, from: from)).")
        }
    }
    return notes.isEmpty ? nil : notes.joined(separator: "\n")
}

/// «без світла 10:00–14:00, можливі відключення 18:00–20:00»
private func outages(_ halves: [Power], from: Int) -> String {
    var off: [String] = []
    var maybe: [String] = []
    var start = 0
    while start < halves.count {
        let power = halves[start]
        let end = halves[start...].firstIndex { $0 != power } ?? halves.count
        if power != .on, end > from {
            let range = "\(clock(start * 30))–\(clock(end * 30))"
            if power == .off { off.append(range) } else { maybe.append(range) }
        }
        start = end
    }
    let parts = [
        off.isEmpty ? nil : "без світла " + off.joined(separator: ", "),
        maybe.isEmpty ? nil : "можливі відключення " + maybe.joined(separator: ", "),
    ].compactMap { $0 }
    return parts.isEmpty ? "відключень більше немає" : parts.joined(separator: ", ")
}
