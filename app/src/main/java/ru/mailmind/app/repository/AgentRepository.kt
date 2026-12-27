package ru.mailmind.app.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.mailmind.app.ai.AiClassifier
import ru.mailmind.app.ai.AiException
import ru.mailmind.app.ai.AiResponseException
import ru.mailmind.app.ai.LocalClassifier
import ru.mailmind.app.data.AccountEntity
import ru.mailmind.app.data.ClassificationCacheDao
import ru.mailmind.app.data.ClassificationCacheEntity
import ru.mailmind.app.data.FolderDao
import ru.mailmind.app.data.MessageDao
import ru.mailmind.app.data.MessageEntity
import ru.mailmind.app.data.SettingsStore
import ru.mailmind.app.mail.MailException
import ru.mailmind.app.mail.MessageIds
import ru.mailmind.app.model.AiBackend
import ru.mailmind.app.model.AutoSortPolicy
import ru.mailmind.app.model.ClassificationInput
import ru.mailmind.app.model.ClassificationResult
import ru.mailmind.app.model.FolderSortTargets
import ru.mailmind.app.model.MailCategory
import ru.mailmind.app.model.MailProvider
import ru.mailmind.app.model.mailMindChildNameFor

data class AgentResult(
    val processed: Int,
    val moved: Int,
    val failed: Int,
    val error: String? = null,
    val usedAi: Boolean = false,
)

