package ua.svitlo.app.dtek

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

internal fun JsonObject.child(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

internal fun JsonElement?.flag(default: Boolean): Boolean = when (this) {
    null, is JsonNull -> default
    is JsonPrimitive -> booleanOrNull ?: default
    else -> default
}

/** WebView.evaluateJavascript JSON-encodes the returned string, so unwrap once when needed. */
internal fun parseJsJson(raw: String): JsonElement? {
    if (raw.isBlank() || raw == "null") return null
    val first = try {
        Json.parseToJsonElement(raw)
    } catch (_: Exception) {
        return null
    }
    if (first is JsonPrimitive && first.isString) {
        return try {
            Json.parseToJsonElement(first.content)
        } catch (_: Exception) {
            null
        }
    }
    return first
}
