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
data class AccountUser(
    val id: String,
    val nickname: String,
)

@Serializable
data class AuthResponse(
    val token: String,
    val user: AccountUser,
)

@Serializable
data class Credentials(
    val nickname: String,
    val password: String,
)

@Serializable
data class PasswordChange(
    val current_password: String,
    val new_password: String,
)

@Serializable
data class Persisted(
    val addresses: List<Address> = emptyList(),
    val schedules: Map<String, CachedSchedule> = emptyMap(),
    val streets: Map<String, List<String>> = emptyMap(),
    val streetsSavedAt: Long = 0,
    val sessionToken: String = "",
    val userId: String = "",
    val nickname: String = "",
    val appToken: String = "",
    val guestAddresses: List<Address> = emptyList(),
)
