package ru.mailmind.app.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.mailmind.app.data.AccountEntity
import ru.mailmind.app.data.CategoryCount
import ru.mailmind.app.data.ClassificationCacheDao
import ru.mailmind.app.data.ClassificationCacheEntity
import ru.mailmind.app.data.FolderDao
import ru.mailmind.app.data.FolderEntity
import ru.mailmind.app.data.MessageDao
import ru.mailmind.app.data.MessageEntity
import ru.mailmind.app.data.SettingsStore
import ru.mailmind.app.mail.BatchMoveData
import ru.mailmind.app.mail.FolderSnapshot
import ru.mailmind.app.mail.IncomingMessage
import ru.mailmind.app.mail.MailErrors
import ru.mailmind.app.mail.MailException
import ru.mailmind.app.mail.MailService
import ru.mailmind.app.mail.MessageIds
import ru.mailmind.app.mail.TextProcessing
import ru.mailmind.app.model.FolderRole
import ru.mailmind.app.model.MailProvider
import java.io.File
import javax.mail.Flags

data class SyncOutcome(
    val accountId: Long,
    val folderName: String,
    val newMessages: List<MessageEntity>,
    val unreadCount: Int,
)

data class BatchMoveOutcome(
    val moved: Int,
    val missing: Int,
)

data class OlderLoadOutcome(
    val loaded: Int,
    val reachedStart: Boolean,
)

data class ServerSearchOutcome(
    val totalMatches: Int,
    val loaded: Int,
)

data class DraftSaveResult(
    val id: Long,
    val uid: Long,
    val folder: String,
)

data class DownloadedAttachment(
    val name: String,
    val mimeType: String,
    val file: File,
)