class AgentRepository(
    private val messageDao: MessageDao,
    private val classificationCacheDao: ClassificationCacheDao,
    private val folderDao: FolderDao,
    private val accountRepository: AccountRepository,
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
        val account = accountRepository.getAccount(accountId)
            ?: return@withLock AgentResult(0, 0, 0, "Почтовый ящик не найден.")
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
            if (autoSort && config != null) {
                // Письма с восстановленной по Message-ID разметкой уже не попадают
                // в candidates, но всё ещё могут лежать во «Входящих».
                val outcome = autoSortAiClassified(account, AUTO_SORT_SCAN_LIMIT)
                return@withLock AgentResult(
                    processed = 0,
                    moved = outcome.moved,
                    failed = 0,
                    error = outcome.error,
                    usedAi = true,
                )
            }
            return@withLock AgentResult(0, 0, 0, null, usedAi = config != null)
        }

        var processed = 0
        var moved = 0
        var error: String? = null
        val batchSize = if (config?.backend == AiBackend.LOCAL) LOCAL_AI_BATCH_SIZE else AI_BATCH_SIZE
        try {
            if (config != null) {
                for (chunk in candidates.chunked(batchSize)) {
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
                        save(message, result, SOURCE_AI)
                        processed += 1
                    }
                }
            } else {
                for (message in candidates) {
                    val result = localClassifier.classify(message.toInput(includeBody = true))
                    save(message, result, SOURCE_LOCAL)
                    processed += 1
                }
            }

            if (autoSort && config != null) {
                val outcome = autoSortAiClassified(account, AUTO_SORT_SCAN_LIMIT)
                moved = outcome.moved
                if (outcome.error != null) error = joinErrors(error, outcome.error)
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

    /**
     * Однократно применяет автосортировку к письмам, которые ИИ уже разметил.
     * Нужна, если автосортировку включили после классификации или на другом ящике.
     */
    suspend fun applyAutoSortToClassified(
        accountId: Long,
        limit: Int = AUTO_SORT_SCAN_LIMIT,
    ): AgentResult = mutex.withLock {
        val account = accountRepository.getAccount(accountId)
            ?: return@withLock AgentResult(0, 0, 0, "Почтовый ящик не найден.")
        val outcome = autoSortAiClassified(account, limit)
        AgentResult(
            processed = 0,
            moved = outcome.moved,
            failed = 0,
            error = outcome.error,
            usedAi = true,
        )
    }

    private suspend fun autoSortAiClassified(
        account: AccountEntity,
        limit: Int,
    ): SortOutcome {
        val messages = messageDao.getAiClassifiedForSort(account.id, MailRepository.INBOX, limit)
        if (messages.isEmpty()) return SortOutcome(0, null)
        val pairs = messages.mapNotNull { message ->
            val category = message.categoryEnum ?: return@mapNotNull null
            val result = ClassificationResult(
                id = message.id,
                importance = message.importance,
                category = category,
                needsReply = message.needsReply,
                summary = message.summary.orEmpty(),
                reason = message.reason.orEmpty(),
                confidence = message.confidence ?: 0.0,
            )
            message to result
        }
        return autoSortMessages(account, pairs)
    }

    private suspend fun autoSortMessages(
        account: AccountEntity,
        candidates: List<Pair<MessageEntity, ClassificationResult>>,
    ): SortOutcome {
        val byCategory = LinkedHashMap<MailCategory, MutableList<Long>>()
        for ((message, result) in candidates) {
            if (!isAutoSortable(result, message)) continue
            byCategory.getOrPut(result.category) { mutableListOf() } += message.id
        }
        if (byCategory.isEmpty()) return SortOutcome(0, null)

        val targets = LinkedHashMap<String, MutableList<Long>>()
        val createCategories = LinkedHashSet<MailCategory>()
        for ((category, ids) in byCategory) {
            val target = settings.folderMapping(account.id, category) ?: FolderSortTargets.MAILMIND
            when (target) {
                FolderSortTargets.NONE -> Unit
                FolderSortTargets.MAILMIND -> createCategories += category
                else -> {
                    val folder = folderDao.getFolder(account.id, target)
                    if (folder == null) {
                        return SortOutcome(
                            0,
                            "Папка назначения «$target» не найдена. " +
                                "Проверьте настройки сортировки папок для этого ящика.",
                        )
                    }
                    targets.getOrPut(folder.name) { mutableListOf() } += ids
                }
            }
        }
        if (createCategories.isNotEmpty()) {
            val resolved = resolveMailMindTargets(account, createCategories)
            if (resolved.isFailure) {
                return SortOutcome(
                    0,
                    resolved.exceptionOrNull()?.message ?: "Не удалось подготовить папки MailMind.",
                )
            }
            val paths = resolved.getOrThrow()
            for (category in createCategories) {
                val path = paths[category]
                    ?: return SortOutcome(0, "Не удалось определить папку MailMind для «${category.title}».")
                targets.getOrPut(path) { mutableListOf() } += byCategory[category].orEmpty()
            }
        }

        var moved = 0
        val movedIds = mutableListOf<Long>()
        var error: String? = null
        val yandex = account.providerEnum == MailProvider.YANDEX
        for ((index, entry) in targets.entries.withIndex()) {
            val (target, ids) = entry
            val moveResult = mailRepository.moveMessages(account.id, ids, target)
            if (moveResult.isSuccess) {
                val batchOutcome = moveResult.getOrThrow()
                moved += batchOutcome.moved
                if (batchOutcome.moved > 0) {
                    movedIds += messageDao.getByIds(ids)
                        .filter { it.accountId == account.id && it.folder == target }
                        .map { it.id }
                }
            } else {
                error = moveResult.exceptionOrNull()?.message
                    ?: "Не удалось перенести письма в папку «$target»."
                break
            }
            // Яндекс ограничивает частоту подключений: не открываем следующее
            // соединение сразу после предыдущего.
            if (yandex && index < targets.size - 1) delay(YANDEX_BATCH_PAUSE_MS)
        }
        if (movedIds.isNotEmpty()) {
            settings.saveLastAutoSort(account.id, movedIds)
        }
        return SortOutcome(moved, error)
    }

    /**
     * Возвращает во «Входящие» письма последней партии, перенесённой автосортировкой.
     * Запись очищается только после успешной попытки, чтобы при ошибке можно было повторить.
     */
    suspend fun undoLastAutoSort(): AgentResult = mutex.withLock {
        val accountId = settings.lastAutoSortAccountId()
        val messageIds = settings.lastAutoSortMessageIds().toList()
        if (accountId == null || messageIds.isEmpty()) {
            settings.clearLastAutoSort()
            return@withLock AgentResult(0, 0, 0, "Нет автосортировки для отмены.")
        }
        val account = accountRepository.getAccount(accountId)
        if (account == null) {
            settings.clearLastAutoSort()
            return@withLock AgentResult(0, 0, 0, "Почтовый ящик для отмены автосортировки не найден.")
        }
        val result = mailRepository.moveMessages(accountId, messageIds, MailRepository.INBOX)
        result.fold(
            onSuccess = { outcome ->
                settings.clearLastAutoSort()
                AgentResult(
                    processed = 0,
                    moved = outcome.moved,
                    failed = outcome.missing,
                    error = null,
                    usedAi = false,
                )
            },
            onFailure = { failure ->
                AgentResult(
                    processed = 0,
                    moved = 0,
                    failed = 0,
                    error = failure.message ?: "Не удалось вернуть письма во «Входящие».",
                    usedAi = false,
                )
            },
        )
    }

    private suspend fun resolveMailMindTargets(
        account: AccountEntity,
        categories: Set<MailCategory>,
    ): Result<Map<MailCategory, String>> {
        val separator = settings.folderSeparator(account.id)
        if (separator != null) {
            val expected = categories.associateWith { category ->
                FolderSortTargets.mailMindPath(account.providerEnum, category, separator)
            }
            if (expected.values.all { folderDao.getFolder(account.id, it) != null }) {
                return Result.success(expected)
            }
        }
        val childNames = categories.associate { category ->
            category.key to category.mailMindChildNameFor(account.providerEnum)
        }
        val ensured = mailRepository.ensureMailMindFolders(account.id, childNames)
        if (ensured.isFailure) {
            return Result.failure(
                ensured.exceptionOrNull()
                    ?: MailException("Не удалось создать папки MailMind под «Входящими»."),
            )
        }
        val paths = ensured.getOrThrow()
        val result = LinkedHashMap<MailCategory, String>()
        for (category in categories) {
            val path = paths[category.key]
                ?: return Result.failure(
                    MailException("Сервер не вернул папку MailMind для категории «${category.title}»."),
                )
            result[category] = path
        }
        return Result.success(result)
    }

    private data class SortOutcome(val moved: Int, val error: String?)

    private fun joinErrors(first: String?, second: String?): String? = when {
        first.isNullOrBlank() -> second
        second.isNullOrBlank() -> first
        first.contains(second) -> first
        else -> "$first; $second"
    }

    private suspend fun save(message: MessageEntity, result: ClassificationResult, source: String) {
        val importance = result.importance.coerceIn(0, 100)
        val summary = result.summary.take(160).ifBlank { "Письмо без темы" }
        val reason = result.reason.take(160)
        val confidence = result.confidence.coerceIn(0.0, 1.0)
        val classifiedAt = System.currentTimeMillis()
        messageDao.updateClassification(
            id = message.id,
            category = result.category.key,
            importance = importance,
            needsReply = result.needsReply,
            summary = summary,
            reason = reason,
            confidence = confidence,
            classifiedAt = classifiedAt,
            source = source,
        )
        val stableId = MessageIds.stable(message.messageId) ?: return
        classificationCacheDao.upsert(
            ClassificationCacheEntity(
                accountId = message.accountId,
                messageId = stableId,
                category = result.category.key,
                importance = importance,
                needsReply = result.needsReply,
                summary = summary,
                reason = reason,
                confidence = confidence,
                classifiedAt = classifiedAt,
                classificationSource = source,
            ),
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
        const val LOCAL_AI_BATCH_SIZE = 4
        const val AUTO_SORT_SCAN_LIMIT = 300
        private const val YANDEX_BATCH_PAUSE_MS = 700L
        const val IMPORTANT_THRESHOLD = AutoSortPolicy.IMPORTANT_THRESHOLD
        const val AUTO_SORT_MIN_CONFIDENCE = AutoSortPolicy.MIN_CONFIDENCE
        const val SOURCE_AI = "AI"
        const val SOURCE_LOCAL = "LOCAL"
    }
}
