package ru.mailmind.app.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.mailmind.app.ai.AiClassifier
import ru.mailmind.app.ai.AiException
import ru.mailmind.app.ai.AiResponseException
import ru.mailmind.app.ai.LocalClassifier
import ru.mailmind.app.data.MessageDao
import ru.mailmind.app.data.MessageEntity
import ru.mailmind.app.data.SettingsStore
import ru.mailmind.app.model.ClassificationInput
import ru.mailmind.app.model.ClassificationResult
import ru.mailmind.app.model.AutoSortPolicy
import ru.mailmind.app.model.MailCategory

data class AgentResult(
    val processed: Int,
    val moved: Int,
    val failed: Int,
    val error: String? = null,
    val usedAi: Boolean = false,
)

class AgentRepository(
    private val messageDao: MessageDao,
    private val settings: SettingsStore,
    private val aiClassifier: AiClassifier,
    private val localClassifier: LocalClassifier,
    private val mailRepository: MailRepository,
) {
    private val mutex = Mutex()

    /**
     * Классифицирует письма из «Входящих». Если ИИ настроен — дополнительно
     * переобрабатывает письма, размеченные локальным классификатором.
     * autoSort никогда не удаляет и не отправляет письма.
     */
    suspend fun processPending(
        accountId: Long,
        limit: Int = PROCESS_LIMIT,
        autoSort: Boolean = false,
    ): AgentResult = mutex.withLock {
        val config = settings.aiConfig()
        val unclassified = messageDao.getUnclassified(accountId, MailRepository.INBOX, limit)
        val candidates = if (config != null) {
            val local = if (unclassified.size < limit) {
                messageDao.getLocalClassified(
                    accountId,
                    MailRepository.INBOX,
                    limit - unclassified.size,
                )
            } else {
                emptyList()
            }
            (unclassified + local).distinctBy { it.id }.sortedByDescending { it.receivedAt }.take(limit)
        } else {
            unclassified
        }
        if (candidates.isEmpty()) {
            return@withLock AgentResult(0, 0, 0, null, usedAi = config != null)
        }

        var processed = 0
        var moved = 0
        var error: String? = null
        val results = mutableMapOf<Long, ClassificationResult>()
        val byId = candidates.associateBy { it.id }
        try {
            if (config != null) {
                for (chunk in candidates.chunked(AI_BATCH_SIZE)) {
                    val inputs = chunk.map { it.toInput(includeBody = config.sendBodies) }
                    val chunkResults = try {
                        aiClassifier.classify(config, inputs)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = userAiError(e)
                        break
                    }
                    val chunkIds = chunk.map { it.id }.toSet()
                    val resultById = chunkResults
                        .filter { it.id in chunkIds }
                        .associateBy { it.id }
                    for (message in chunk) {
                        val result = resultById[message.id] ?: continue
                        save(message.id, result, SOURCE_AI)
                        results[message.id] = result
                        processed += 1
                    }
                }
            } else {
                for (message in candidates) {
                    val result = localClassifier.classify(message.toInput(includeBody = true))
                    save(message.id, result, SOURCE_LOCAL)
                    results[message.id] = result
                    processed += 1
                }
            }

            if (autoSort && config != null && results.isNotEmpty()) {
                val ensuredFolders = mutableSetOf<String>()
                for ((id, result) in results) {
                    val message = byId[id] ?: continue
                    if (!isAutoSortable(result, message)) continue
                    val target = result.category.aiFolderName
                    if (ensuredFolders.add(target)) {
                        val ensured = mailRepository.ensureFolder(accountId, target)
                        if (ensured.isFailure) {
                            if (error == null) error = ensured.exceptionOrNull()?.message
                            continue
                        }
                    }
                    val moveResult = mailRepository.moveMessage(accountId, id, target)
                    if (moveResult.isSuccess) {
                        moved += 1
                    } else if (error == null) {
                        error = moveResult.exceptionOrNull()?.message
                    }
                }
            }
            AgentResult(
                processed = processed,
                moved = moved,
                failed = candidates.size - processed,
                error = error,
                usedAi = config != null,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AgentResult(
                processed = processed,
                moved = moved,
                failed = candidates.size - processed,
                error = error ?: userAiError(e),
                usedAi = config != null,
            )
        }
    }

    private suspend fun save(id: Long, result: ClassificationResult, source: String) {
        messageDao.updateClassification(
            id = id,
            category = result.category.key,
            importance = result.importance.coerceIn(0, 100),
            needsReply = result.needsReply,
            summary = result.summary.take(160).ifBlank { "Письмо без темы" },
            reason = result.reason.take(160),
            confidence = result.confidence.coerceIn(0.0, 1.0),
            classifiedAt = System.currentTimeMillis(),
            source = source,
        )
    }

    private fun MessageEntity.toInput(includeBody: Boolean): ClassificationInput = ClassificationInput(
        id = id,
        fromName = fromName,
        fromAddress = fromAddress,
        subject = subject,
        bodyText = if (includeBody) bodyText else "",
        receivedAt = receivedAt,
    )

    private fun isAutoSortable(result: ClassificationResult, message: MessageEntity): Boolean {
        if (message.folder != MailRepository.INBOX) return false
        return AutoSortPolicy.isEligible(
            category = result.category,
            importance = result.importance,
            needsReply = result.needsReply,
            confidence = result.confidence,
        )
    }

    private fun userAiError(error: Throwable): String = when (error) {
        is AiException, is AiResponseException ->
            error.message ?: "ИИ-сервис вернул ошибку."
        else -> {
            val detail = error.message?.takeIf { it.isNotBlank() }
            if (detail == null) "Не удалось получить ответ ИИ." else "Ошибка ИИ: ${detail.take(240)}"
        }
    }

    companion object {
        const val PROCESS_LIMIT = 40
        const val AI_BATCH_SIZE = 10
        const val IMPORTANT_THRESHOLD = AutoSortPolicy.IMPORTANT_THRESHOLD
        const val AUTO_SORT_MIN_CONFIDENCE = AutoSortPolicy.MIN_CONFIDENCE
        const val SOURCE_AI = "AI"
        const val SOURCE_LOCAL = "LOCAL"
    }
}
