import Foundation
import Network
import Observation

enum Route: Hashable { case editor, login, account }

struct EditorForm {
    var id: String?
    var name = ""
    var city = "м. Вишневе"
    var street = ""
    var house = ""
    var error: String?
    var busy = false
}

struct LoginForm {
    var nickname = ""
    var password = ""
    var error: String?
    var busy = false
}

struct PasswordForm {
    var current = ""
    var new = ""
    var again = ""
    var error: String?
    var done = false
    var busy = false
}

@MainActor
@Observable
final class ScheduleModel {
    static let shared = ScheduleModel()

    private(set) var cards: [ScheduleCard] = []
    private(set) var loaded = false
    /// Лоудер після натискання «Оновити».
    private(set) var refreshing = false
    /// Іде будь-яке оновлення, зокрема тихе.
    private(set) var updating = false
    private(set) var banner: String?
    private(set) var offline = false
    private(set) var user: AccountUser?
    private(set) var cities: [String] = []
    private(set) var houses: [String] = []
    private(set) var housesLoading = false
    /// Версія з GitHub Releases, новіша за встановлену.
    private(set) var newVersion: String?
    /// Сповіщення вимкнено в налаштуваннях iPhone.
    private(set) var notificationsBlocked = false

    var path: [Route] = []
    var editor = EditorForm()
    var login = LoginForm()
    var registration = LoginForm()
    var passwords = PasswordForm()

    let client = DtekClient()

    private var streets: [String: [String]] = [:]

    @ObservationIgnored private var updateCheckedAt = Date.distantPast
    @ObservationIgnored private var streetsSavedAt: Date?
    @ObservationIgnored private var guestAddresses: [Address] = []
    @ObservationIgnored private var cache: [String: CachedSchedule] = [:]
    @ObservationIgnored private var toPush: [Place: Payload] = [:]
    @ObservationIgnored private var token = ""
    @ObservationIgnored private var canSave = false
    @ObservationIgnored private var generation = 0
    @ObservationIgnored private var refreshTask: Task<Void, Never>?
    @ObservationIgnored private var inBackground = false
    @ObservationIgnored private var notifyEdits = 0
    @ObservationIgnored private var houseTask: Task<Void, Never>?
    @ObservationIgnored private var notifyTask: Task<Void, Never>?
    @ObservationIgnored private let store: Store
    @ObservationIgnored private let api: SvitloApi
    @ObservationIgnored private let network = NWPathMonitor()

    private struct Place: Hashable {
        var city: String
        var street: String
    }

    init(store: Store = Store(), api: SvitloApi = SvitloApi()) {
        self.store = store
        self.api = api
        network.pathUpdateHandler = { [weak self] path in
            let offline = path.status == .unsatisfied
            Task { @MainActor in self?.networkChanged(offline) }
        }
        network.start(queue: .global(qos: .utility))
    }

    private func networkChanged(_ offline: Bool) {
        let isBack = self.offline && !offline
        self.offline = offline
        if isBack { refreshIfStale() }
    }

    /// Попередження над графіками, якщо вони можуть бути неактуальні.
    var warning: String? {
        guard cards.contains(where: { $0.schedule != nil }) else { return nil }
        let kept = "Показано останній збережений графік, дані можуть бути неактуальні."
        if offline { return "Немає з’єднання з інтернетом. \(kept)" }
        if !updating, cards.contains(where: { $0.stale }) { return "ДТЕК не відповів. \(kept)" }
        return nil
    }

    // MARK: Оновлення графіків

    /// Кнопка «Оновити»: тягне всі графіки, хоч би які свіжі були збережені.
    func refresh() { startRefresh(indicator: true) { _ in true } }

    /// Потягування списку: індикатор показує система, поки ця функція не завершиться.
    func pull() async {
        startRefresh { _ in true }
        let task = refreshTask
        _ = try? await withLimit(20) { await task?.value }
    }

    /// Відкриття застосунку і таймер: тягне лише те, чого немає або що старше за пів години.
    func refreshIfStale() {
        if refreshTask != nil, !inBackground { return }
        startRefresh { _ in false }
    }

