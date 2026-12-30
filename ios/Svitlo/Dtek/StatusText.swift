import Foundation

enum Power { case on, off, maybe }

struct Status: Equatable {
    /// nil, якщо графіка на сьогодні немає.
    var power: Power?
    var text: String

    static let unknown = Status(power: nil, text: "Графіка на сьогодні немає")
}

/// Поділ години на половини, як на сайті Світло. Невідоме значення означає, що світло є.
func slotHalves(_ slot: String) -> (first: Power, second: Power) {
    switch slot {
    case "no": (.off, .off)
    case "maybe": (.maybe, .maybe)
    case "first": (.off, .on)
    case "second": (.on, .off)
    case "mfirst": (.maybe, .on)
    case "msecond": (.on, .maybe)
    default: (.on, .on)
    }
}

func dayHalves(_ day: DaySchedule) -> [Power] {
    day.slots.flatMap { slot in
        let halves = slotHalves(slot)
        return [halves.first, halves.second]
    }
}

func clock(_ minutes: Int) -> String {
    String(format: "%02d:%02d", minutes / 60 % 24, minutes % 60)
}

func statusOf(_ days: [DaySchedule], now: Date) -> Status {
    let today = Kyiv.day(now)
    guard let start = days.firstIndex(where: { $0.date == today }) else { return .unknown }
    let halves = days[start...].flatMap(dayHalves)
    let index = Kyiv.minute(now) / 30
    guard halves.indices.contains(index) else { return .unknown }
    let current = halves[index]
    let change = halves[index...].firstIndex { $0 != current }.map { half in
        (half >= 48 ? "завтра " : "") + clock(half * 30)
    }
    let text = switch current {
    case .off: change.map { "Світла немає, увімкнуть о \($0)" } ?? "Світла немає"
    case .maybe: change.map { "Можливе відключення до \($0)" } ?? "Можливе відключення"
    case .on: change.map { "Світло є до \($0)" } ?? "Світло є, відключень у графіку немає"
    }
    return Status(power: current, text: text)
}

func powerLabel(_ power: Power) -> String {
    switch power {
    case .on: "світло є"
    case .off: "світла немає"
    case .maybe: "можливе відключення"
    }
}

func hourDescription(_ hour: Int, _ slot: String) -> String {
    let (first, second) = slotHalves(slot)
    let label = first == second ? powerLabel(first) : "\(powerLabel(first)), потім \(powerLabel(second))"
    return "\(clock(hour * 60))–\(clock((hour + 1) * 60)), \(label)"
}

func dayLabel(_ date: String, now: Date) -> String {
    let shown = Kyiv.parse(date, "yyyy-MM-dd").map { Kyiv.format($0, "dd.MM") } ?? date
    if date == Kyiv.day(now) { return "Сьогодні, \(shown)" }
    if date == Kyiv.nextDay(now) { return "Завтра, \(shown)" }
    return shown
}

func infoNote(_ schedule: Schedule) -> String? {
    guard let start = schedule.startDate else { return nil }
    let kind = schedule.subType ?? schedule.type ?? "Відключення"
    return schedule.endDate.map { "\(kind): \(start) – \($0)" } ?? "\(kind): \(start)"
}

func scheduleNote(_ schedule: Schedule) -> String {
    let name = schedule.lines.count == 1 ? schedule.lines[0].name : ""
    guard let updated = schedule.updated else { return name }
    return name.isEmpty ? "Оновлено \(updated)" : "\(name), оновлено \(updated)"
}
