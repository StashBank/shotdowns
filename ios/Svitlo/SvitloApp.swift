import SwiftUI

@main
struct SvitloApp: App {
    @Environment(\.scenePhase) private var phase
    private let model = ScheduleModel.shared
    private let offline = LaunchMode.isOffline

    var body: some Scene {
        WindowGroup {
            RootView(model: model)
                .onAppear(perform: LaunchMode.prepare)
                .task(id: phase) {
                    guard phase == .active, !offline else { return }
                    await model.checkNotifications()
                    while !Task.isCancelled {
                        model.refreshIfStale()
                        await model.checkForUpdate()
                        try? await Task.sleep(for: .seconds(5 * 60))
                    }
                }
        }
        .onChange(of: phase) { _, phase in
            if phase == .background, !offline { BackgroundRefresh.schedule() }
        }
        .backgroundTask(.appRefresh(BackgroundRefresh.id)) {
            // Спершу наступний запуск: якщо iOS перерве цей, ланцюжок не обірветься.
            BackgroundRefresh.schedule()
            await ScheduleModel.shared.backgroundRefresh()
        }
    }
}

/// У тестах застосунок не ходить у мережу, а з ключем -demo показує приклад для знімків екрана.
enum LaunchMode {
    static var isOffline: Bool {
        #if DEBUG
        let process = ProcessInfo.processInfo
        return process.arguments.contains("-demo") || process.environment["XCTestConfigurationFilePath"] != nil
        #else
        return false
        #endif
    }

    @MainActor
    static func prepare() {
        #if DEBUG
        let arguments = ProcessInfo.processInfo.arguments
        guard let index = arguments.firstIndex(of: "-demo") else { return }
        let routes: [String: Route] = ["editor": .editor, "login": .login]
        let screen = arguments.dropFirst(index + 1).first ?? ""
        ScheduleModel.shared.showDemo(routes[screen], offline: screen == "offline")
        #endif
    }
}
