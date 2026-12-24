package ru.mailmind.app.ai

import ru.mailmind.app.model.AiBackend
import java.net.URI

/**
 * Внешние ИИ-сервисы обязаны использовать HTTPS. Для локального провайдера
 * разрешён HTTP, но только к loopback или адресу локальной сети.
 */
object AiEndpointPolicy {
    fun validate(baseUrl: String, backend: AiBackend): String? {
        val value = baseUrl.trim()
        if (value.isEmpty()) return "Укажите адрес API."
        val uri = runCatching { URI(value) }.getOrNull()
            ?: return "Некорректный адрес API."
        val scheme = uri.scheme?.lowercase()
            ?: return "Адрес API должен начинаться с https://."
        val host = uri.host?.lowercase()
            ?: return "В адресе API не указан хост."
        if (scheme == "https") return null
        if (scheme == "http" && backend == AiBackend.LOCAL && isLocalHost(host)) return null
        if (scheme != "http" && scheme != "https") {
            return "Поддерживаются только https:// и http://."
        }
        if (backend == AiBackend.LOCAL) {
            return "Для локального сервера HTTP разрешён только для localhost и адресов локальной сети."
        }
        return "Адрес API должен начинаться с https://."
    }

    fun isLocalHost(rawHost: String): Boolean {
        val host = rawHost.trim().lowercase().removeSurrounding("[", "]")
        if (host.isEmpty()) return false
        if (host == "localhost" || host == "::1") return true
        if (LOCAL_SUFFIXES.any { host.endsWith(it) }) return true
        // Односоставное имя вроде «nas» или «desktop» обычно разрешается в локальной сети.
        if (!host.contains('.') && !host.contains(':')) return true
        val parts = host.split('.')
        if (parts.size == 4) {
            val numbers = parts.map { it.toIntOrNull() ?: return false }
            if (numbers.any { it !in 0..255 }) return false
            val first = numbers[0]
            val second = numbers[1]
            return first == 127 ||
                first == 10 ||
                (first == 172 && second in 16..31) ||
                (first == 192 && second == 168) ||
                (first == 169 && second == 254) ||
                (first == 100 && second in 64..127)
        }
        if (host.contains(':')) {
            return host == "::1" ||
                host.startsWith("fe80:") ||
                host.startsWith("fc") ||
                host.startsWith("fd")
        }
        return false
    }

    private val LOCAL_SUFFIXES = listOf(
        ".local",
        ".lan",
        ".home",
        ".home.arpa",
        ".internal",
    )
}