    func checkForUpdate() async {
        guard Date.now.timeIntervalSince(updateCheckedAt) > 6 * 60 * 60 else { return }
        do {
            newVersion = try await AppRelease.newer()
            updateCheckedAt = .now
        } catch {}
    }

    func checkNotifications() async {
        notificationsBlocked = await Notifications.blocked()
    }

    func retry() {
        client.invalidate()
        refresh()
    }

    private func startRefresh(indicator: Bool = false, force: @escaping (Address) -> Bool) {
        let gen = beginRefresh()
        refreshing = indicator
        refreshTask = Task {
            load()
            if indicator {
                Task {
                    try? await Task.sleep(for: .seconds(20))
                    if gen == generation { refreshing = false }
                }
            }
            let done = try? await withLimit(180) { await self.runRefresh(force) }
            guard gen == generation else { return }
            if done == nil { fail(cards.filter(\.loading).map(\.id), "ДТЕК не відповів вчасно") }
            endRefresh()
            if !cards.isEmpty {
                await Notifications.requestPermission()
                await checkNotifications()
            }
        }
    }

    private func beginRefresh() -> Int {
        generation += 1
        refreshTask?.cancel()
        inBackground = false
        return generation
    }

    private func endRefresh() {
        refreshTask = nil
        inBackground = false
        refreshing = false
        updating = false
        for index in cards.indices { cards[index].loading = false }
    }

    private func targets(_ force: (Address) -> Bool) -> [Address] {
        cards.filter { force($0.address) || $0.needsRefresh(.now) }.map(\.address)
    }

    private func runRefresh(_ force: (Address) -> Bool) async {
        // Спершу графіки, а вже потім список адрес: повільний сервер акаунтів не має затримувати ДТЕК.
        let first = targets(force)
        await fetchSchedules(first)
        if Task.isCancelled { return }
        updating = false
        let accountNote = await syncAccount()
        if Task.isCancelled { return }
        let added = targets { _ in false }.filter { address in
            !first.contains { $0.id == address.id && $0.samePlace(as: address) }
        }
        await fetchSchedules(added)
        if Task.isCancelled { return }
        // Окремо від оновлення, щоб повільний сервер не тримав екран.
        Task { await pushSchedules() }
        if accountNote != nil || !first.isEmpty || !added.isEmpty || cards.isEmpty {
            banner = accountNote
        }
    }

    private func fetchSchedules(_ addresses: [Address]) async {
        guard !addresses.isEmpty else { return }
        let ids = addresses.map(\.id)
        updating = true
        for id in ids { update(id) { $0.loading = true; $0.error = nil } }
        if network.currentPath.status == .unsatisfied {
            fail(ids, "Немає з’єднання з інтернетом")
            return
        }
        var pageError: DtekError?
        for (place, group) in Dictionary(grouping: addresses, by: { Place(city: $0.city, street: $0.street) }) {
            if let pageError {
                fail(group.map(\.id), pageError.localizedDescription)
                continue
            }
            do {
                let payload = try await client.street(city: place.city, street: place.street, fresh: true)
                if Task.isCancelled { return }
                for address in group {
                    do {
                        let schedule = try parseSchedule(payload, house: address.house)
                        toPush[place] = payload
                        accept(address, CachedSchedule(schedule: schedule, savedAt: .now))
                    } catch {
                        fail([address.id], error.localizedDescription)
                    }
                }
                save()
            } catch {
                if Task.isCancelled { return }
                if let error = error as? DtekError, case .page = error { pageError = error }
                fail(group.map(\.id), error.localizedDescription)
            }
        }
    }

    private func accept(_ address: Address, _ fresh: CachedSchedule) {
        update(address.id) { card in
            // Поки тривав запит, адресу могли змінити.
            guard card.address.samePlace(as: address) else { return }
            card.schedule = fresh.schedule
            card.savedAt = fresh.savedAt
            card.loading = false
            card.stale = false
            card.error = nil
        }
    }

    private func fail(_ ids: [String], _ message: String) {
        for id in ids {
            update(id) { card in
                card.loading = false
                card.stale = card.schedule != nil
                card.error = card.schedule == nil ? message : nil
            }
        }
    }

    private func update(_ id: String, _ change: (inout ScheduleCard) -> Void) {
        guard let index = cards.firstIndex(where: { $0.id == id }) else { return }
        change(&cards[index])
    }

