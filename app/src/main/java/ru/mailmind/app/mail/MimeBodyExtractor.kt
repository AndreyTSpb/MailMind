package ru.mailmind.app.mail

import java.nio.charset.Charset
import java.net.URLDecoder
import java.util.Base64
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

    data class AttachmentContent(
        val name: String,
        val mimeType: String,
        val bytes: ByteArray,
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

    /** Читает вложение по индексу в том же порядке, в каком extract() вернул имена. */
    fun readAttachment(part: Part, index: Int, maxBytes: Int): AttachmentContent? {
        val parts = LinkedHashMap<String, Part>()
        collectAttachmentParts(part, 0, parts)
        val selected = parts.values.elementAtOrNull(index) ?: return null
        val name = selected.fileName
            ?.let { runCatching { MimeUtility.decodeText(it) }.getOrDefault(it) }
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "Вложение"
        val mimeType = runCatching { selected.contentType }.getOrNull()?.substringBefore(';')
            ?.trim()?.takeIf { it.isNotEmpty() } ?: "application/octet-stream"
        val bytes = selected.inputStream.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                if (total > maxBytes) throw MailException("Вложение больше допустимого размера.")
                out.write(buffer, 0, count)
            }
            out.toByteArray()
        }
        return AttachmentContent(name, mimeType, bytes)
    }

    /** Возвращает HTML-тело письма, заменяя встроенные cid:-картинки на data-URI. */
    fun extractHtmlDocument(
        part: Part,
        maxHtmlChars: Int = 2_000_000,
        maxInlineBytes: Int = 20 * 1024 * 1024,
    ): String? {
        val html = StringBuilder()
        val inline = LinkedHashMap<String, AttachmentContent>()
        collectHtml(part, 0, html, inline, maxHtmlChars, maxInlineBytes)
        if (html.isBlank()) return null
        val cid = Regex("(?i)cid:([^\\s\"'<>)]+)")
        return cid.replace(html.toString()) { match ->
            val raw = match.groupValues[1]
            val decoded = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
            val keys = listOf(raw, decoded).flatMap { listOf(it, it.trim('<', '>'), it.lowercase()) }
            val image = keys.firstNotNullOfOrNull { inline[it] }
            if (image == null) {
                match.value
            } else {
                "data:${image.mimeType};base64," +
                    Base64.getEncoder().encodeToString(image.bytes)
            }
        }
    }

    private fun collectHtml(
        part: Part,
        depth: Int,
        html: StringBuilder,
        inline: MutableMap<String, AttachmentContent>,
        maxHtmlChars: Int,
        maxInlineBytes: Int,
    ) {
        if (depth > MAX_DEPTH) return
        val disposition = runCatching { part.disposition }.getOrNull()?.lowercase()
        val isMultipart = runCatching { part.isMimeType("multipart/*") }.getOrDefault(false)
        val contentType = runCatching { part.contentType }.getOrNull()?.lowercase().orEmpty()
        val isHtml = contentType.startsWith("text/html")
        val isImage = contentType.startsWith("image/")
        if (isMultipart) {
            val multipart = runCatching { part.content as? Multipart }.getOrNull() ?: return
            for (i in 0 until multipart.count) {
                runCatching { collectHtml(multipart.getBodyPart(i), depth + 1, html, inline, maxHtmlChars, maxInlineBytes) }
            }
            return
        }
        if (runCatching { part.isMimeType("message/rfc822") }.getOrDefault(false)) {
            val nested = runCatching { part.content as? Part }.getOrNull()
            if (nested != null) collectHtml(nested, depth + 1, html, inline, maxHtmlChars, maxInlineBytes)
            return
        }
        if (isHtml && disposition != Part.ATTACHMENT && html.length < maxHtmlChars) {
            readText(part, maxHtmlChars - html.length)?.let { html.append(it) }
            return
        }
        val contentId = runCatching { part.getHeader("Content-ID")?.firstOrNull() }
            .getOrNull()?.trim()?.trim('<', '>')?.takeIf { it.isNotEmpty() }
        if (isImage && (disposition == Part.INLINE || contentId != null)) {
            val name = runCatching { part.fileName }.getOrNull()
                ?.let { runCatching { MimeUtility.decodeText(it) }.getOrDefault(it) }
                ?.trim()?.takeIf { it.isNotEmpty() } ?: "Вложение"
            val mime = runCatching { part.contentType }.getOrNull()?.substringBefore(';')
                ?.trim()?.takeIf { it.isNotEmpty() } ?: "application/octet-stream"
            val bytes = runCatching {
                part.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > maxInlineBytes) return@use null
                        out.write(buffer, 0, count)
                    }
                    out.toByteArray()
                }
            }.getOrNull() ?: return
            val value = AttachmentContent(name, mime, bytes)
            inline.putIfAbsent(contentId ?: name, value)
            if (contentId != null) inline.putIfAbsent(contentId.lowercase(), value)
        }
    }

    private fun collectAttachmentParts(part: Part, depth: Int, result: LinkedHashMap<String, Part>) {
        if (depth > MAX_DEPTH) return
        val disposition = runCatching { part.disposition }.getOrNull()?.lowercase()
        val fileName = runCatching { part.fileName }.getOrNull()
            ?.let { name -> runCatching { MimeUtility.decodeText(name) }.getOrDefault(name) }
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        val isMultipart = runCatching { part.isMimeType("multipart/*") }.getOrDefault(false)
        if (disposition == Part.ATTACHMENT || (fileName != null && !isMultipart)) {
            result.putIfAbsent(fileName ?: "Вложение", part)
            return
        }
        if (isMultipart) {
            val multipart = runCatching { part.content as? Multipart }.getOrNull() ?: return
            for (i in 0 until multipart.count) {
                runCatching { collectAttachmentParts(multipart.getBodyPart(i), depth + 1, result) }
            }
        }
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
