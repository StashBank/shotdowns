import SwiftUI

struct AddressEditorView: View {
    @Bindable var model: ScheduleModel
    @FocusState private var focus: Field?

    private enum Field { case name, city, street, house }

    var body: some View {
        Form {
            Section("Назва") {
                TextField("Дім", text: $model.editor.name).focused($focus, equals: .name)
            }
            Section("Населений пункт") {
                TextField("м. Вишневе", text: $model.editor.city).focused($focus, equals: .city)
                suggestions(.city, model.cities, model.editor.city, pick: model.pickCity)
            }
            Section("Вулиця") {
                TextField("Почніть вводити назву", text: $model.editor.street).focused($focus, equals: .street)
                suggestions(.street, model.streets(in: model.editor.city), model.editor.street) { street in
                    model.pickStreet(street)
                    focus = .house
                }
            }
            Section("Будинок") {
                HStack {
                    TextField("Номер", text: $model.editor.house).focused($focus, equals: .house)
                    if model.housesLoading { ProgressView() }
                }
                suggestions(.house, model.houses, model.editor.house, whenBlank: false) { house in
                    model.editor.house = house
                    focus = nil
                }
            }
            Section {
                ErrorText(message: model.editor.error)
                WideButton(title: "Зберегти", busy: model.editor.busy, action: model.saveEditor)
                    .listRowInsets(EdgeInsets())
                    .listRowBackground(Color.clear)
            }
        }
        .autocorrectionDisabled()
        .scrollContentBackground(.hidden)
        .background(Palette.background)
        .navigationTitle(model.editor.id == nil ? "Нова адреса" : "Змінити адресу")
        .navigationBarTitleDisplayMode(.inline)
        .onChange(of: focus) { _, field in
            if field == .house, model.houses.isEmpty { model.loadHouses() }
        }
    }

    @ViewBuilder
    private func suggestions(
        _ field: Field, _ all: [String], _ query: String, whenBlank: Bool = true, pick: @escaping (String) -> Void
    ) -> some View {
        if focus == field {
            ForEach(visibleSuggestions(all, query, whenBlank: whenBlank), id: \.self) { item in
                Button(item) { pick(item) }
            }
        }
    }
}
