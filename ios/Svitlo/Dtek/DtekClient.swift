import Foundation
import Observation
import WebKit

/// ДТЕК віддає графік лише з браузера: сторінка ставить cookie Imperva і CSRF.
/// WebView відкриває /ua/shutdowns і викликає той самий /ua/ajax, що й сайт.
@MainActor
@Observable
final class DtekClient: NSObject {
    /// Показати вікно ДТЕК, щоб людина пройшла перевірку.
    private(set) var showBrowser = false

    @ObservationIgnored private(set) lazy var webView = makeWebView()
    @ObservationIgnored private var pageReady = false
    @ObservationIgnored private var openedAt = Date.distantPast
    @ObservationIgnored private var loadError: String?
    @ObservationIgnored private var tail: Task<Void, Never>?
    @ObservationIgnored private var recent: [String: (at: Date, payload: Payload)] = [:]

    private static let page = URL(string: "https://www.dtek-krem.com.ua/ua/shutdowns")!

    func invalidate() {
        pageReady = false
        showBrowser = true
    }

    func fetchStreets() async throws -> Payload {
        try await ajax("getStreets", [:])
    }

    func street(city: String, street: String, fresh: Bool) async throws -> Payload {
        let key = city.trimmed + "\n" + street.trimmed
        if !fresh, let hit = recent[key], Date.now.timeIntervalSince(hit.at) < 10 * 60 { return hit.payload }
        let payload = try await ajax("getHomeNum", [
            "city": city.trimmed,
            "street": street.trimmed,
            "updateFact": Kyiv.format(.now, "dd.MM.yyyy HH:mm"),
        ])
        if recent.count > 20 { recent.removeAll() }
        recent[key] = (.now, payload)
        return payload
    }

    /// Запити йдуть по одному: сторінка спільна.
    private func ajax(_ method: String, _ fields: [String: String]) async throws -> Payload {
        let previous = tail
        let work = Task { @MainActor in
            await previous?.value
            try Task.checkCancellation()
            return try await self.request(method, fields)
        }
        tail = Task { _ = await work.result }
        return try await withTaskCancellationHandler {
            try await work.value
        } onCancel: {
            work.cancel()
        }
    }

    private func request(_ method: String, _ fields: [String: String]) async throws -> Payload {
        var last = DtekError.failed("невідома помилка")
        for attempt in 0..<2 {
            do {
                try await openPage(force: attempt > 0)
                return try await post(method, fields)
            } catch let error as DtekError {
                last = error
            } catch {
                try Task.checkCancellation()
                last = .failed(error.localizedDescription)
            }
            pageReady = false
            if case .page(Self.notOpened) = last { throw last }
        }
        let text = last.localizedDescription
        if text.contains("Incapsula") {
            showBrowser = true
            throw DtekError.failed("ДТЕК закрив доступ. Пройдіть перевірку у вікні браузера.")
        }
        let message = "ДТЕК не відповів: \(text.prefix(180))"
        if case .page = last { throw DtekError.page(message) }
        throw DtekError.failed(message)
    }

    private func post(_ method: String, _ fields: [String: String]) async throws -> Payload {
        let reply = try await script(Self.ajaxScript, ["method": method, "fields": fields], limit: 30)
        guard let reply else { throw DtekError.failed("ДТЕК не відповів вчасно") }
        guard let envelope = Payload(text: reply) else {
            throw DtekError.failed("ДТЕК повернув незрозумілу відповідь")
        }
        if envelope.json.flag("ok", default: false),
           let payload = envelope.json.child("json"),
           payload.flag("result", default: true) {
            return Payload(payload)
        }
        throw DtekError.failed(String((envelope.json.text("text") ?? "порожня відповідь").prefix(180)))
    }

    private func openPage(force: Bool) async throws {
        if !force, pageReady, Date.now.timeIntervalSince(openedAt) < 30 * 60,
           let page = try? await probe(), page.isReady {
            showBrowser = false
            return
        }
        try Task.checkCancellation()
        load()
        try await waitForToken()
    }

    private func load() {
        loadError = nil
        webView.load(URLRequest(url: Self.page, timeoutInterval: 60))
    }

