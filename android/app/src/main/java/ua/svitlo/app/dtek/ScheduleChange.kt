package ua.svitlo.app.dtek

import java.time.ZonedDateTime
import ua.svitlo.app.data.DaySchedule
import ua.svitlo.app.data.LineSchedule
import ua.svitlo.app.data.Schedule

data class ScheduleChange(val title: String, val text: String)

/**
 * Що змінилося для людини: лише час, який ще не минув, і лише відключення.
 * Новий день (зазвичай «завтра») вартий сповіщення, тільки якщо в ньому є відключення.
 * null, якщо сповіщати нема про що.
 */
fun scheduleChange(old: Schedule, new: Schedule, now: ZonedDateTime): ScheduleChange? {
    val today = now.toLocalDate()
    val nowHalf = (now.hour * 60 + now.minute) / 30
    var edited = false
    val newDays = linkedSetOf<String>()
    val rows = mutableListOf<String>()
    new.lines.forEachIndexed { index, line ->
        val before = previousLine(old, line, index)
        for (day in line.days) {
            if (day.date < today.toString()) continue
            val from = if (day.date == today.toString()) nowHalf else 0
            val after = dayHalves(day).drop(from)
            val previous = before?.days?.firstOrNull { it.date == day.date }
            if (previous == null) {
                if (after.all { it == Power.ON }) continue
                newDays += day.date
            } else {
                if (dayHalves(previous).drop(from) == after) continue
                edited = true
            }
            val name = if (new.lines.size > 1) "${line.name}. " else ""
            rows += "$name${dayLabel(day.date, today)}: ${outageText(day, from)}"
        }
    }
    if (rows.isEmpty()) return null
    val title = when {
        edited -> "графік змінився"
        newDays == setOf(today.toString()) -> "графік на сьогодні"
        newDays == setOf(today.plusDays(1).toString()) -> "графік на завтра"
        else -> "новий графік"
    }
    return ScheduleChange(title, rows.joinToString("\n"))
}

private fun previousLine(old: Schedule, line: LineSchedule, index: Int): LineSchedule? =
    old.lines.firstOrNull { it.group == line.group } ?: old.lines.getOrNull(index)

private fun dayHalves(day: DaySchedule): List<Power> =
    day.slots.flatMap { slot -> slotHalves(slot).toList() }

private fun outageText(day: DaySchedule, from: Int): String {
    val halves = dayHalves(day)
    val off = ranges(halves, from, Power.OFF)
    val maybe = ranges(halves, from, Power.MAYBE)
    return listOfNotNull(
        off.takeIf { it.isNotEmpty() }?.joinToString(prefix = "без світла "),
        maybe.takeIf { it.isNotEmpty() }?.joinToString(prefix = "можливе відключення "),
    ).joinToString("; ").ifEmpty { "відключень немає" }
}

/** Проміжки, які ще не закінчились. Поточний показуємо від його справжнього початку. */
private fun ranges(halves: List<Power>, from: Int, power: Power): List<String> {
    val found = mutableListOf<String>()
    var start = -1
    for (index in 0..halves.size) {
        if (halves.getOrNull(index) == power) {
            if (start < 0) start = index
        } else if (start >= 0) {
            if (index > from) found += "${hhmm(start * 30)}–${hhmm(index * 30)}"
            start = -1
        }
    }
    return found
}