    /// Сервер приймає графіки лише від власника, іншим відмовляє. На екран це не впливає.
    private func pushSchedules() async {
        let batch = toPush
        toPush = [:]
        guard !token.isEmpty else { return }
        for (place, payload) in batch {
            try? await api.pushSchedule(token: token, city: place.city, street: place.street, payload: payload)
        }
    }

    // MARK: Фон

    /// iOS дає на це близько 30 секунд.
    func backgroundRefresh() async {
        load()
        guard canSave, !cards.isEmpty else { return }
        let gen = beginRefresh()
        inBackground = true
        let before = cards
        let work = Task { await runBackground(gen, before) }
        refreshTask = work
        await withTaskCancellationHandler {
            await work.value
        } onCancel: {
            work.cancel()
        }
        if gen == generation { endRefresh() }
    }

    private func runBackground(_ gen: Int, _ before: [ScheduleCard]) async {
        let addresses = before.map(\.address)
        _ = try? await withLimit(17) { await self.fetchSchedules(addresses) }
        // ДТЕК міг не відкритися у фоні, а на сервері може бути новіший графік, ніж у телефоні.
        for address in addresses where !Task.isCancelled && gen == generation {
            guard let card = cards.first(where: { $0.id == address.id }), card.loading || card.stale else { continue }
            let found = try? await withLimit(4) { try await self.api.lookup(address) }
            guard gen == generation, let fresh = found ?? nil else { continue }
            if fresh.savedAt > card.savedAt ?? .distantPast { accept(address, fresh) }
        }
        guard gen == generation else { return }
        save()
        for old in before {
            guard let schedule = old.schedule,
                  let card = cards.first(where: { $0.id == old.id }), card.address.samePlace(as: old.address),
                  card.address.notify,
                  let fresh = card.schedule,
                  let text = scheduleChange(from: schedule, to: fresh, now: .now) else { continue }
            await Notifications.show(card.address, text)
        }
        await pushSchedules()
    }

    // MARK: Адреси

    func openEditor(_ address: Address?) {
        editor = address.map {
            EditorForm(id: $0.id, name: $0.name, city: $0.city, street: $0.street, house: $0.house)
        } ?? EditorForm()
        houses = []
        path = [.editor]
        Task {
            await loadStreets()
            loadHouses()
        }
    }

    func streets(in city: String) -> [String] {
        cities.first { $0.same(as: city) }.flatMap { streets[$0] } ?? []
    }

    func pickCity(_ city: String) {
        if !editor.city.same(as: city) {
            editor.street = ""
            editor.house = ""
            houses = []
        }
        editor.city = city
    }

    func pickStreet(_ street: String) {
        editor.street = street
        editor.house = ""
        houses = []
        loadHouses()
    }

    func loadHouses() {
        let (city, street) = (editor.city, editor.street)
        houseTask?.cancel()
        housesLoading = false
        guard streets(in: city).contains(where: { $0.same(as: street) }) else { return }
        housesLoading = true
        houseTask = Task {
            let payload = try? await client.street(city: city, street: street, fresh: false)
            guard !Task.isCancelled else { return }
            housesLoading = false
            if let payload, editor.city.same(as: city), editor.street.same(as: street) {
                houses = parseHouses(payload)
            }
        }
    }

    private func loadStreets() async {
        if !streets.isEmpty, let streetsSavedAt, Date.now.timeIntervalSince(streetsSavedAt) < 24 * 60 * 60 { return }
        do {
            setStreets(parseStreets(try await client.fetchStreets()), savedAt: .now)
            save()
        } catch {
            if streets.isEmpty { editor.error = error.localizedDescription }
        }
    }

    private func setStreets(_ value: [String: [String]], savedAt: Date?) {
        streets = value
        cities = sortedUkrainian(value.keys)
        streetsSavedAt = savedAt
    }

