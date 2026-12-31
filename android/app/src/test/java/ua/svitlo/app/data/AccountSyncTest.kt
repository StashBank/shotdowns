package ua.svitlo.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.svitlo.app.ui.CardUi
import ua.svitlo.app.ui.applyRemoteAddresses
import ua.svitlo.app.ui.guestFiltersToUpload

class AccountSyncTest {
    @Test
    fun notifyChoiceIsAlwaysSentAndDefaultsToOn() {
        val address = Address("a", "Дім", "м. Вишневе", "вул. Південна", "5")
        assertTrue("\"notify\":true" in apiJson.encodeToString(Address.serializer(), address))
        assertTrue("\"notify\":false" in apiJson.encodeToString(Address.serializer(), address.copy(notify = false)))
        val old = """{"id":"a","name":"Дім","city":"м. Вишневе","street":"вул. Південна","house":"5"}"""
        assertEquals(address, apiJson.decodeFromString(Address.serializer(), old))
    }

    @Test
    fun uploadsOnlyCompleteGuestAddressesMissingOnTheServer() {
        val local = listOf(
            Address("a", "Дім", "м. Вишневе", "вул. Південна", "5"),
            Address("b", "Робота", "м. Вишневе", "вул. Київська", "1"),
            Address("c", "", "м. Вишневе", "вул. Київська", "2"),
            Address("d", "Садок", "м. Вишневе", "", "3"),
        )
        val pending = guestFiltersToUpload(local, setOf("b"))
        assertEquals(listOf("a"), pending.map { it.id })
    }

    @Test
    fun remoteListReplacesCardsAndKeepsSavedSchedule() {
        val kept = CardUi(
            address = Address("a", "Старе", "м. Вишневе", "вул. Південна", "5"),
            schedule = Schedule(updated = "15:00"),
            savedAt = 10,
        )
        val dropped = CardUi(address = Address("gone", "X", "м. Вишневе", "вул. Південна", "9"))
        val cached = CachedSchedule(Schedule(updated = "16:00"), 20)
        val remote = listOf(
            Address("a", "Дім", "м. Вишневе", "вул. Південна", "5"),
            Address("b", "Робота", "м. Вишневе", "вул. Київська", "1"),
        )
        val cards = applyRemoteAddresses(listOf(kept, dropped), remote, mapOf("b" to cached))
        assertEquals(listOf("a", "b"), cards.map { it.address.id })
        assertEquals("Дім", cards[0].address.name)
        assertEquals("15:00", cards[0].schedule?.updated)
        assertEquals("16:00", cards[1].schedule?.updated)
        assertEquals(true, cards[1].fromCache)
    }

    @Test
    fun pushesDtekAnswerUnchanged() {
        val payload = Json.parseToJsonElement("""{"data":{"5":{}},"fact":{"update":"30.12.2026 13:16","data":{"1":{}}}}""").jsonObject
        val body = Json.parseToJsonElement(scheduleBody(" м. Вишневе ", "вул. Південна", payload)).jsonObject
        assertEquals("\"м. Вишневе\"", body["city"].toString())
        assertEquals("\"вул. Південна\"", body["street"].toString())
        assertEquals(payload, body["payload"])
    }

    @Test
    fun readsApiErrorDetailAndCode() {
        val error = readApiError(401, """{"detail":"Потрібен вхід","code":"auth"}""")
        assertEquals(401, error.status)
        assertEquals("Потрібен вхід", error.message)
        assertEquals("auth", error.code)
        val plain = readApiError(500, "nope")
        assertEquals("Помилка 500", plain.message)
        assertNull(plain.code)
    }
}