class MailRepository(
    private val folderDao: FolderDao,
    private val messageDao: MessageDao,
    private val classificationCacheDao: ClassificationCacheDao,
    private val accountRepository: AccountRepository,
    private val settings: SettingsStore,
    private val mailService: MailService,
    private val appFilesDir: File,
) {
    private val syncMutex = Mutex()

    fun observeFolders(accountId: Long): Flow<List<FolderEntity>> = folderDao.observeFolders(accountId)

    fun observeMessages(
        accountId: Long,
        folder: String,
        category: String?,
        query: String,
        limit: Int = 500,
    ): Flow<List<MessageEntity>> =
        messageDao.observeMessages(accountId, folder, category, query.lowercase(), limit)

    fun observeMessage(id: Long): Flow<MessageEntity?> = messageDao.observeById(id)

    suspend fun downloadAttachment(
        accountId: Long,
        messageId: Long,
        index: Int,
    ): Result<DownloadedAttachment> {
        val message = messageDao.getById(messageId)
            ?.takeIf { it.accountId == accountId }
            ?: return Result.failure(MailException("Письмо не найдено в локальной базе."))
        return mailResult(accountId) { account, password ->
            val content = mailService.downloadAttachment(
                connection = account.toConnection(),
                password = password,
                folderName = message.folder,
                uid = message.uid,
                index = index,
            )
            val dir = File(appFilesDir, "attachments").apply { mkdirs() }
            val safeName = content.name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
                .trim().take(120).ifBlank { "attachment" }
            val file = File(dir, "mail_${message.id}_${index}_$safeName")
            file.writeBytes(content.bytes)
            DownloadedAttachment(name = content.name, mimeType = content.mimeType, file = file)
        }
    }

    suspend fun loadHtmlMessage(accountId: Long, messageId: Long): Result<String?> {
        val message = messageDao.getById(messageId)
            ?.takeIf { it.accountId == accountId }
            ?: return Result.failure(MailException("Письмо не найдено в локальной базе."))
        return mailResult(accountId) { account, password ->
            mailService.fetchHtmlMessage(
                connection = account.toConnection(),
                password = password,
                folderName = message.folder,
                uid = message.uid,
            )
        }
    }

    suspend fun getMessage(id: Long): MessageEntity? = messageDao.getById(id)

    suspend fun findMessageByMessageId(accountId: Long, messageId: String): MessageEntity? =
        messageDao.getByMessageId(accountId, messageId)

    fun observeCategoryCounts(accountId: Long, folder: String): Flow<List<CategoryCount>> =
        messageDao.observeCategoryCounts(accountId, folder)

    fun observeUnclassifiedCount(accountId: Long, folder: String): Flow<Int> =
        messageDao.observeUnclassifiedCount(accountId, folder)

    fun observeLocalClassifiedCount(accountId: Long, folder: String): Flow<Int> =
        messageDao.observeLocalClassifiedCount(accountId, folder)

    /**
     * Забирает последние письма папки. При первом синхронизировании — не больше limit,
     * дальше — только UID больше сохранённого курсора.
     */
    suspend fun syncFolder(
        accountId: Long,
        folderName: String = INBOX,
        limit: Int = SYNC_LIMIT,
        includeFolders: Boolean = true,
    ): SyncOutcome = syncMutex.withLock {
        val account = accountRepository.getAccount(accountId)
            ?: throw MailException("Почтовый ящик не найден. Добавьте его заново.")
        val password = accountRepository.password(accountId)
            ?: throw MailException("Пароль от ящика не найден в защищённом хранилище. Добавьте ящик заново.")
        try {
            val existingFolder = folderDao.getFolder(accountId, folderName)
            if (existingFolder == null) {
                settings.setOlderCursorUid(accountId, folderName, null)
            }
            val sinceUid = existingFolder?.lastSeenUid ?: 0L
            val knownValidity = existingFolder?.lastUidValidity
            val response = mailService.syncFolder(
                connection = account.toConnection(),
                password = password,
                folderName = folderName,
                sinceUid = sinceUid,
                knownUidValidity = knownValidity,
                limit = limit,
                includeFolders = includeFolders,
            )
            response.folderSeparator?.let { settings.setFolderSeparator(accountId, it) }
            val validityChanged = knownValidity != null && response.uidValidity != null &&
                knownValidity != response.uidValidity
            if (validityChanged) {
                messageDao.deleteForFolder(accountId, folderName)
                settings.setOlderCursorUid(accountId, folderName, null)
            }
            if (response.folders != null) {
                persistFolders(accountId, response.folders)
            }

            val created = persistIncomingMessages(accountId, folderName, response.messages)
            // Убираем локальные письма, которых уже нет в папке на сервере:
            // их могли удалить или переместить в другом клиенте/на другом устройстве.
            response.presentUids?.let { present ->
                for (row in messageDao.getUidRows(accountId, folderName)) {
                    if (row.uid !in present) {
                        messageDao.deleteStale(row.id, accountId, folderName)
                    }
                }
            }
            if (settings.olderCursorUid(accountId, folderName) == null) {
                val localMinUid = messageDao.getMinUid(accountId, folderName)
                if (localMinUid != null) {
                    settings.setOlderCursorUid(accountId, folderName, localMinUid)
                }
            }

            val now = System.currentTimeMillis()
            val effectiveSince = if (validityChanged) 0L else sinceUid
            val targetUid = when {
                response.maxUid != null -> maxOf(response.maxUid, effectiveSince)
                validityChanged -> 0L
                else -> existingFolder?.lastSeenUid ?: effectiveSince
            }
            val validity = response.uidValidity ?: knownValidity
            val currentFolder = folderDao.getFolder(accountId, folderName)
            if (currentFolder != null) {
                folderDao.updateCursor(
                    accountId = accountId,
                    name = folderName,
                    uid = targetUid,
                    validity = validity,
                    unread = response.unreadCount,
                    now = now,
                )
            } else {
                folderDao.upsert(
                    FolderEntity(
                        accountId = accountId,
                        name = folderName,
                        role = if (folderName.equals(INBOX, ignoreCase = true)) {
                            FolderRole.INBOX.key
                        } else {
                            FolderRole.CUSTOM.key
                        },
                        unreadCount = response.unreadCount,
                        lastSeenUid = targetUid,
                        lastUidValidity = validity,
                        updatedAt = now,
                    ),
                )
            }
            accountRepository.updateSyncState(accountId, null)
            SyncOutcome(
                accountId = accountId,
                folderName = folderName,
                newMessages = created,
                unreadCount = response.unreadCount,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val friendly = MailErrors.userMessage(e)
            try {
                accountRepository.updateSyncState(accountId, friendly)
            } catch (_: Exception) {
                // Ошибка записи состояния не должна скрывать исходную проблему синхронизации.
            }
            if (e is MailException) throw e
            throw MailException(friendly, e)
        }
    }

    /**
     * Догрузка страницы более старых писем. Не меняет lastSeenUid и не удаляет
     * локальные записи; новые письма/уведомления при этом не создаются.
     */
    suspend fun loadOlderMessages(
        accountId: Long,
        folderName: String,
        limit: Int = OLDER_PAGE_SIZE,
    ): Result<OlderLoadOutcome> = syncMutex.withLock {
        val oldestUid = settings.olderCursorUid(accountId, folderName)
            ?: messageDao.getMinUid(accountId, folderName)
            ?: return@withLock Result.success(OlderLoadOutcome(0, reachedStart = true))
        mailResult(accountId) { account, password ->
            val data = mailService.loadOlderMessages(
                connection = account.toConnection(),
                password = password,
                folderName = folderName,
                olderThanUid = oldestUid,
                limit = limit,
            )
            val loaded = persistIncomingMessages(accountId, folderName, data.messages).size
            if (data.messages.isNotEmpty()) {
                settings.setOlderCursorUid(accountId, folderName, data.messages.minOf { it.uid })
            }
            OlderLoadOutcome(loaded = loaded, reachedStart = data.reachedStart)
        }
    }

    /**
     * Ищет письма на сервере в указанной папке и сохраняет найденные локально.
     * Курсор синхронизации и счётчики непрочитанных не меняются.
     */
    suspend fun searchOnServer(
        accountId: Long,
        folderName: String,
        query: String,
        limit: Int = SEARCH_PAGE_SIZE,
    ): Result<ServerSearchOutcome> = syncMutex.withLock {
        mailResult(accountId) { account, password ->
            if (settings.olderCursorUid(accountId, folderName) == null) {
                messageDao.getMinUid(accountId, folderName)?.let {
                    settings.setOlderCursorUid(accountId, folderName, it)
                }
            }
            val data = mailService.searchMessages(
                connection = account.toConnection(),
                password = password,
                folderName = folderName,
                query = query,
                limit = limit,
            )
            val loaded = persistIncomingMessages(accountId, folderName, data.messages).size
            ServerSearchOutcome(totalMatches = data.totalMatches, loaded = loaded)
        }
    }

    private suspend fun persistFolders(accountId: Long, snapshots: List<FolderSnapshot>) {
        if (snapshots.isEmpty()) return
        val existing = folderDao.getFolders(accountId).associateBy { it.name }
        val now = System.currentTimeMillis()
        val rows = snapshots.map { snapshot ->
            val old = existing[snapshot.name]
            FolderEntity(
                accountId = accountId,
                name = snapshot.name,
                role = snapshot.role,
                unreadCount = snapshot.unreadCount,
                lastSeenUid = old?.lastSeenUid ?: 0L,
                lastUidValidity = old?.lastUidValidity,
                updatedAt = now,
            )
        }
        folderDao.upsertAll(rows)
        folderDao.deleteMissing(accountId, snapshots.map { it.name })
    }

    suspend fun markSeen(accountId: Long, messageId: Long): Result<Unit> {
        val message = messageDao.getById(messageId) ?: return Result.success(Unit)
        if (message.isSeen) return Result.success(Unit)
        return mailResult(accountId) { account, password ->
            mailService.setFlag(
                connection = account.toConnection(),
                password = password,
                folderName = message.folder,
                uid = message.uid,
                flag = Flags.Flag.SEEN,
                value = true,
            )
            messageDao.updateFlags(message.id, seen = true, flagged = message.isFlagged)
            folderDao.decrementUnread(accountId, message.folder)
        }
    }

    suspend fun toggleFlag(accountId: Long, messageId: Long): Result<Unit> {
        val message = messageDao.getById(messageId)
            ?: return Result.failure(MailException("Письмо не найдено."))
        val newValue = !message.isFlagged
        return mailResult(accountId) { account, password ->
            mailService.setFlag(
                connection = account.toConnection(),
                password = password,
                folderName = message.folder,
                uid = message.uid,
                flag = Flags.Flag.FLAGGED,
                value = newValue,
            )
            messageDao.updateFlags(message.id, seen = message.isSeen, flagged = newValue)
        }
    }

    suspend fun ensureFolder(accountId: Long, folderName: String): Result<Unit> {
        if (folderDao.getFolder(accountId, folderName) != null) return Result.success(Unit)
        return mailResult(accountId) { account, password ->
            mailService.ensureFolder(account.toConnection(), password, folderName)
            folderDao.upsert(
                FolderEntity(
                    accountId = accountId,
                    name = folderName,
                    role = FolderRole.CUSTOM.key,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    /**
     * Создаёт группу INBOX/MailMind и нужные дочерние папки на сервере.
     * Возвращает map: ключ категории → полное серверное имя папки.
     */
    suspend fun ensureMailMindFolders(
        accountId: Long,
        childNames: Map<String, String>,
    ): Result<Map<String, String>> {
        if (childNames.isEmpty()) return Result.success(emptyMap())
        return syncMutex.withLock {
            mailResult(accountId) { account, password ->
                val data = mailService.ensureMailMindFolders(
                    connection = account.toConnection(),
                    password = password,
                    childNames = childNames,
                )
                settings.setFolderSeparator(accountId, data.separator)
                ensureLocalFolder(accountId, data.parent)
                data.children.values.forEach { ensureLocalFolder(accountId, it) }
                data.children
            }
        }
    }

    suspend fun moveMessage(accountId: Long, messageId: Long, targetFolder: String): Result<Unit> {
        val message = messageDao.getById(messageId)
            ?: return Result.failure(MailException("Письмо не найдено."))
        if (message.folder == targetFolder) return Result.success(Unit)
        return mailResult(accountId) { account, password ->
            if (folderDao.getFolder(accountId, targetFolder) == null) {
                mailService.ensureFolder(account.toConnection(), password, targetFolder)
                folderDao.upsert(
                    FolderEntity(
                        accountId = accountId,
                        name = targetFolder,
                        role = FolderRole.CUSTOM.key,
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
            }
            val newUid = mailService.moveMessage(
                connection = account.toConnection(),
                password = password,
                sourceFolder = message.folder,
                uid = message.uid,
                targetFolder = targetFolder,
            )
            if (newUid != null) {
                messageDao.updateFolderAndUid(message.id, targetFolder, newUid)
            } else {
                // Сервер переместил письмо, но не сообщил новый UID. Убираем локальную
                // копию: при следующей синхронизации целевой папки она появится снова.
                messageDao.deleteById(message.id)
            }
        }
    }

    /**
     * Пакетный перенос: все письма одной исходной папки в целевую за одно
     * IMAP-подключение. При кратковременном обрыве делается одна повторная попытка.
     */
    suspend fun moveMessages(
        accountId: Long,
        messageIds: List<Long>,
        targetFolder: String,
    ): Result<BatchMoveOutcome> {
        return try {
            val messages = messageDao.getByIds(messageIds.distinct())
                .filter { it.folder != targetFolder }
            if (messages.isEmpty()) {
                return Result.success(BatchMoveOutcome(0, 0))
            }
            val account = accountRepository.getAccount(accountId)
                ?: throw MailException("Почтовый ящик не найден. Добавьте его заново.")
            val password = accountRepository.password(accountId)
                ?: throw MailException(
                    "Пароль от ящика не найден в защищённом хранилище. Добавьте ящик заново.",
                )
            var moved = 0
            var missing = 0
            for ((sourceFolder, group) in messages.groupBy { it.folder }) {
                val batch = moveBatchWithRetry(
                    account = account,
                    password = password,
                    sourceFolder = sourceFolder,
                    targetFolder = targetFolder,
                    uids = group.map { it.uid },
                )
                for (message in group) {
                    val sourceUid = message.uid
                    if (batch.movedUids.containsKey(sourceUid)) {
                        val newUid = batch.movedUids[sourceUid]
                        if (newUid != null && newUid > 0) {
                            messageDao.updateFolderAndUid(message.id, targetFolder, newUid)
                        } else {
                            // Сервер не сообщил UID. Убираем устаревшую запись; письмо
                            // появится при следующей синхронизации целевой папки.
                            messageDao.deleteById(message.id)
                        }
                        moved += 1
                    } else if (sourceUid in batch.missingUids) {
                        // Письмо уже нет в источнике (например, предыдущая попытка
                        // успела его перенести, но соединение оборвалось).
                        messageDao.deleteById(message.id)
                        missing += 1
                    }
                }
                ensureLocalFolder(accountId, targetFolder)
            }
            Result.success(BatchMoveOutcome(moved, missing))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val friendly = MailErrors.userMessage(e)
            Result.failure(if (e is MailException) e else MailException(friendly, e))
        }
    }

    private suspend fun moveBatchWithRetry(
        account: AccountEntity,
        password: String,
        sourceFolder: String,
        targetFolder: String,
        uids: List<Long>,
    ): BatchMoveData {
        var attempt = 0
        while (true) {
            attempt += 1
            try {
                return mailService.moveMessages(
                    connection = account.toConnection(),
                    password = password,
                    sourceFolder = sourceFolder,
                    targetFolder = targetFolder,
                    uids = uids,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempt >= 2 || !MailErrors.isTransientConnectionError(e)) throw e
                delay(RETRY_DELAY_MS)
            }
        }
    }

    private suspend fun ensureLocalFolder(accountId: Long, folderName: String) {
        if (folderDao.getFolder(accountId, folderName) != null) return
        folderDao.upsert(
            FolderEntity(
                accountId = accountId,
                name = folderName,
                role = if (folderName.equals(INBOX, ignoreCase = true)) {
                    FolderRole.INBOX.key
                } else {
                    FolderRole.CUSTOM.key
                },
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    /**
     * Пакетно меняет флаг «прочитано» у выбранных писем и обновляет локальные
     * флаги и счётчик непрочитанных только для реально изменённых сообщений.
     */
    suspend fun setMessagesSeen(
        accountId: Long,
        messageIds: List<Long>,
        seen: Boolean,
    ): Result<Int> {
        val messages = messageDao.getByIds(messageIds.distinct()).filter { it.accountId == accountId }
        if (messages.isEmpty()) return Result.success(0)
        return mailResult(accountId) { account, password ->
            var updated = 0
            for ((folderName, group) in messages.groupBy { it.folder }) {
                val updatedUids = mailService.setFlags(
                    connection = account.toConnection(),
                    password = password,
                    folderName = folderName,
                    uids = group.map { it.uid },
                    flag = Flags.Flag.SEEN,
                    value = seen,
                )
                val changed = group.filter { it.uid in updatedUids && it.isSeen != seen }
                if (changed.isNotEmpty()) {
                    messageDao.updateSeen(changed.map { it.id }, seen)
                    folderDao.adjustUnread(
                        accountId = accountId,
                        folder = folderName,
                        delta = if (seen) -changed.size else changed.size,
                    )
                    updated += changed.size
                }
            }
            updated
        }
    }

    /**
     * Безвозвратно удаляет выбранные письма из «Корзины» и их локальные записи.
     */
    suspend fun deleteMessagesPermanently(
        accountId: Long,
        messageIds: List<Long>,
    ): Result<Int> {
        val messages = messageDao.getByIds(messageIds.distinct()).filter { it.accountId == accountId }
        if (messages.isEmpty()) return Result.success(0)
        val folders = messages.map { it.folder }.distinct()
        if (folders.size != 1) {
            return Result.failure(MailException("Выбранные письма находятся в разных папках."))
        }
        val folderName = folders.single()
        val folder = folderDao.getFolder(accountId, folderName)
        if (folder?.roleEnum != FolderRole.TRASH) {
            return Result.failure(
                MailException("Безвозвратно удалять можно только письма из «Корзины»."),
            )
        }
        return mailResult(accountId) { account, password ->
            mailService.deleteMessages(
                connection = account.toConnection(),
                password = password,
                folderName = folderName,
                uids = messages.map { it.uid },
            )
            messageDao.deleteByIds(messages.map { it.id })
            val unreadDeleted = messages.count { !it.isSeen }
            if (unreadDeleted > 0) {
                folderDao.adjustUnread(accountId, folderName, -unreadDeleted)
            }
            messages.size
        }
    }

    suspend fun deleteMessage(accountId: Long, messageId: Long): Result<Unit> {
        val message = messageDao.getById(messageId)
            ?: return Result.failure(MailException("Письмо не найдено."))
        val trash = folderDao.getByRole(accountId, FolderRole.TRASH.key)
            ?: return Result.failure(
                MailException("На сервере не найдена папка «Корзина». Удаление отменено."),
            )
        if (message.folder != trash.name) {
            return moveMessage(accountId, messageId, trash.name)
        }
        return mailResult(accountId) { account, password ->
            mailService.deleteMessage(
                connection = account.toConnection(),
                password = password,
                folderName = message.folder,
                uid = message.uid,
            )
            messageDao.deleteById(message.id)
        }
    }

    suspend fun sendMessage(
        accountId: Long,
        to: String,
        subject: String,
        body: String,
        inReplyTo: String?,
        cc: String = "",
        bcc: String = "",
    ): Result<Unit> = mailResult(accountId) { account, password ->
        val messageId = mailService.sendMessage(
            connection = account.toConnection(),
            password = password,
            to = to,
            cc = cc,
            bcc = bcc,
            subject = subject,
            body = body,
            inReplyTo = inReplyTo,
        )
        if (settings.saveSentCopy() && account.providerEnum != MailProvider.GMAIL) {
            val sent = folderDao.getByRole(accountId, FolderRole.SENT.key)
            if (sent != null) {
                runCatching {
                    mailService.appendSentCopy(
                        connection = account.toConnection(),
                        password = password,
                        folderName = sent.name,
                        to = to,
                        cc = cc,
                        subject = subject,
                        body = body,
                        inReplyTo = inReplyTo,
                        messageId = messageId,
                    )
                }
            }
        }
    }

    /**
     * Сохраняет черновик на сервере в папке «Черновики» и синхронизирует
     * локальную запись. Старая версия на сервере заменяется новой.
     */
    suspend fun saveDraft(
        accountId: Long,
        existingDraftId: Long?,
        messageId: String,
        to: String,
        subject: String,
        body: String,
        inReplyTo: String?,
        cc: String = "",
    ): Result<DraftSaveResult> = mailResult(accountId) { account, password ->
        val existingRow = existingDraftId
            ?.let { messageDao.getById(it) }
            ?.takeIf { it.accountId == accountId }
        val folder = existingRow
            ?.let { folderDao.getFolder(accountId, it.folder) }
            ?.takeIf { it.roleEnum == FolderRole.DRAFTS }
            ?: folderDao.getByRole(accountId, FolderRole.DRAFTS.key)
            ?: throw MailException(
                "В ящике не найдена папка «Черновики». Обновите список папок и повторите.",
            )
        val existing = existingRow?.takeIf { it.folder == folder.name }
        val saved = mailService.saveDraft(
            connection = account.toConnection(),
            password = password,
            folderName = folder.name,
            oldUid = existing?.uid,
            messageId = messageId,
            to = to,
            cc = cc,
            subject = subject,
            body = body,
            inReplyTo = inReplyTo,
        )
        val now = System.currentTimeMillis()
        val cleanSubject = subject.trim()
        val cleanTo = to.trim()
        val snippet = TextProcessing.makeSnippet(body, cleanSubject)
        val base = existing ?: MessageEntity(
            accountId = accountId,
            folder = folder.name,
            uid = saved.uid,
            messageId = messageId,
        )
        val updated = base.copy(
            folder = folder.name,
            uid = saved.uid,
            messageId = messageId,
            threadKey = inReplyTo?.takeIf { it.isNotBlank() } ?: messageId,
            fromName = account.displayName,
            fromAddress = account.email,
            to = cleanTo,
            cc = cc.trim(),
            subject = cleanSubject,
            snippet = snippet,
            bodyText = body,
            searchText = TextProcessing.makeSearchText(
                account.displayName,
                account.email,
                cleanSubject,
                snippet,
                body,
            ),
            receivedAt = now,
            size = body.toByteArray(Charsets.UTF_8).size.toLong(),
            isSeen = true,
            isFlagged = false,
            hasAttachments = false,
            attachments = "",
            category = null,
            importance = 0,
            needsReply = false,
            summary = null,
            reason = null,
            confidence = null,
            classifiedAt = null,
            classificationSource = null,
        )
        val id = if (existing == null) {
            messageDao.insert(updated)
        } else {
            messageDao.update(updated)
            existing.id
        }
        DraftSaveResult(id = id, uid = saved.uid, folder = folder.name)
    }

    /** Удаляет черновик с сервера и из локальной базы. */
    suspend fun deleteDraft(accountId: Long, messageId: Long): Result<Unit> {
        val message = messageDao.getById(messageId) ?: return Result.success(Unit)
        if (message.accountId != accountId) {
            return Result.failure(MailException("Черновик не найден."))
        }
        val isDraft = folderDao.getFolder(accountId, message.folder)?.roleEnum == FolderRole.DRAFTS
        if (!isDraft) {
            return Result.failure(MailException("Это письмо не является черновиком."))
        }
        return mailResult(accountId) { account, password ->
            mailService.deleteDraft(
                connection = account.toConnection(),
                password = password,
                folderName = message.folder,
                uid = message.uid,
            )
            messageDao.deleteById(message.id)
        }
    }

    /**
     * Полностью очищает серверную «Корзину» или «Спам» одним подключением.
     * Удаляются все письма папки на сервере, включая ещё не загруженные на устройство.
     */
    suspend fun emptyFolder(accountId: Long, folderName: String): Result<Int> {
        val folder = folderDao.getFolder(accountId, folderName)
            ?: return Result.failure(MailException("Папка не найдена в локальном списке."))
        if (folder.roleEnum != FolderRole.TRASH && folder.roleEnum != FolderRole.SPAM) {
            return Result.failure(MailException("Очищать можно только «Корзину» и «Спам»."))
        }
        return syncMutex.withLock {
            mailResult(accountId) { account, password ->
                val deleted = mailService.deleteAllMessages(
                    connection = account.toConnection(),
                    password = password,
                    folderName = folder.name,
                )
                messageDao.deleteForFolder(accountId, folder.name)
                settings.setOlderCursorUid(accountId, folder.name, null)
                folderDao.updateCursor(
                    accountId = accountId,
                    name = folder.name,
                    uid = folder.lastSeenUid,
                    validity = folder.lastUidValidity,
                    unread = 0,
                    now = System.currentTimeMillis(),
                )
                deleted
            }
        }
    }

    private suspend fun <T> mailResult(
        accountId: Long,
        block: suspend (AccountEntity, String) -> T,
    ): Result<T> {
        return try {
            val account = accountRepository.getAccount(accountId)
                ?: throw MailException("Почтовый ящик не найден. Добавьте его заново.")
            val password = accountRepository.password(accountId)
                ?: throw MailException("Пароль от ящика не найден в защищённом хранилище. Добавьте ящик заново.")
            Result.success(block(account, password))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val friendly = MailErrors.userMessage(e)
            Result.failure(if (e is MailException) e else MailException(friendly, e))
        }
    }

    /**
     * Вставляет новые письма и обновляет серверные поля уже известных.
     * Возвращает список только что созданных записей.
     */
    private suspend fun persistIncomingMessages(
        accountId: Long,
        folderName: String,
        incomingMessages: List<IncomingMessage>,
    ): List<MessageEntity> {
        val created = mutableListOf<MessageEntity>()
        for (incoming in incomingMessages) {
            val existing = messageDao.getByKey(accountId, folderName, incoming.uid)
            if (existing != null) {
                val updated = existing.mergeServerData(incoming)
                if (updated != existing) messageDao.update(updated)
            } else {
                val entity = applyCachedClassification(incoming.toEntity(accountId, folderName))
                val id = messageDao.insert(entity)
                created += entity.copy(id = id)
            }
        }
        return created
    }

    private fun IncomingMessage.toEntity(accountId: Long, folder: String): MessageEntity = MessageEntity(
        accountId = accountId,
        folder = folder,
        uid = uid,
        messageId = messageId,
        threadKey = threadKey,
        fromName = fromName,
        fromAddress = fromAddress,
        to = to,
        cc = cc,
        subject = subject,
        snippet = snippet,
        bodyText = bodyText,
        searchText = TextProcessing.makeSearchText(
            fromName,
            fromAddress,
            subject,
            snippet,
            bodyText,
        ),
        receivedAt = receivedAt,
        size = size,
        isSeen = isSeen,
        isFlagged = isFlagged,
        hasAttachments = hasAttachments,
        attachments = attachments,
    )

    /**
     * Если это письмо уже размечалось в этом ящике (например, его перенесли
     * в другую папку и обратно), возвращает разметку по стабильному Message-ID.
     */
    private suspend fun applyCachedClassification(base: MessageEntity): MessageEntity {
        val stableId = MessageIds.stable(base.messageId) ?: return base
        val cached = classificationCacheDao.get(base.accountId, stableId)
        if (cached != null) {
            return base.copy(
                category = cached.category,
                importance = cached.importance,
                needsReply = cached.needsReply,
                summary = cached.summary,
                reason = cached.reason,
                confidence = cached.confidence,
                classifiedAt = cached.classifiedAt,
                classificationSource = cached.classificationSource,
            )
        }
        // Запасной путь для строк, которых почему-то нет в кэше.
        val previous = messageDao.getClassifiedByMessageId(base.accountId, stableId) ?: return base
        val category = previous.category ?: return base
        val source = previous.classificationSource ?: return base
        val summary = previous.summary.orEmpty()
        val reason = previous.reason.orEmpty()
        val confidence = previous.confidence ?: 0.0
        val classifiedAt = previous.classifiedAt ?: 0L
        classificationCacheDao.upsert(
            ClassificationCacheEntity(
                accountId = base.accountId,
                messageId = stableId,
                category = category,
                importance = previous.importance,
                needsReply = previous.needsReply,
                summary = summary,
                reason = reason,
                confidence = confidence,
                classifiedAt = classifiedAt,
                classificationSource = source,
            ),
        )
        return base.copy(
            category = category,
            importance = previous.importance,
            needsReply = previous.needsReply,
            summary = summary,
            reason = reason,
            confidence = confidence,
            classifiedAt = classifiedAt,
            classificationSource = source,
        )
    }

    /** Обновляет серверные поля, сохраняя результат ИИ-классификации. */
    private fun MessageEntity.mergeServerData(incoming: IncomingMessage): MessageEntity = copy(
        messageId = incoming.messageId,
        threadKey = incoming.threadKey,
        fromName = incoming.fromName,
        fromAddress = incoming.fromAddress,
        to = incoming.to,
        cc = incoming.cc,
        subject = incoming.subject,
        snippet = incoming.snippet,
        bodyText = incoming.bodyText,
        searchText = TextProcessing.makeSearchText(
            incoming.fromName,
            incoming.fromAddress,
            incoming.subject,
            incoming.snippet,
            incoming.bodyText,
        ),
        receivedAt = incoming.receivedAt,
        size = incoming.size,
        isSeen = incoming.isSeen,
        isFlagged = incoming.isFlagged,
        hasAttachments = incoming.hasAttachments,
        attachments = incoming.attachments,
    )

    companion object {
        const val INBOX = "INBOX"
        const val SYNC_LIMIT = 40
        const val OLDER_PAGE_SIZE = 40
        const val SEARCH_PAGE_SIZE = 40
        private const val RETRY_DELAY_MS = 1_500L
    }
}
