import XCTest
@testable import Svitlo

final class ScheduleTests: XCTestCase {
    func testParsesQueuesHouseAndSlots() throws {
        let schedule = try parseSchedule(json("""
        {
          "data": {"10": {
            "type": "Графік", "sub_type": "Стабілізаційне відключення",
            "start_date": "17.12.2026", "end_date": "18.12.2026",
            "sub_type_reason": ["GPV1.2", "GPV1.2", "GPV4"]
          }},
          "fact": {"update": "17.12.2026 15:00", "data": {"\(epoch("2026-12-17"))": {
            "GPV1.2": {"1": "yes", "2": "no", "3": "first"}, "GPV4": {"1": "maybe"}
          }}}
        }
        """), house: "10")
        XCTAssertEqual(schedule.lines.map(\.name), ["Черга 1.2", "Черга 4"])
        XCTAssertEqual(schedule.lines[0].days.map(\.date), ["2026-12-17"])
        XCTAssertEqual(Array(schedule.lines[0].days[0].slots.prefix(4)), ["yes", "no", "first", "yes"])
        XCTAssertEqual(schedule.lines[1].days[0].slots.count, 24)
        XCTAssertEqual(schedule.lines[1].days[0].slots[0], "maybe")
        XCTAssertEqual(infoNote(schedule), "Стабілізаційне відключення: 17.12.2026 – 18.12.2026")
        XCTAssertEqual(scheduleNote(schedule), "Оновлено 17.12.2026 15:00")
    }