    func saveEditor() {
        guard !editor.busy else { return }
        let address = Address(
            id: editor.id ?? UUID().uuidString.lowercased(),
            name: String(editor.name.trimmed.prefix(40)),
            city: editor.city.trimmed, street: editor.street.trimmed, house: editor.house.trimmed,
            notify: cards.first { $0.id == editor.id }?.address.notify ?? true
        )
        guard ![address.name, address.city, address.street, address.house].contains("") else {
            editor.error = "Заповніть назву, населений пункт, вулицю і будинок"
            return
        }
        editor.busy = true
        editor.error = nil
        houseTask?.cancel()
        Task {
            defer { editor.busy = false }
            do {
                let saved = token.isEmpty ? address : try await api.saveFilter(token: token, address: address)
                if let index = cards.firstIndex(where: { $0.id == saved.id }) {
                    if cards[index].address.samePlace(as: saved) {
                        cards[index].address = saved
                    } else {
                        cards[index] = ScheduleCard(address: saved)
                    }
                } else {
                    cards.append(ScheduleCard(address: saved))
                }
                save()
                if path == [.editor] { path = [] }
                startRefresh { $0.samePlace(as: saved) }
            } catch {
                dropSessionIfNeeded(error)
                editor.error = error.localizedDescription
            }
        }
    }

    /// Перемикач «Сповіщення про оновлення». Для акаунта вибір зберігає сервер.
    func setNotify(_ id: String, _ notify: Bool) {
        guard var address = cards.first(where: { $0.id == id })?.address, address.notify != notify else { return }
        address.notify = notify
        notifyEdits += 1
        let edit = notifyEdits
        update(id) { $0.address.notify = notify }
        save()
        guard !token.isEmpty else { return }
        let previous = notifyTask
        let session = token
        notifyTask = Task {
            // По черзі, щоб на сервері лишився останній вибір.
            await previous?.value
            do {
                _ = try await api.saveFilter(token: session, address: address)
            } catch {
                guard session == token else { return }
                if edit == notifyEdits {
                    update(id) { $0.address.notify = !notify }
                    save()
                }
                dropSessionIfNeeded(error)
                banner = "Вибір сповіщень не збережено. \(error.localizedDescription)"
            }
        }
    }

    func delete(_ address: Address) {
        Task {
            do {
                if !token.isEmpty { try await api.deleteFilter(token: token, id: address.id) }
                cards.removeAll { $0.id == address.id }
                save()
            } catch {
                dropSessionIfNeeded(error)
                banner = error.localizedDescription
            }
        }
    }

    // MARK: Акаунт

    func openAccount() {
        login = LoginForm()
        registration = LoginForm()
        passwords = PasswordForm()
        path = [user == nil ? .login : .account]
    }

    func submitLogin() { submit(\.login) { try await self.api.login(nickname: $0, password: $1) } }

    func submitRegistration() { submit(\.registration) { try await self.api.register(nickname: $0, password: $1) } }

    private func submit(
        _ form: ReferenceWritableKeyPath<ScheduleModel, LoginForm>,
        _ request: @escaping (String, String) async throws -> AuthResponse
    ) {
        guard !login.busy, !registration.busy else { return }
        self[keyPath: form].busy = true
        login.error = nil
        registration.error = nil
        Task {
            defer { self[keyPath: form].busy = false }
            do {
                let result = try await request(self[keyPath: form].nickname.trimmed, self[keyPath: form].password)
                if user == nil { guestAddresses = cards.map(\.address) }
                token = result.token
                user = result.user
                save()
                if path == [.login] { path = [] }
                refresh()
            } catch {
                self[keyPath: form].error = error.localizedDescription
            }
        }
    }

    func changePassword() {
        guard !passwords.busy else { return }
        passwords.done = false
        passwords.error = nil
        guard passwords.new == passwords.again else {
            passwords.error = "Нові паролі не збігаються"
            return
        }
        passwords.busy = true
        Task {
            do {
                try await api.changePassword(token: token, current: passwords.current, new: passwords.new)
                passwords = PasswordForm(done: true)
            } catch {
                passwords.busy = false
                passwords.error = error.localizedDescription
                dropSessionIfNeeded(error)
            }
        }
    }

    func logout() {
        let old = token
        dropSession()
        path = []
        Task { try? await api.logout(token: old) }
    }

    private func dropSessionIfNeeded(_ error: Error) {
        guard (error as? ApiError)?.needsLogin == true else { return }
        dropSession()
        path = []
        banner = "Потрібен вхід"
    }

