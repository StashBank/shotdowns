import SwiftUI

struct ScheduleView: View {
    @Bindable var model: ScheduleModel
    @State private var toDelete: Address?

    var body: some View {
        TimelineView(.periodic(from: .now, by: 30)) { time in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 12) {
                    if let warning = model.warning {
                        Label(warning, systemImage: "exclamationmark.triangle.fill")
                            .font(.subheadline)
                            .padding(12)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(Palette.now.opacity(0.2), in: RoundedRectangle(cornerRadius: 14))
                            .overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(Palette.now))
                    }
                    if let footer = footer(time.date) {
                        Text(footer).font(.footnote).foregroundStyle(Palette.mute)
                    }
                    if model.loaded, model.cards.isEmpty {
                        Text("Додайте адресу, і графік буде тут одним дотиком.")
                            .foregroundStyle(Palette.mute)
                            .multilineTextAlignment(.center)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 32)
                    }
                    ForEach(model.cards) { card in
                        CardView(
                            card: card, now: time.date, blocked: model.notificationsBlocked,
                            onNotify: { model.setNotify(card.id, $0) },
                            onEdit: { model.openEditor(card.address) },
                            onDelete: { toDelete = card.address }
                        )
                    }
                    Link(destination: AppRelease.page) {
                        Text(model.newVersion.map { "Завантажити нову версію \($0)" } ?? "Версія \(AppRelease.installed)")
                            .font(.footnote)
                            .underline()
                            .foregroundStyle(Palette.mute)
                            .frame(maxWidth: .infinity, minHeight: 44)
                    }
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 24)
                .frame(maxWidth: 640)
                .frame(maxWidth: .infinity)
            }
        }
        .background(Palette.background)
        .refreshable { await model.pull() }
        .navigationTitle("Світло")
        .toolbar {
            ToolbarItem(placement: .topBarLeading) {
                Button(action: model.openAccount) {
                    Text(model.user?.nickname ?? "Увійти").lineLimit(1).frame(maxWidth: 140)
                }
            }
            ToolbarItemGroup(placement: .topBarTrailing) {
                if model.refreshing {
                    ProgressView()
                } else {
                    Button("Оновити", systemImage: "arrow.clockwise", action: model.refresh)
                }
                Button("Додати", systemImage: "plus") { model.openEditor(nil) }
            }
        }
        .alert("Видалити цю адресу?", isPresented: Binding { toDelete != nil } set: { if !$0 { toDelete = nil } }, presenting: toDelete) { address in
            Button("Видалити", role: .destructive) { model.delete(address) }
            Button("Скасувати", role: .cancel) {}
        } message: { address in
            Text(address.name)
        }
    }

    private func footer(_ now: Date) -> String? {
        let time = oldestSavedAt(model.cards).map { saved in
            let at = Kyiv.format(saved, Kyiv.day(saved) == Kyiv.day(now) ? "HH:mm" : "dd.MM HH:mm")
            return model.updating ? "Збережений графік, \(at). Оновлюю…" : "Оновлено \(at)"
        }
        let parts = [model.banner, time].compactMap { $0 }
        return parts.isEmpty ? nil : parts.joined(separator: " ")
    }
}

private struct CardView: View {
    var card: ScheduleCard
    var now: Date
    var blocked: Bool
    var onNotify: (Bool) -> Void
    var onEdit: () -> Void
    var onDelete: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(card.address.name).font(.headline)
                    Text("\(card.address.city), \(card.address.street), \(card.address.house)")
                        .font(.subheadline)
                        .foregroundStyle(Palette.mute)
                }
                Spacer()
                Menu {
                    Button("Змінити", systemImage: "pencil", action: onEdit)
                    Button("Видалити", systemImage: "trash", role: .destructive, action: onDelete)
                } label: {
                    Image(systemName: "ellipsis").frame(width: 44, height: 32, alignment: .trailing)
                }
                .accessibilityLabel("Дії з адресою \(card.address.name)")
            }
            if let schedule = card.schedule {
                body(of: schedule)
            } else if let error = card.error, !card.loading {
                ErrorText(message: error)
            } else {
                Text("Завантаження…").foregroundStyle(Palette.mute)
            }
            Toggle("Сповіщення про оновлення", isOn: Binding { card.address.notify } set: { onNotify($0) })
                .font(.subheadline)
            if card.address.notify, blocked, let settings = URL(string: UIApplication.openNotificationSettingsURLString) {
                Link("iPhone блокує сповіщення. Дозволити", destination: settings).font(.footnote)
            }
        }
        .padding(16)
        .background(Palette.surface, in: RoundedRectangle(cornerRadius: 14))
        .overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(Palette.line))
    }

    @ViewBuilder
    private func body(of schedule: Schedule) -> some View {
        let today = Kyiv.day(now)
        if let note = infoNote(schedule) { muted(note) }
        ForEach(Array(schedule.lines.enumerated()), id: \.offset) { index, line in
            if index > 0 { Divider() }
            if schedule.lines.count > 1 { Text(line.name).bold() }
            let status = statusOf(line.days, now: now)
            HStack(spacing: 8) {
                if let power = status.power { PowerDot(power: power) }
                Text(status.text).font(.title3.bold())
            }
            ForEach(line.days.filter { $0.date >= today }.prefix(2), id: \.date) { day in
                VStack(alignment: .leading, spacing: 4) {
                    muted(dayLabel(day.date, now: now))
                    HourGrid(day: day, currentHour: day.date == today ? Kyiv.minute(now) / 60 : nil)
                }
            }
        }
        let note = scheduleNote(schedule)
        if !note.isEmpty { muted(note) }
    }

    private func muted(_ text: String) -> some View {
        Text(text).font(.footnote).foregroundStyle(Palette.mute)
    }
}