    private func waitForToken() async throws {
        let started = Date.now
        var reloaded = false
        while true {
            let waited = Date.now.timeIntervalSince(started)
            // Людині на перевірку треба більше часу, ніж сторінці на завантаження.
            if waited > (reloaded ? 120 : 60) { break }
            let page = (try? await probe()) ?? PageState()
            try Task.checkCancellation()
            if page.isReady {
                pageReady = true
                openedAt = .now
                showBrowser = false
                return
            }
            if let loadError { throw DtekError.page("сторінка не завантажилась, \(loadError)") }
            if page.challenge, !reloaded {
                reloaded = true
                showBrowser = true
                load()
            } else if page.challenge || waited >= 8 {
                showBrowser = true
            }
            try await Task.sleep(for: .milliseconds(400))
        }
        showBrowser = true
        throw DtekError.page(Self.notOpened)
    }

    private struct PageState {
        var token = ""
        var href = ""
        var challenge = false

        var isReady: Bool {
            !token.isEmpty && href.contains("dtek-krem.com.ua") && !href.localizedCaseInsensitiveContains("incapsula")
        }
    }

    private func probe() async throws -> PageState? {
        guard let text = try await script(Self.probeScript, [:], limit: 5),
              let json = Payload(text: text)?.json else { return nil }
        return PageState(
            token: json.text("token") ?? "",
            href: json.text("href") ?? "",
            challenge: json.flag("challenge", default: false)
        )
    }

    private func script(_ body: String, _ arguments: [String: Any], limit: Double) async throws -> String? {
        let web = webView
        return try await withLimit(limit) {
            try await web.callAsyncJavaScript(body, arguments: arguments, in: nil, contentWorld: .page) as? String ?? ""
        }
    }

    private func makeWebView() -> WKWebView {
        let config = WKWebViewConfiguration()
        // Без цього сайт бачить невідомий браузер, а не Safari, на якому WebView і працює.
        config.applicationNameForUserAgent = "Version/18.0 Mobile/15E148 Safari/604.1"
        // WebView здебільшого за межами екрана, але має працювати.
        config.preferences.inactiveSchedulingPolicy = .none
        config.preferences.javaScriptCanOpenWindowsAutomatically = false
        let web = WKWebView(frame: CGRect(x: 0, y: 0, width: 390, height: 640), configuration: config)
        web.navigationDelegate = self
        return web
    }

    private static let notOpened = "ДТЕК не відкрився. Пройдіть перевірку у вікні або спробуйте ще раз."

    private static let ajaxScript = """
    try {
      const token = document.querySelector('meta[name="csrf-token"]')?.content || "";
      const url = document.querySelector('meta[name="ajaxUrl"]')?.content || "/ua/ajax";
      const body = new URLSearchParams();
      body.append("method", method);
      Object.entries(fields).forEach(([name, value], i) => {
        body.append(`data[${i}][name]`, name);
        body.append(`data[${i}][value]`, value);
      });
      const r = await fetch(url, {
        method: "POST",
        credentials: "same-origin",
        headers: {
          "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8",
          "X-Requested-With": "XMLHttpRequest",
          "X-CSRF-Token": token
        },
        body
      });
      const text = await r.text();
      let json = null;
      try { json = JSON.parse(text); } catch (e) {}
      return JSON.stringify({ok: r.ok, json, text: text.slice(0, 300)});
    } catch (e) {
      return JSON.stringify({ok: false, text: String(e)});
    }
    """

    private static let probeScript = """
    const token = document.querySelector('meta[name="csrf-token"]')?.content || "";
    const href = String(location.href || "");
    const text = [document.title, href, (document.body?.innerText || "").slice(0, 500)].join(" ");
    const frame = document.querySelector('iframe[src*="Incapsula"]');
    const challenge = !token && (!!frame || /incapsula|imperva/i.test(text));
    return JSON.stringify({token, href, challenge});
    """
}

extension DtekClient: WKNavigationDelegate {
    func webView(
        _ webView: WKWebView, decidePolicyFor action: WKNavigationAction,
        decisionHandler: @escaping @MainActor (WKNavigationActionPolicy) -> Void
    ) {
        let scheme = action.request.url?.scheme?.lowercased() ?? ""
        decisionHandler(["https", "about", "blob", "data"].contains(scheme) ? .allow : .cancel)
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        guard (error as NSError).code != NSURLErrorCancelled else { return }
        loadError = String(error.localizedDescription.prefix(120))
    }

    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
        pageReady = false
        loadError = "вікно ДТЕК перезапущено"
    }
}