    private func dropSession() {
        guard user != nil else { return }
        token = ""
        user = nil
        banner = nil
        cards = applyRemote(cards, guestAddresses, cache)
        save()
    }

    private func syncAccount() async -> String? {
        guard !token.isEmpty else { return nil }
        await notifyTask?.value
        let session = token
        let edits = notifyEdits
        do {
            var remote = try await api.listFilters(token: session)
            var left: [Address] = []
            for address in guestAddressesToUpload(guestAddresses, known: Set(remote.map(\.id))) {
                do {
                    remote.append(try await api.saveFilter(token: session, address: address))
                } catch let error as ApiError where error.needsLogin {
                    throw error
                } catch {
                    left.append(address)
                }
            }
            // Поки тривав запит, людина могла вийти з акаунта.
            guard !Task.isCancelled, session == token else { return nil }
            // Щойно змінений вибір сповіщень новіший за отриманий список.
            guard edits == notifyEdits else { return nil }
            guestAddresses = left
            cards = applyRemote(cards, remote, cache)
            save()
            return nil
        } catch {
            guard session == token, (error as? ApiError)?.needsLogin == true else { return nil }
            dropSession()
            return "Потрібен вхід"
        }
    }

    // MARK: Збережене

    /// Читає збережене один раз. Якщо файл поки недоступний, спробує ще раз наступного разу.
    func load() {
        guard !canSave, let data = try? store.read() else { return }
        canSave = true
        token = data.user == nil ? "" : data.sessionToken
        user = data.sessionToken.isEmpty ? nil : data.user
        cache = data.schedules
        guestAddresses = data.guestAddresses
        setStreets(data.streets, savedAt: data.streetsSavedAt)
        cards = data.addresses.map { address in
            let saved = cache[address.id]
            return ScheduleCard(address: address, schedule: saved?.schedule, savedAt: saved?.savedAt)
        }
        loaded = true
    }

    private func save() {
        guard canSave else { return }
        for card in cards {
            if let schedule = card.schedule, let savedAt = card.savedAt {
                cache[card.id] = CachedSchedule(schedule: schedule, savedAt: savedAt)
            } else {
                cache[card.id] = nil
            }
        }
        if user == nil { guestAddresses = cards.map(\.address) }
        let known = Set((cards.map(\.address) + guestAddresses).map(\.id))
        cache = cache.filter { known.contains($0.key) }
        var data = Persisted()
        data.addresses = cards.map(\.address)
        data.schedules = cache
        data.streets = streets
        data.streetsSavedAt = streetsSavedAt
        data.sessionToken = token
        data.user = user
        data.guestAddresses = guestAddresses
        try? store.write(data)
    }

    #if DEBUG
    /// Приклад для знімків екрана: без мережі і без збереження.
    func showDemo(_ route: Route?, offline: Bool) {
        network.cancel()
        self.offline = offline
        let now = Date.now
        func day(_ date: String, _ off: [Int: String]) -> DaySchedule {
            DaySchedule(date: date, slots: (0..<24).map { off[$0] ?? "yes" })
        }
        let today = day(Kyiv.day(now), [2: "no", 3: "no", 4: "first", 9: "second", 10: "no", 11: "no", 18: "maybe", 19: "maybe"])
        let tomorrow = day(Kyiv.nextDay(now), [6: "no", 7: "no", 8: "no", 16: "no", 17: "no", 18: "first"])
        let schedule = Schedule(
            lines: [LineSchedule(group: "GPV1.2", name: "Черга 1.2", days: [today, tomorrow])],
            updated: Kyiv.format(now, "dd.MM.yyyy HH:mm")
        )
        cards = [
            ScheduleCard(
                address: Address(id: "1", name: "Дім", city: "м. Вишневе", street: "вул. Південна", house: "5"),
                schedule: schedule, savedAt: now
            ),
            ScheduleCard(
                address: Address(id: "2", name: "Робота", city: "м. Вишневе", street: "вул. Київська", house: "1"),
                error: "Немає з’єднання з інтернетом"
            ),
        ]
        setStreets(["м. Вишневе": ["вул. Балукова", "вул. Київська", "вул. Південна"]], savedAt: now)
        loaded = true
        if let route { path = [route] }
    }
    #endif
}
