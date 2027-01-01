import BackgroundTasks
import Foundation
import UserNotifications

enum Notifications {
    /// Система показує запит лише один раз, далі виклик нічого не робить.
    static func requestPermission() async {
        _ = try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])
    }

    static func blocked() async -> Bool {
        await UNUserNotificationCenter.current().notificationSettings().authorizationStatus == .denied
    }

    static func show(_ address: Address, _ text: String) async {
        let content = UNMutableNotificationContent()
        content.title = "\(address.name): графік змінився"
        content.body = text
        content.sound = .default
        content.threadIdentifier = address.id
        // Однаковий id: нове сповіщення замінює застаріле про ту саму адресу.
        let request = UNNotificationRequest(identifier: address.id, content: content, trigger: nil)
        try? await UNUserNotificationCenter.current().add(request)
    }
}

enum BackgroundRefresh {
    /// Той самий рядок є в Info.plist.
    static let id = "ua.svitlo.app.refresh"

    /// Просимо запуск не раніше ніж за пів години. Коли саме, вирішує iOS.
    static func schedule() {
        let request = BGAppRefreshTaskRequest(identifier: id)
        request.earliestBeginDate = Date(timeIntervalSinceNow: 30 * 60)
        try? BGTaskScheduler.shared.submit(request)
    }
}
