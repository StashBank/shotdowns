package ua.svitlo.app.data

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

internal const val SVITLO_API = "https://svitlo-vyshneve.duckdns.org"

class ApiException(
    val status: Int,
    message: String,
    val code: String? = null,
) : Exception(message)

internal fun readApiError(status: Int, body: String): ApiException {
    val obj = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
    val detail = (obj?.get("detail") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    val code = (obj?.get("code") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    return ApiException(status, detail ?: "Помилка $status", code)
}

internal fun scheduleBody(city: String, street: String, payload: JsonObject): String =
    buildJsonObject {
        put("city", city.trim())
        put("street", street.trim())
        put("payload", payload)
    }.toString()

// encodeDefaults: без notify у запиті сервер лишив би попередній вибір.
internal val apiJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

class SvitloApi(private val base: String = SVITLO_API) {
    private val json = apiJson

    fun login(nickname: String, password: String): AuthResponse =
        post("login", credentials(nickname, password), "", AuthResponse.serializer())

    fun register(nickname: String, password: String): AuthResponse =
        post("register", credentials(nickname, password), "", AuthResponse.serializer())

    fun logout(token: String) {
        call("POST", "logout", null, token)
    }

    fun changePassword(token: String, current: String, newPassword: String) {
        val body = json.encodeToString(PasswordChange.serializer(), PasswordChange(current, newPassword))
        call("POST", "password", body, token)
    }

    fun listFilters(token: String): List<Address> {
        val text = call("GET", "filters", null, token)
        if (text.isBlank()) return emptyList()
        return json.decodeFromString(ListSerializer(Address.serializer()), text)
    }

    fun saveFilter(token: String, address: Address): Address {
        val body = json.encodeToString(Address.serializer(), address)
        val text = call("POST", "filters", body, token)
        return json.decodeFromString(Address.serializer(), text)
    }

    fun deleteFilter(token: String, id: String) {
        call("DELETE", "filters/${encode(id)}", null, token)
    }

    /** Відповідь ДТЕК як є, щоб вебверсія показувала той самий графік. */
    fun pushSchedule(token: String, city: String, street: String, payload: JsonObject) {
        call("POST", "schedule", scheduleBody(city, street, payload), token)
    }

    private fun credentials(nickname: String, password: String): String =
        json.encodeToString(Credentials.serializer(), Credentials(nickname, password))

    private fun <T> post(
        path: String,
        body: String,
        token: String,
        serializer: kotlinx.serialization.DeserializationStrategy<T>,
    ): T {
        val text = call("POST", path, body, token)
        return json.decodeFromString(serializer, text)
    }

    private fun call(method: String, path: String, body: String?, token: String): String {
        val connection = (URL("$base/api/$path").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/json")
            if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (body != null) {
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            if (status !in 200..299) {
                val text = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw readApiError(status, text)
            }
            if (status == HttpURLConnection.HTTP_NO_CONTENT) return ""
            return connection.inputStream?.bufferedReader()?.use { it.readText() }.orEmpty()
        } catch (e: ApiException) {
            throw e
        } catch (e: IOException) {
            throw IOException("Немає з’єднання з інтернетом", e)
        } finally {
            connection.disconnect()
        }
    }

    private fun encode(value: String): String =
        java.net.URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
}
