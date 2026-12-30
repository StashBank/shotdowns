package ua.svitlo.app.data

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

private const val RELEASES = "https://github.com/StashBank/shotdowns/releases"

/** Завжди веде на APK з останнього релізу. Назву файлу задає .github/workflows/android.yml. */
internal const val APK_URL = "$RELEASES/latest/download/svitlo.apk"

/**
 * Номер останньої версії або null, якщо релізів ще немає.
 *
 * GitHub переспрямовує releases/latest на сторінку релізу з тегом. На відміну від GitHub API,
 * тут немає ліміту 60 запитів на годину з однієї IP-адреси, яку мобільні оператори ділять між абонентами.
 */
internal fun fetchLatestVersion(): String? {
    val connection = (URL("$RELEASES/latest").openConnection() as HttpURLConnection).apply {
        requestMethod = "HEAD"
        instanceFollowRedirects = false
        connectTimeout = 10_000
        readTimeout = 10_000
    }
    try {
        val status = connection.responseCode
        if (status !in 300..399) throw IOException("GitHub: $status")
        return versionFromReleaseUrl(connection.getHeaderField("Location"))
    } finally {
        connection.disconnect()
    }
}

internal fun versionFromReleaseUrl(url: String?): String? =
    url?.let { Regex("""/releases/tag/v?(\d+(?:\.\d+)*)$""").find(it) }?.groupValues?.get(1)

internal fun isNewerVersion(latest: String, current: String): Boolean {
    val a = latest.split('.').map { it.toIntOrNull() ?: 0 }
    val b = current.split('.').map { it.toIntOrNull() ?: 0 }
    for (i in 0 until maxOf(a.size, b.size)) {
        val diff = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
        if (diff != 0) return diff > 0
    }
    return false
}
