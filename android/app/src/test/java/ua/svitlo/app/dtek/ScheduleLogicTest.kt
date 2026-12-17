package ua.svitlo.app.dtek

import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.svitlo.app.data.DaySchedule
import ua.svitlo.app.data.Schedule
import ua.svitlo.app.ui.visibleSuggestions

class ScheduleLogicTest {
    @Test
    fun parsesQueuesHouseAndSlots() {
        val epoch = LocalDate.of(2026, 12, 17).atStartOfDay(KYIV).toEpochSecond()
        val schedule = parseSchedule(
            json(
                """
                {
                  "data": {
                    "10": {
                      "type": "Графік",
                      "sub_type": "Стабілізаційне відключення",
                      "start_date": "17.12.2026",
                      "end_date": "18.12.2026",
                      "sub_type_reason": ["GPV1.2", "GPV1.2", "GPV4"]
                    }
                  },
                  "fact": {
                    "update": "17.12.2026 15:00",
                    "data": {
                      "$epoch": {
                        "GPV1.2": {"1": "yes", "2": "no", "3": "first"},
                        "GPV4": {"1": "maybe"}
                      }
                    }
                  }
                }
                """.trimIndent(),
            ),
            "10",
        )
        assertEquals(listOf("GPV1.2", "GPV4"), schedule.lines.map { it.group })
        assertEquals("Черга 1.2", schedule.lines[0].name)
        assertEquals("Черга 4", schedule.lines[1].name)
        assertEquals("2026-12-17", schedule.lines[0].days.single().date)
        assertEquals("yes", schedule.lines[0].days.single().slots[0])
        assertEquals("no", schedule.lines[0].days.single().slots[1])
        assertEquals("first", schedule.lines[0].days.single().slots[2])
        assertEquals("yes", schedule.lines[0].days.single().slots[23])
        assertEquals("maybe", schedule.lines[1].days.single().slots[0])
        assertEquals("yes", schedule.lines[1].days.single().slots[1])
        assertEquals("Стабілізаційне відключення: 17.12.2026 – 18.12.2026", infoNote(schedule))
        assertEquals("Черга 1.2, оновлено 17.12.2026 15:00", scheduleNote(schedule.copy(lines = listOf(schedule.lines[0]))))
        assertEquals("Оновлено 17.12.2026 15:00", scheduleNote(schedule))
    }

    @Test
    fun matchesHouseIgnoringCaseAndAcceptsStringReason() {
        val epoch = LocalDate.of(2026, 12, 17).atStartOfDay(KYIV).toEpochSecond()
        val schedule = parseSchedule(
            json("""{"data":{"12А":{"sub_type_reason":"GPV2"}},"fact":{"data":{"$epoch":{}}}}"""),
            "12а",
        )
        assertEquals("Черга 2", schedule.lines.single().name)
        assertEquals(List(24) { "yes" }, schedule.lines.single().days.single().slots)
    }

    @Test
    fun millisTimestampKeepsTheKyivDate() {
        val epochMs = LocalDate.of(2026, 12, 17).atStartOfDay(KYIV).toEpochSecond() * 1000
        val schedule = parseSchedule(
            json("""{"data":{"1":{}},"fact":{"data":{"$epochMs":{}}}}"""),
            "1",
        )
        assertEquals("2026-12-17", schedule.lines.single().days.single().date)
        assertEquals("Графік", schedule.lines.single().name)
    }

    @Test
    fun missingHouseThrows() {
        val error = assertThrows(HouseNotFound::class.java) {
            parseSchedule(json("""{"data":{"2":{}}}"""), "10")
        }
        assertEquals("Будинок «10» не знайдено на цій вулиці", error.message)
    }

