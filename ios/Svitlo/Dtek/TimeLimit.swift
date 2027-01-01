import Foundation

/// nil, якщо час вийшов. Не чекає на саму операцію: WebView, чий процес зупинила iOS, може не відповісти ніколи.
@MainActor
func withLimit<T: Sendable>(
    _ seconds: Double, _ operation: @escaping @MainActor () async throws -> T
) async throws -> T? {
    let work = Task { @MainActor in try await operation() }
    let once = Once<T?>()
    return try await withTaskCancellationHandler {
        try await withCheckedThrowingContinuation { continuation in
            once.continuation = continuation
            once.timer = Task { @MainActor in
                try? await Task.sleep(for: .seconds(seconds))
                guard !Task.isCancelled else { return }
                work.cancel()
                once.finish(.success(nil))
            }
            Task { @MainActor in once.finish(await work.result.map { $0 }) }
        }
    } onCancel: {
        work.cancel()
        Task { @MainActor in once.finish(.failure(CancellationError())) }
    }
}

@MainActor
private final class Once<T: Sendable> {
    var continuation: CheckedContinuation<T, Error>?
    var timer: Task<Void, Never>?

    func finish(_ result: Result<T, Error>) {
        timer?.cancel()
        continuation?.resume(with: result)
        continuation = nil
    }
}