    func testMatchesHouseIgnoringCaseAndAcceptsMillisecondsAndStringReason() throws {
        let payload = json(#"{"data":{"12А":{"sub_type_reason":"GPV2"}},"fact":{"data":{"\#(epoch("2026-12-17"))000":{}}}}"#)
        let line = try XCTUnwrap(parseSchedule(payload, house: "12а").lines.first)
        XCTAssertEqual(line.name, "Черга 2")
        XCTAssertEqual(line.days, [DaySchedule(date: "2026-12-17", slots: hours())])
    }

    func testMissingReasonGivesPlainLineAndMissingHouseThrows() throws {
        let payload = json(#"{"data":{"2":{"sub_type_reason":null}}}"#)
        XCTAssertEqual(try parseSchedule(payload, house: "2").lines, [LineSchedule()])
        XCTAssertThrowsError(try parseSchedule(payload, house: "10")) {
            XCTAssertEqual($0.localizedDescription, "Будинок «10» не знайдено на цій вулиці")
        }
    }

    func testParsesStreetsAndHouses() {
        let streets = parseStreets(json(#"{"streets":{"м. Вишневе":["вул. Південна","вул. Їжакевича","вул. Балукова"],"с. Крюківщина":"ні"}}"#))
        XCTAssertEqual(streets, ["м. Вишневе": ["вул. Балукова", "вул. Їжакевича", "вул. Південна"]])
        XCTAssertEqual(parseHouses(json(#"{"data":{"10А":{},"2":{},"10":{}}}"#)), ["2", "10", "10А"])
    }

    func testParsesServerLookup() throws {
        let saved = try XCTUnwrap(parseLookup(json("""
        {"lines":[{"group":"GPV1.2","name":"Черга 1.2","days":[{"date":"2026-12-17","slots":["no"]}]}],
         "info":{"sub_type":"Графік","start_date":null},"updated":"17.12.2026 15:00","received":1800000000000}
        """)))
        XCTAssertEqual(saved.savedAt, Date(timeIntervalSince1970: 1_800_000_000))
        XCTAssertEqual(saved.schedule.lines[0].days[0].slots, ["no"])
        XCTAssertEqual(saved.schedule.updated, "17.12.2026 15:00")
        XCTAssertNil(saved.schedule.startDate)
        XCTAssertNil(parseLookup(json(#"{"lines":[],"received":null}"#)))
    }

    func testStatusFollowsHalfHoursAndTomorrow() {
        let today = "2026-12-17"
        func status(_ time: String, _ days: DaySchedule...) -> String { statusOf(days, now: at("\(today) \(time)")).text }
        XCTAssertEqual(status("15:20", DaySchedule(date: today, slots: hours([15: "no"]))), "Світла немає, увімкнуть о 16:00")
        XCTAssertEqual(status("14:40", DaySchedule(date: today, slots: hours([15: "no"]))), "Світло є до 15:00")
        XCTAssertEqual(status("15:20", DaySchedule(date: today, slots: hours([15: "maybe"]))), "Можливе відключення до 16:00")
        XCTAssertEqual(status("15:10", DaySchedule(date: today, slots: hours([15: "second"]))), "Світло є до 15:30")
        XCTAssertEqual(status("15:20", DaySchedule(date: today, slots: hours())), "Світло є, відключень у графіку немає")
        XCTAssertEqual(
            status("23:50", DaySchedule(date: today, slots: hours()), DaySchedule(date: "2026-12-18", slots: hours([0: "no"]))),
            "Світло є до завтра 00:00"
        )
        XCTAssertEqual(status("15:20", DaySchedule(date: "2026-12-16", slots: hours())), "Графіка на сьогодні немає")
    }

    func testLabels() {
        let now = at("2026-12-17 23:30")
        XCTAssertEqual(dayLabel("2026-12-17", now: now), "Сьогодні, 17.12")
        XCTAssertEqual(dayLabel("2026-12-18", now: now), "Завтра, 18.12")
        XCTAssertEqual(hourDescription(23, "first"), "23:00–00:00, світла немає, потім світло є")
    }

    // MARK: Сповіщення

    func testNoNoticeWhenNothingAheadChanged() {
        let now = at("2026-12-17 15:20")
        let old = schedule(["2026-12-17": [9: "no", 18: "no"]])
        XCTAssertNil(scheduleChange(from: old, to: old, now: now))
        // Змінилися лише години, що минули.
        XCTAssertNil(scheduleChange(from: old, to: schedule(["2026-12-17": [18: "no"]]), now: now))
        // Порожній графік на завтра.
        XCTAssertNil(scheduleChange(from: old, to: schedule(["2026-12-17": [18: "no"], "2026-12-18": [:]]), now: now))
    }

    func testNoticeListsTheNewHours() {
        let now = at("2026-12-17 15:20")
        let old = schedule(["2026-12-17": [9: "no", 18: "no"]])
        XCTAssertEqual(
            scheduleChange(from: old, to: schedule(["2026-12-17": [9: "no", 18: "no", 19: "first", 21: "maybe"]]), now: now),
            "Сьогодні без світла 18:00–19:30, можливі відключення 21:00–22:00."
        )
        XCTAssertEqual(
            scheduleChange(from: old, to: schedule(["2026-12-17": [9: "no"], "2026-12-18": [22: "no", 23: "no"]]), now: now),
            "Сьогодні відключень більше немає.\nЗавтра без світла 22:00–00:00."
        )
    }

    // MARK: Адреси і збережене

    func testRefreshesOldMissingOrFailedSchedule() {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        func card(_ minutes: Double, stale: Bool = false) -> ScheduleCard {
            ScheduleCard(address: home, schedule: Schedule(), savedAt: now - minutes * 60, stale: stale)
        }
        XCTAssertFalse(card(0).needsRefresh(now))
        XCTAssertFalse(card(29).needsRefresh(now))
        XCTAssertTrue(card(30).needsRefresh(now))
        XCTAssertTrue(card(-5).needsRefresh(now))
        XCTAssertTrue(card(1, stale: true).needsRefresh(now))
        XCTAssertTrue(ScheduleCard(address: home).needsRefresh(now))
        XCTAssertEqual(oldestSavedAt([card(5), card(20), ScheduleCard(address: home)]), now - 20 * 60)
    }

    func testRemoteListReplacesCardsAndKeepsSavedSchedule() {
        var renamed = home
        renamed.name = "Квартира"
        var moved = home
        moved.house = "7"
        let other = Address(id: "b", name: "Робота", city: "м. Вишневе", street: "вул. Київська", house: "1")
        let kept = ScheduleCard(address: home, schedule: Schedule(updated: "15:00"), savedAt: .now)
        let cache = ["b": CachedSchedule(schedule: Schedule(updated: "16:00"), savedAt: .now)]
        let cards = applyRemote([kept], [renamed, other], cache)
        XCTAssertEqual(cards.map(\.address), [renamed, other])
        XCTAssertEqual(cards.map(\.schedule?.updated), ["15:00", "16:00"])
        XCTAssertTrue(cards[1].stale)
        XCTAssertNil(applyRemote([kept], [moved], [:])[0].schedule)
        XCTAssertEqual(guestAddressesToUpload([home, other], known: ["b"]), [home])
    }

    func testSuggestions() {
        XCTAssertEqual(visibleSuggestions(["10"], "10"), [])
        XCTAssertEqual(visibleSuggestions(["2", "10", "10А"], "10", whenBlank: false), ["10", "10А"])
        XCTAssertEqual(visibleSuggestions(["2"], "", whenBlank: false), [])
    }

    func testStoreRoundTripAndMissingFields() throws {
        let store = Store(file: URL.temporaryDirectory.appending(path: "\(UUID().uuidString)/svitlo.json"))
        XCTAssertEqual(try store.read().addresses, [])
        var data = Persisted()
        data.addresses = [home]
        data.schedules = ["a": CachedSchedule(schedule: Schedule(updated: "15:00"), savedAt: .now)]
        try store.write(data)
        XCTAssertEqual(try store.read().addresses, [home])
        XCTAssertEqual(try store.read().schedules["a"]?.schedule.updated, "15:00")
        XCTAssertEqual(try JSONDecoder().decode(Persisted.self, from: Data(#"{"sessionToken":"t"}"#.utf8)).sessionToken, "t")
    }

    func testNotifyIsOnForOldAddressesAndSurvivesEncoding() throws {
        let old = #"{"id":"a","name":"Дім","city":"м. Вишневе","street":"вул. Південна","house":"5"}"#
        XCTAssertEqual(try JSONDecoder().decode(Address.self, from: Data(old.utf8)), home)
        var muted = home
        muted.notify = false
        XCTAssertEqual(try JSONDecoder().decode(Address.self, from: JSONEncoder().encode(muted)), muted)
    }

    // MARK: Сервер і версії

    func testPushKeepsDtekAnswerAndReadsApiErrors() throws {
        let payload = json(#"{"data":{"5":{}},"fact":{"data":{"1":{}}}}"#)
        let body = try XCTUnwrap(Payload(data: SvitloApi.scheduleBody(city: " м. Вишневе ", street: "вул. Південна", payload: payload)))
        XCTAssertEqual(body.json.text("city"), "м. Вишневе")
        XCTAssertEqual(body.json.child("payload") as NSDictionary?, payload.json as NSDictionary)
        let error = ApiError(status: 401, body: Data(#"{"detail":"Потрібен вхід","code":"auth"}"#.utf8))
        XCTAssertEqual(error.localizedDescription, "Потрібен вхід")
        XCTAssertTrue(error.needsLogin)
        XCTAssertEqual(ApiError(status: 500, body: Data("nope".utf8)).message, "Помилка 500")
    }

    func testComparesVersions() {
        XCTAssertEqual(AppRelease.version(in: json(#"{"apps":[{"versions":[{"version":"1.10"},{"version":"1.9"}]}]}"#)), "1.10")
        XCTAssertTrue(AppRelease.isNewer("1.10", than: "1.9"))
        XCTAssertFalse(AppRelease.isNewer("1.2", than: "1.2"))
        XCTAssertFalse(AppRelease.isNewer("1.1", than: "1.2"))
    }

    @MainActor
    func testLimitDoesNotWaitForStuckWork() async throws {
        let started = Date.now
        let stuck = try await withLimit(0.2) { await withCheckedContinuation { (_: CheckedContinuation<Int, Never>) in } }
        XCTAssertNil(stuck)
        XCTAssertLessThan(Date.now.timeIntervalSince(started), 5)
        let quick = try await withLimit(5) { 7 }
        XCTAssertEqual(quick, 7)
    }

    // MARK: Допоміжне

    private let home = Address(id: "a", name: "Дім", city: "м. Вишневе", street: "вул. Південна", house: "5")

    private func json(_ text: String) -> Payload { Payload(text: text)! }

    private func at(_ text: String) -> Date { Kyiv.parse(text, "yyyy-MM-dd HH:mm")! }

    private func epoch(_ day: String) -> Int { Int(at("\(day) 00:00").timeIntervalSince1970) }

    private func hours(_ changed: [Int: String] = [:]) -> [String] { (0..<24).map { changed[$0] ?? "yes" } }

    private func schedule(_ days: [String: [Int: String]]) -> Schedule {
        Schedule(lines: [LineSchedule(group: "GPV1.2", name: "Черга 1.2", days: days.sorted { $0.key < $1.key }.map {
            DaySchedule(date: $0.key, slots: hours($0.value))
        })])
    }
}
