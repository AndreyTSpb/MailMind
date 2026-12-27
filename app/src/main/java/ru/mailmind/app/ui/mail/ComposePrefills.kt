package ru.mailmind.app.ui.mail

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** Короткоживущие заготовки текста для пересылки: не попадают в URL и не хранятся на диске. */
object ComposePrefills {
    private val nextId = AtomicLong(0)
    private val values = ConcurrentHashMap<String, String>()

    fun put(body: String): String {
        val key = nextId.incrementAndGet().toString()
        values[key] = body
        if (values.size > 8) values.keys.take(values.size - 8).forEach(values::remove)
        return key
    }

    fun take(key: String): String? = if (key.isBlank()) null else values.remove(key)
}