    @Test
    fun parsesStreetDirectoryAndHouses() {
        val streets = parseStreets(
            json("""{"streets":{"м. Вишневе":["вул. Південна","вул. Балукова"],"с. Крюківщина":"ні"}}"""),
        )
        assertEquals(listOf("вул. Балукова", "вул. Південна"), streets["м. Вишневе"])
        assertTrue("с. Крюківщина" !in streets)
        assertEquals(
            listOf("2", "10", "10А"),
            parseHouses(json("""{"data":{"10А":{},"2":{},"10":{}}}""")),
        )
    }

    @Test
    fun statusFollowsHalfHoursAndTomorrow() {
        val afternoon = ZonedDateTime.of(2026, 12, 17, 15, 20, 0, 0, KYIV)
        val off = statusOf(listOf(DaySchedule("2026-12-17", hours(15 to "no"))), afternoon)
        assertEquals(StatusKind.OFF, off.kind)
        assertEquals("Світла немає, увімкнуть о 16:00", off.text)

        val on = statusOf(listOf(DaySchedule("2026-12-17", hours(15 to "no"))), ZonedDateTime.of(2026, 12, 17, 14, 40, 0, 0, KYIV))
        assertEquals("Світло є до 15:00", on.text)

        val maybe = statusOf(listOf(DaySchedule("2026-12-17", hours(15 to "maybe"))), afternoon)
        assertEquals("Можливе відключення до 16:00", maybe.text)

        val half = statusOf(
            listOf(DaySchedule("2026-12-17", hours(15 to "second"))),
            ZonedDateTime.of(2026, 12, 17, 15, 10, 0, 0, KYIV),
        )
        assertEquals("Світло є до 15:30", half.text)

        val clear = statusOf(listOf(DaySchedule("2026-12-17", hours())), afternoon)
        assertEquals("Світло є, відключень у графіку немає", clear.text)

        val tomorrow = statusOf(
            listOf(
                DaySchedule("2026-12-17", hours()),
                DaySchedule("2026-12-18", hours(0 to "no")),
            ),
            ZonedDateTime.of(2026, 12, 17, 23, 50, 0, 0, KYIV),
        )
        assertEquals("Світло є до завтра 00:00", tomorrow.text)

        val missing = statusOf(listOf(DaySchedule("2026-12-16", hours())), afternoon)
        assertEquals(StatusKind.UNKNOWN, missing.kind)
        assertEquals("Графіка на сьогодні немає", missing.text)
    }

    @Test
    fun labelsTodayAndHidesExactSuggestion() {
        val today = LocalDate.of(2026, 12, 17)
        assertEquals("Сьогодні, 17.12", dayLabel("2026-12-17", today))
        assertEquals("Завтра, 18.12", dayLabel("2026-12-18", today))
        assertEquals("15:00–16:00, світла немає, потім світло є", hourDescription(15, "first"))
        assertEquals(emptyList<String>(), visibleSuggestions(listOf("10"), "10"))
        assertEquals(listOf("10", "10А"), visibleSuggestions(listOf("2", "10", "10А"), "10", suggestWhenBlank = false))
        assertEquals(emptyList<String>(), visibleSuggestions(listOf("2", "10"), "", suggestWhenBlank = false))
        assertNull(infoNote(Schedule()))
    }

    @Test
    fun scriptAndJsResultRoundTrip() {
        val script = ajaxScript("""{"method":"getStreets","fields":{}}""", quotedJsString("abc"))
        assertTrue(script.contains("\"method\":\"getStreets\""))
        assertTrue(script.contains("X-CSRF-Token"))
        assertTrue(script.contains("Svitlo.onResult"))
        val wrapped = Json.encodeToString(kotlinx.serialization.serializer<String>(), """{"token":"abc","challenge":false}""")
        val parsed = parseJsJson(wrapped) as JsonObject
        assertEquals("abc", parsed.text("token"))
        assertEquals(false, parsed["challenge"].flag(true))
    }

    private fun hours(vararg overrides: Pair<Int, String>): List<String> {
        val slots = MutableList(24) { "yes" }
        overrides.forEach { (hour, value) -> slots[hour] = value }
        return slots
    }

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
}
