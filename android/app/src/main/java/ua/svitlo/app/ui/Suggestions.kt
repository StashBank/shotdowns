package ua.svitlo.app.ui

internal fun visibleSuggestions(
    all: List<String>,
    query: String,
    suggestWhenBlank: Boolean = true,
): List<String> {
    val trimmed = query.trim()
    if (trimmed.isEmpty() && !suggestWhenBlank) return emptyList()
    val matched = if (trimmed.isEmpty()) all else all.filter { it.contains(trimmed, ignoreCase = true) }
    if (matched.size == 1 && matched[0].equals(trimmed, ignoreCase = true)) return emptyList()
    return matched.take(8)
}
