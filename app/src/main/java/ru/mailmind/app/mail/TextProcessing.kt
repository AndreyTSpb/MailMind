package ru.mailmind.app.mail

import java.util.Locale

/**
 * Превращает HTML и цитаты в компактный текст.
 * Логика повторяет проверенный парсер MailSorter и покрыта JVM-тестами.
 */
object TextProcessing {
    const val DEFAULT_BODY_LIMIT = 6000
    private const val QUOTE_SCAN_LIMIT = 20000

    private val skipBlock = Regex(
        "(?is)<(script|style|head|title|noscript|template|svg)\\b[^>]*>.*?</\\1\\s*>",
    )
    private val htmlComment = Regex("(?s)<!--.*?-->")
    private val blockTags = Regex(
        "(?i)</?(p|div|br|li|tr|td|th|h[1-6]|blockquote|pre|table|section|article|header|footer)\\b[^>]*>",
    )
    private val anyTag = Regex("(?s)<[^>]+>")
    private val entity = Regex("&(#x?[0-9a-fA-F]+|[a-zA-Z]+);")

    private val namedEntities = mapOf(
        "amp" to "&",
        "lt" to "<",
        "gt" to ">",
        "quot" to "\"",
        "apos" to "'",
        "nbsp" to " ",
        "laquo" to "«",
        "raquo" to "»",
        "mdash" to "—",
        "ndash" to "–",
        "hellip" to "…",
        "copy" to "©",
        "reg" to "®",
        "trade" to "™",
    )

    private val quoteStarts = listOf(
        Regex("^-{2,}\\s*(original message|пересылаемое сообщение|исходное сообщение)", RegexOption.IGNORE_CASE),
        Regex("^(от|from)\\s*:\\s*.+$", RegexOption.IGNORE_CASE),
        Regex("^(письмо от|sent from my|отправлено из)", RegexOption.IGNORE_CASE),
        Regex("^_{5,}$"),
    )

    fun htmlToText(html: String): String {
        if (html.isBlank()) return ""
        var text = skipBlock.replace(html, " ")
        text = htmlComment.replace(text, " ")
        text = blockTags.replace(text, "\n")
        text = anyTag.replace(text, "")
        text = decodeEntities(text)
        return normalize(text)
    }

    fun decodeEntities(input: String): String = entity.replace(input) { match ->
        val value = match.groupValues[1]
        val decoded = when {
            value.startsWith("#x", ignoreCase = true) ->
                value.drop(2).toIntOrNull(16)?.takeIf { it in 0..0x10FFFF }?.let { String(Character.toChars(it)) }
            value.startsWith("#") ->
                value.drop(1).toIntOrNull()?.takeIf { it in 0..0x10FFFF }?.let { String(Character.toChars(it)) }
            else -> namedEntities[value.lowercase(Locale.ROOT)]
        }
        decoded ?: match.value
    }

    fun normalize(text: String): String {
        val replaced = text.replace("\r\n", "\n").replace('\r', '\n').replace('\u00A0', ' ')
        val lines = replaced.split('\n').map { it.replace(Regex("[ \\t]+"), " ").trim() }
        val result = mutableListOf<String>()
        for (line in lines) {
            if (line.isNotEmpty()) {
                result += line
            } else if (result.isNotEmpty() && result.last().isNotEmpty()) {
                result += ""
            }
        }
        while (result.isNotEmpty() && result.last().isEmpty()) result.removeAt(result.lastIndex)
        return result.joinToString("\n")
    }

    fun stripQuoted(text: String): String {
        val lines = text.split('\n')
        for ((index, line) in lines.take(200).withIndex()) {
            val stripped = line.trim()
            if (stripped.startsWith(">")) {
                return lines.take(index).joinToString("\n").trim()
            }
            if (quoteStarts.any { it.matches(stripped) }) {
                val head = lines.take(index).joinToString("\n").trim()
                // Строка «От: ...» иногда является частью тела — отрезаем только
                // если выше уже есть содержательный текст.
                if (head.isNotEmpty()) return head
            }
        }
        return text.trim()
    }

    fun prepareBody(
        plain: String?,
        html: String? = null,
        limit: Int = DEFAULT_BODY_LIMIT,
    ): String {
        val source = plain?.takeIf { it.isNotBlank() } ?: html?.let(::htmlToText).orEmpty()
        val normalized = normalize(source).take(QUOTE_SCAN_LIMIT)
        return stripQuoted(normalized).take(limit).trim()
    }

    fun makeSnippet(body: String, subject: String, limit: Int = 180): String {
        val compact = body.takeIf { it.isNotBlank() }?.let { normalize(it).replace('\n', ' ') }
            ?: subject
        val clean = compact.replace(Regex("\\s+"), " ").trim()
        return if (clean.length <= limit) clean else clean.take(limit).trimEnd() + "…"
    }

    fun makeSearchText(vararg fields: String): String =
        fields.joinToString("\n").lowercase(Locale.ROOT)
}
