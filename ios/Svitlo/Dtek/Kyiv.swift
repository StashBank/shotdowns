import Foundation

enum Kyiv {
    static let zone = TimeZone(identifier: "Europe/Kyiv") ?? TimeZone(identifier: "Europe/Kiev")!

    static let calendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = zone
        return calendar
    }()

    /// yyyy-MM-dd
    static func day(_ date: Date) -> String { format(date, "yyyy-MM-dd") }

    static func nextDay(_ date: Date) -> String {
        day(calendar.date(byAdding: .day, value: 1, to: date) ?? date)
    }

    static func minute(_ date: Date) -> Int {
        let parts = calendar.dateComponents([.hour, .minute], from: date)
        return (parts.hour ?? 0) * 60 + (parts.minute ?? 0)
    }

    static func format(_ date: Date, _ pattern: String) -> String { formatter(pattern).string(from: date) }

    static func parse(_ text: String, _ pattern: String) -> Date? { formatter(pattern).date(from: text) }

    private static func formatter(_ pattern: String) -> DateFormatter {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.calendar = calendar
        formatter.timeZone = zone
        formatter.dateFormat = pattern
        return formatter
    }
}
