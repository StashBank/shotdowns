package ua.svitlo.app.ui

import ua.svitlo.app.data.Address
import ua.svitlo.app.data.Schedule

data class CardUi(
    val address: Address,
    val schedule: Schedule? = null,
    val savedAt: Long = 0,
    val loading: Boolean = false,
    val fromCache: Boolean = false,
    val error: String? = null,
)

data class EditorUi(
    val id: String?,
    val name: String,
    val city: String,
    val street: String,
    val house: String,
    val error: String? = null,
)

data class UiState(
    val cards: List<CardUi> = emptyList(),
    val refreshing: Boolean = false,
    val showBrowser: Boolean = false,
    val banner: String? = null,
    val refreshedAt: Long = 0,
    val editor: EditorUi? = null,
    val streets: Map<String, List<String>> = emptyMap(),
    val streetsSavedAt: Long = 0,
    val houseOptions: List<String> = emptyList(),
    val housesLoading: Boolean = false,
)
