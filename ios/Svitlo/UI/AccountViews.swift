import SwiftUI

struct LoginView: View {
    @Bindable var model: ScheduleModel

    var body: some View {
        Form {
            Section {
                Text("Без входу адреси лишаються лише на цьому пристрої. Після входу вони зберігаються в акаунті і тут.")
                    .font(.footnote)
                    .foregroundStyle(Palette.mute)
                    .listRowBackground(Color.clear)
            }
            section("Увійти", "Увійти", $model.login, new: false, model.submitLogin)
            section("Реєстрація", "Створити акаунт", $model.registration, new: true, model.submitRegistration)
        }
        .scrollContentBackground(.hidden)
        .background(Palette.background)
        .navigationTitle("Акаунт")
        .navigationBarTitleDisplayMode(.inline)
    }

    private func section(
        _ title: String, _ action: String, _ form: Binding<LoginForm>, new: Bool, _ submit: @escaping () -> Void
    ) -> some View {
        Section(title) {
            TextField("Нік", text: form.nickname)
                .textContentType(.username)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
            SecureField("Пароль", text: form.password)
                .textContentType(new ? .newPassword : .password)
                .onSubmit(submit)
            ErrorText(message: form.wrappedValue.error)
            WideButton(title: action, busy: form.wrappedValue.busy, action: submit)
        }
        .disabled(model.login.busy || model.registration.busy)
    }
}

struct AccountView: View {
    @Bindable var model: ScheduleModel
    @State private var confirmLogout = false

    var body: some View {
        Form {
            Section {
                SecureField("Поточний пароль", text: $model.passwords.current).textContentType(.password)
                SecureField("Новий пароль", text: $model.passwords.new).textContentType(.newPassword)
                SecureField("Новий пароль ще раз", text: $model.passwords.again).textContentType(.newPassword)
                ErrorText(message: model.passwords.error)
                if model.passwords.done { Text("Пароль змінено").foregroundStyle(Palette.mute) }
                WideButton(title: "Змінити пароль", busy: model.passwords.busy, action: model.changePassword)
            } header: {
                Text("Пароль")
            } footer: {
                Text("Нік змінити не можна. Після зміни пароля інші сесії цього акаунта закриються.")
            }
            Section {
                Button("Вийти", role: .destructive) { confirmLogout = true }
            }
        }
        .disabled(model.passwords.busy)
        .scrollContentBackground(.hidden)
        .background(Palette.background)
        .navigationTitle(model.user?.nickname ?? "Особистий кабінет")
        .navigationBarTitleDisplayMode(.inline)
        .alert("Вийти з акаунта?", isPresented: $confirmLogout) {
            Button("Вийти", role: .destructive, action: model.logout)
            Button("Скасувати", role: .cancel) {}
        }
    }
}
