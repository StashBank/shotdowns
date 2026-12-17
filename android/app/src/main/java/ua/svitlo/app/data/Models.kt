package ua.svitlo.app.data

import kotlinx.serialization.Serializable

@Serializable
data class Address(
    val id: String,
    val name: String,
    val city: String,
    val street: String,
    val house: String,
)

@Serializable
data class DaySchedule(
    val date: String,
    val slots: List<String> = emptyList(),
)

@Serializable
data class LineSchedule(
    val group: String? = null,
    val name: String = "Графік",
    val days: List<DaySchedule> = emptyList(),
)

@Serializable
data class Schedule(
    val lines: List<LineSchedule> = emptyList(),
    val type: String? = null,
    val subType: String? = null,
    val startDate: String? = null,
    val endDate: String? = null,
    val updated: String? = null,
)

@Serializable
data class CachedSchedule(
    val schedule: Schedule,
    val savedAt: Long,
)

@Serializable
data class Persisted(
    val addresses: List<Address> = emptyList(),
    val schedules: Map<String, CachedSchedule> = emptyMap(),
    val streets: Map<String, List<String>> = emptyMap(),
    val streetsSavedAt: Long = 0,
)
