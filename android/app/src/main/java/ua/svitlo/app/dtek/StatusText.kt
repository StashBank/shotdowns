package ua.svitlo.app.dtek

import java.time.LocalDate
import java.time.ZonedDateTime
import ua.svitlo.app.data.DaySchedule
import ua.svitlo.app.data.Schedule

enum class Power { ON, OFF, MAYBE }

enum class StatusKind { ON, OFF, MAYBE, UNKNOWN }

data class Status(val kind: StatusKind, val text: String)

/** Half-hour map used by the Світло site. Unknown values are treated as power on. */
fun slotHalves(slot: String): Pair<Power, Power> = when (slot) {
    "yes" -> Power.ON to Power.ON
    "no" -> Power.OFF to Power.OFF
    "maybe" -> Power.MAYBE to Power.MAYBE
    "first" -> Power.OFF to Power.ON
    "second" -> Power.ON to Power.OFF
    "mfirst" -> Power.MAYBE to Power.ON
    "msecond" -> Power.ON to Power.MAYBE
    else -> Power.ON to Power.ON
}

fun statusOf(days: List<DaySchedule>, now: ZonedDateTime): Status {
    val today = now.toLocalDate().toString()
    val start = days.indexOfFirst { it.date == today }
    if (start < 0) return Status(StatusKind.UNKNOWN, "Графіка на сьогодні немає")
    val halves = days.drop(start).flatMap { day ->
        day.slots.flatMap { slot ->
            val (first, second) = slotHalves(slot)
            listOf(first, second)
        }
    }
    val index = (now.hour * 60 + now.minute) / 30
    val current = halves.getOrNull(index) ?: return Status(StatusKind.UNKNOWN, "Графіка на сьогодні немає")
    val changeAt = (index + 1 until halves.size).firstOrNull { halves[it] != current }
    val whenText = changeAt?.let { at ->
        val minutes = at * 30
        val clock = hhmm(minutes)
        if (minutes >= 24 * 60) "завтра $clock" else clock
    }
    return when (current) {
        Power.OFF -> Status(
            StatusKind.OFF,
            if (whenText != null) "Світла немає, увімкнуть о $whenText" else "Світла немає",
        )
        Power.MAYBE -> Status(
            StatusKind.MAYBE,
            if (whenText != null) "Можливе відключення до $whenText" else "Можливе відключення",
        )
        Power.ON -> Status(
            StatusKind.ON,
            if (whenText != null) "Світло є до $whenText" else "Світло є, відключень у графіку немає",
        )
    }
}

fun powerLabel(power: Power): String = when (power) {
    Power.ON -> "світло є"
    Power.OFF -> "світла немає"
    Power.MAYBE -> "можливе відключення"
}

fun hourDescription(hour: Int, slot: String): String {
    val (first, second) = slotHalves(slot)
    val from = "%02d:00".format(hour)
    val to = "%02d:00".format((hour + 1) % 24)
    val desc = if (first == second) powerLabel(first) else "${powerLabel(first)}, потім ${powerLabel(second)}"
    return "$from–$to, $desc"
}

fun dayLabel(date: String, today: LocalDate): String {
    val parsed = runCatching { LocalDate.parse(date) }.getOrNull()
    val prefix = when (parsed) {
        today -> "Сьогодні"
        today.plusDays(1) -> "Завтра"
        else -> ""
    }
    val shown = if (parsed == null) date else "%02d.%02d".format(parsed.dayOfMonth, parsed.monthValue)
    return if (prefix.isEmpty()) shown else "$prefix, $shown"
}

fun infoNote(schedule: Schedule): String? {
    val start = schedule.startDate?.takeIf { it.isNotBlank() } ?: return null
    val kind = schedule.subType?.takeIf { it.isNotBlank() }
        ?: schedule.type?.takeIf { it.isNotBlank() }
        ?: "Відключення"
    val end = schedule.endDate?.takeIf { it.isNotBlank() }
    return if (end == null) "$kind: $start" else "$kind: $start – $end"
}

fun scheduleNote(schedule: Schedule): String {
    val name = if (schedule.lines.size > 1) "" else schedule.lines.firstOrNull()?.name.orEmpty()
    val updated = schedule.updated?.takeIf { it.isNotBlank() }
    return when {
        updated == null -> name
        name.isBlank() -> "Оновлено $updated"
        else -> "$name, оновлено $updated"
    }
}

internal fun hhmm(totalMinutes: Int): String {
    val hour = Math.floorDiv(totalMinutes, 60) % 24
    val minute = Math.floorMod(totalMinutes, 60)
    return "%02d:%02d".format(hour, minute)
}
