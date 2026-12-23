package ru.mailmind.app.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import ru.mailmind.app.model.ClassificationResult
import ru.mailmind.app.model.MailCategory

class AiResponseException(message: String) : Exception(message)

/**
 * Разбирает ответ модели терпимо к markdown-обёрткам, строковым числам и
 * нестандартным именам полей. Всё, что не прошло проверку, отбрасывается.
 */
object ClassificationParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val fence = Regex("```(?:json)?\\s*(.*?)```", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

    fun parse(
        raw: String,
        fallbackSummaries: Map<Long, String> = emptyMap(),
    ): List<ClassificationResult> {
        val root = extractJson(raw)
        val items = when (root) {
            is JsonArray -> root
            is JsonObject -> {
                val list = root["items"] ?: root["messages"] ?: root["results"]
                when (list) {
                    is JsonArray -> list
                    else -> if (root.containsKey("id")) JsonArray(listOf(root)) else JsonArray(emptyList())
                }
            }
            else -> JsonArray(emptyList())
        }
        return items.mapNotNull { element ->
            (element as? JsonObject)?.let { parseItem(it, fallbackSummaries) }
        }.distinctBy { it.id }
    }

    private fun extractJson(raw: String): JsonElement {
        var candidate = raw.trim()
        if (candidate.isEmpty()) throw AiResponseException("ИИ вернул пустой ответ.")
        fence.find(candidate)?.let { candidate = it.groupValues[1].trim() }
        val objectStart = candidate.indexOf('{')
        val arrayStart = candidate.indexOf('[')
        val start = listOf(objectStart, arrayStart).filter { it >= 0 }.minOrNull()
            ?: throw AiResponseException("ИИ вернул ответ не в JSON.")
        val opening = candidate[start]
        val closing = if (opening == '{') '}' else ']'
        val end = candidate.lastIndexOf(closing)
        if (end <= start) throw AiResponseException("ИИ вернул неполный JSON.")
        val payload = candidate.substring(start, end + 1)
        return try {
            json.parseToJsonElement(payload)
        } catch (e: Exception) {
            throw AiResponseException("Не удалось разобрать JSON от ИИ.")
        }
    }

    private fun parseItem(
        obj: JsonObject,
        fallbackSummaries: Map<Long, String>,
    ): ClassificationResult? {
        val id = (obj["id"] ?: obj["message_id"] ?: obj["messageId"])
            ?.primitiveString()?.trim()?.toLongOrNull() ?: return null
        val categoryRaw = (obj["category"] ?: obj["категория"])?.primitiveString()
        val category = MailCategory.fromAiValue(categoryRaw) ?: MailCategory.OTHER
        val importanceRaw = (obj["importance"] ?: obj["важность"])?.primitiveDoubleOrNull()
        val priorityRaw = (obj["priority"] ?: obj["приоритет"])?.primitiveDoubleOrNull()
        val importance = when {
            importanceRaw != null -> importanceRaw.toInt().coerceIn(0, 100)
            priorityRaw != null -> {
                val scaled = if (priorityRaw in 1.0..5.0) priorityRaw * 20 else priorityRaw
                scaled.toInt().coerceIn(0, 100)
            }
            else -> 50
        }
        val needsReply = (obj["needs_reply"] ?: obj["needsReply"] ?: obj["reply_needed"])
            ?.primitiveBooleanOrNull() ?: false
        val summary = (obj["summary"] ?: obj["суть"])?.primitiveString()
            ?.replace(Regex("\\s+"), " ")?.trim()?.take(160)
            ?.ifBlank { fallbackSummaries[id].orEmpty() }
            ?: fallbackSummaries[id].orEmpty()
        val reason = (obj["reason"] ?: obj["причина"])?.primitiveString()
            ?.replace(Regex("\\s+"), " ")?.trim()?.take(160)
            ?.ifBlank { "Категория определена ИИ." } ?: "Категория определена ИИ."
        var confidence = (obj["confidence"] ?: obj["уверенность"])?.primitiveDoubleOrNull() ?: 0.7
        if (confidence > 1.0) confidence /= 100.0
        return ClassificationResult(
            id = id,
            importance = importance,
            category = category,
            needsReply = needsReply,
            summary = summary,
            reason = reason,
            confidence = confidence.coerceIn(0.0, 1.0),
        )
    }

    private fun JsonElement.primitiveString(): String? =
        (this as? JsonPrimitive)?.contentOrNull

    private fun JsonElement.primitiveDoubleOrNull(): Double? = when (this) {
        is JsonPrimitive -> contentOrNull?.let { value ->
            value.trim().replace(',', '.').toDoubleOrNull()
                ?: Regex("-?\\d+(?:[.,]\\d+)?").find(value)?.value?.replace(',', '.')?.toDoubleOrNull()
        }
        else -> null
    }

    private fun JsonElement.primitiveBooleanOrNull(): Boolean? {
        val primitive = this as? JsonPrimitive ?: return null
        return when (primitive.contentOrNull?.trim()?.lowercase()) {
            "true", "yes", "1", "да", "верно" -> true
            "false", "no", "0", "нет", "неверно" -> false
            else -> null
        }
    }
}
