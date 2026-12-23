package ru.mailmind.app.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.mailmind.app.data.AccountEntity
import ru.mailmind.app.data.CategoryCount
import ru.mailmind.app.data.FolderDao
import ru.mailmind.app.data.FolderEntity
import ru.mailmind.app.data.MessageDao
import ru.mailmind.app.data.MessageEntity
import ru.mailmind.app.mail.FolderSnapshot
import ru.mailmind.app.mail.IncomingMessage
import ru.mailmind.app.mail.MailErrors
import ru.mailmind.app.mail.MailException
import ru.mailmind.app.mail.MailService
import ru.mailmind.app.mail.TextProcessing
import ru.mailmind.app.model.FolderRole
import javax.mail.Flags

data class SyncOutcome(
    val accountId: Long,
    val folderName: String,
    val newMessages: List<MessageEntity>,
    val unreadCount: Int,
)

class MailRepository(
    private val folderDao: FolderDao,
    private val messageDao: MessageDao,
    private val accountRepository: AccountRepository,
    private val mailService: MailService,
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
            val validityChanged = knownValidity != null && response.uidValidity != null &&
                knownValidity != response.uidValidity
            if (validityChanged) {
                messageDao.deleteForFolder(accountId, folderName)
            }
            if (response.folders != null) {
                persistFolders(accountId, response.folders)
            }

            val created = mutableListOf<MessageEntity>()
            for (incoming in response.messages) {
                val existing = messageDao.getByKey(accountId, folderName, incoming.uid)
                if (existing != null) {
                    val updated = existing.mergeServerData(incoming)
                    if (updated != existing) messageDao.update(updated)
                } else {
                    val entity = incoming.toEntity(accountId, folderName)
                    val id = messageDao.insert(entity)
                    created += entity.copy(id = id)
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
    ): Result<Unit> = mailResult(accountId) { account, password ->
        mailService.sendMessage(
            connection = account.toConnection(),
            password = password,
            to = to,
            subject = subject,
            body = body,
            inReplyTo = inReplyTo,
        )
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
    }
}
