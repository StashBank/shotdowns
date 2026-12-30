package ua.svitlo.app.data

import android.content.Context
import java.io.File
import kotlinx.serialization.json.Json

class Store(context: Context) {
    private val file = File(context.filesDir, "svitlo.json")
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }
    fun read(): Persisted = synchronized(lock) {
        if (!file.exists() || file.length() == 0L) return Persisted()
        try {
            json.decodeFromString<Persisted>(file.readText())
        } catch (_: Exception) {
            Persisted()
        }
    }

    fun write(data: Persisted) = synchronized(lock) {
        file.parentFile?.mkdirs()
        val text = json.encodeToString(Persisted.serializer(), data)
        val tmp = File(file.parentFile, "svitlo.json.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            file.writeText(text)
            tmp.delete()
        }
    }

    /** Читає і записує без проміжку, у який міг би втрутитися інший запис. */
    fun update(block: (Persisted) -> Persisted) = synchronized(lock) {
        val before = read()
        val after = block(before)
        if (after !== before) write(after)
    }

    private companion object {
        // Один на процес: у файл пишуть і екран, і фонове оновлення.
        val lock = Any()
    }
}
