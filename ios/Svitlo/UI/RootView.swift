import SwiftUI
import WebKit

struct RootView: View {
    @Bindable var model: ScheduleModel

    var body: some View {
        let browser = model.client.showBrowser
        VStack(spacing: 0) {
            NavigationStack(path: $model.path) {
                ScheduleView(model: model)
                    .navigationDestination(for: Route.self) { route in
                        switch route {
                        case .editor: AddressEditorView(model: model)
                        case .login: LoginView(model: model)
                        case .account: AccountView(model: model)
                        }
                    }
            }
            if browser {
                VStack(alignment: .leading, spacing: 8) {
                    Text("ДТЕК перевіряє з’єднання. Якщо з’явиться перевірка, пройдіть її у вікні нижче.")
                        .font(.subheadline)
                    Button("Спробувати ще раз", action: model.retry)
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Palette.surface)
            }
            // Вікно ДТЕК завжди в ієрархії, інакше iOS зупиняє сторінку. Поки перевірки немає, воно невидиме.
            Color.clear
                .frame(height: browser ? 300 : 0)
                .overlay(alignment: .top) {
                    DtekWindow(client: model.client)
                        .frame(height: browser ? 300 : 640)
                        .offset(y: browser ? 0 : 4000)
                        .allowsHitTesting(browser)
                        .accessibilityHidden(!browser)
                }
        }
        .tint(Palette.accent)
        .foregroundStyle(Palette.text)
        .background(Palette.background)
    }
}

private struct DtekWindow: UIViewRepresentable {
    var client: DtekClient

    func makeUIView(context: Context) -> WKWebView { client.webView }

    func updateUIView(_ view: WKWebView, context: Context) {}
}
