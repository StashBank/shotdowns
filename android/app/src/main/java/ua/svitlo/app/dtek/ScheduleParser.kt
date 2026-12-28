package ua.svitlo.app.dtek

import java.text.Collator
import java.time.Instant
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import ua.svitlo.app.data.DaySchedule
import ua.svitlo.app.data.LineSchedule
import ua.svitlo.app.data.Schedule

open class DtekException(message: String) : Exception(message)

/** Сторінка ДТЕК не відкрилася, тож інші вулиці теж не завантажаться. */
class DtekPageException(message: String) : DtekException(message)

class HouseNotFound(house: String) : Exception("Будинок «$house» не знайдено на цій вулиці")

fun queueName(group: String?): String = when {
    group.isNullOrBlank() -> "Графік"
    group.startsWith("GPV") -> "Черга " + group.removePrefix("GPV")
    else -> group
}

fun parseStreets(payload: JsonObject): Map<String, List<String>> {
    val root = payload.child("streets") ?: return emptyMap()
    val collator = Collator.getInstance(Locale("uk", "UA"))
    val parsed = linkedMapOf<String, List<String>>()
    for ((city, value) in root) {
        val array = value as? JsonArray ?: continue
        parsed[city] = array.mapNotNull { item ->
            (item as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        }.distinct().sortedWith(collator)
    }
    return parsed.keys.sortedWith(collator).associateWith { parsed[it].orEmpty() }
}

fun parseHouses(payload: JsonObject): List<String> {
    val data = payload.child("data") ?: return emptyList()
    return data.keys.sortedWith(compareBy<String> { it.length }.thenBy { it.lowercase() })
}

fun parseSchedule(payload: JsonObject, house: String): Schedule {
    val wanted = house.trim()
    val houses = payload.child("data") ?: throw HouseNotFound(wanted)
    val key = when {
        houses.containsKey(wanted) -> wanted
        else -> houses.keys.firstOrNull { it.trim().equals(wanted, ignoreCase = true) }
    } ?: throw HouseNotFound(wanted)
    val info = houses.child(key) ?: throw HouseNotFound(wanted)
    val groups = reasons(info)
    val points = factPoints(payload.child("fact"))
    return Schedule(
        lines = groups.map { group ->
            LineSchedule(
                group = group,
                name = queueName(group),
                days = points.map { point -> DaySchedule(point.date, slotsFor(point.groups, group)) },
            )
        },
        type = info.text("type"),
        subType = info.text("sub_type"),
        startDate = info.text("start_date"),
        endDate = info.text("end_date"),
        updated = payload.child("fact")?.text("update"),
    )
}

private fun reasons(info: JsonObject): List<String?> {
    val found = mutableListOf<String>()
    when (val raw = info["sub_type_reason"]) {
        is JsonArray -> raw.forEach { item ->
            val text = (item as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@forEach
            if (text !in found) found += text
        }
        is JsonPrimitive -> {
            val text = raw.contentOrNull?.takeIf { it.isNotBlank() }
            if (text != null) found += text
        }
        else -> Unit
    }
    return if (found.isEmpty()) listOf(null) else found
}

private data class Point(val epoch: Long, val date: String, val groups: JsonObject)

private fun factPoints(fact: JsonObject?): List<Point> {
    val data = fact?.child("data") ?: return emptyList()
    val best = linkedMapOf<String, Point>()
    for ((rawKey, value) in data) {
        val epoch = rawKey.toLongOrNull() ?: continue
        val groups = value as? JsonObject ?: continue
        val instant = if (epoch > 10_000_000_000L) Instant.ofEpochMilli(epoch) else Instant.ofEpochSecond(epoch)
        val date = instant.atZone(KYIV).toLocalDate().toString()
        val point = Point(epoch, date, groups)
        val current = best[date]
        if (current == null || point.epoch >= current.epoch) best[date] = point
    }
    return best.values.sortedBy { it.epoch }
}

private fun slotsFor(groups: JsonObject, group: String?): List<String> {
    val hours = if (group == null) null else groups.child(group)
    return (1..24).map { hour -> hours?.text(hour.toString()) ?: "yes" }
}
