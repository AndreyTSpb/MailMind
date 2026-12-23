package ru.mailmind.app.mail

import java.nio.charset.Charset
import javax.mail.Multipart
import javax.mail.Part
import javax.mail.internet.MimeUtility

/**
 * Достаёт текст и список вложений, не скачивая содержимое вложений.
 */
class MimeBodyExtractor {
    data class Result(
        val plain: String,
        val html: String?,
        val attachments: List<String>,
    )

    fun extract(part: Part): Result {
        val plain = StringBuilder()
        val html = StringBuilder()
        val attachments = LinkedHashSet<String>()
        visit(part, 0, plain, html, attachments)
        return Result(
            plain = plain.toString(),
            html = html.toString().takeIf { it.isNotBlank() },
            attachments = attachments.toList(),
        )
    }

    private fun visit(
        part: Part,
        depth: Int,
        plain: StringBuilder,
        html: StringBuilder,
        attachments: MutableSet<String>,
    ) {
        if (depth > MAX_DEPTH) return
        val disposition = runCatching { part.disposition }.getOrNull()?.lowercase()
        val fileName = runCatching { part.fileName }.getOrNull()
            ?.let { name -> runCatching { MimeUtility.decodeText(name) }.getOrDefault(name) }
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        val isPlain = runCatching { part.isMimeType("text/plain") }.getOrDefault(false)
        val isHtml = runCatching { part.isMimeType("text/html") }.getOrDefault(false)
        val isMultipart = runCatching { part.isMimeType("multipart/*") }.getOrDefault(false)

        if (disposition == Part.ATTACHMENT || (fileName != null && !isMultipart)) {
            attachments += fileName ?: "Вложение"
            return
        }
        if (isMultipart) {
            val multipart = runCatching { part.content as? Multipart }.getOrNull() ?: return
            for (index in 0 until multipart.count) {
                runCatching { visit(multipart.getBodyPart(index), depth + 1, plain, html, attachments) }
            }
            return
        }
        when {
            isPlain -> readText(part)?.let { plain.append(it) }
            isHtml -> readText(part)?.let { html.append(it) }
            runCatching { part.isMimeType("message/rfc822") }.getOrDefault(false) -> {
                val nested = runCatching { part.content as? Part }.getOrNull()
                if (nested != null) visit(nested, depth + 1, plain, html, attachments)
            }
        }
    }

    private fun readText(part: Part, limit: Int = 200_000): String? = runCatching {
        val contentType = part.contentType ?: "text/plain; charset=utf-8"
        val charsetName = runCatching { MimeUtility.javaCharset(contentType) }.getOrNull().orEmpty()
        val charset: Charset = runCatching {
            if (charsetName.isBlank()) Charsets.UTF_8 else Charset.forName(charsetName)
        }.getOrDefault(Charsets.UTF_8)
        part.inputStream.bufferedReader(charset).use { reader ->
            val builder = StringBuilder()
            val buffer = CharArray(4096)
            while (builder.length < limit) {
                val count = reader.read(buffer, 0, minOf(buffer.size, limit - builder.length))
                if (count < 0) break
                builder.append(buffer, 0, count)
            }
            builder.toString()
        }
    }.getOrNull()

    private companion object {
        const val MAX_DEPTH = 8
    }
}
