package ua.svitlo.app.ui

import ua.svitlo.app.data.AccountUser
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
    val busy: Boolean = false,
)

data class AuthUi(
    val loginNick: String = "",
    val loginPassword: String = "",
    val registerNick: String = "",
    val registerPassword: String = "",
    val appToken: String = "",
    val askAppToken: Boolean = false,
    val loginError: String? = null,
    val registerError: String? = null,
    val busy: Boolean = false,
    val pending: String? = null,
)

data class CabinetUi(
    val currentPassword: String = "",
    val newPassword: String = "",
    val confirmPassword: String = "",
    val error: String? = null,
    val ok: String? = null,
    val busy: Boolean = false,
)

data class UiState(
    val cards: List<CardUi> = emptyList(),
    val loaded: Boolean = false,
    /** Лоудер після натискання «Оновити» або потягування. */
    val refreshing: Boolean = false,
    /** Іде будь-яке оновлення, зокрема тихе у фоні. */
    val updating: Boolean = false,
    val showBrowser: Boolean = false,
    val banner: String? = null,
    val editor: EditorUi? = null,
    val streets: Map<String, List<String>> = emptyMap(),
    val streetsSavedAt: Long = 0,
    val houseOptions: List<String> = emptyList(),
    val housesLoading: Boolean = false,
    val user: AccountUser? = null,
    val guestAddresses: List<Address> = emptyList(),
    val auth: AuthUi? = null,
    val cabinet: CabinetUi? = null,
    val appVersion: String? = null,
    /** Версія з GitHub Releases, новіша за встановлену. */
    val newVersion: String? = null,
    val askUpdate: Boolean = false,
)
