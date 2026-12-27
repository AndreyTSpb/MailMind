package ru.mailmind.app.mail

import com.sun.mail.iap.ProtocolException
import com.sun.mail.iap.Response
import com.sun.mail.imap.IMAPFolder
import com.sun.mail.imap.IMAPMessage
import com.sun.mail.imap.protocol.IMAPResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.mailmind.app.model.AccountConnection
import ru.mailmind.app.model.ConnectionSecurity
import ru.mailmind.app.model.FolderRole
import ru.mailmind.app.model.FolderSortTargets
import java.io.UnsupportedEncodingException
import java.util.Date
import java.util.Properties
import javax.mail.Address
import javax.mail.Flags
import javax.mail.Folder
import javax.mail.Message
import javax.mail.Session
import javax.mail.Store
import javax.mail.Transport
import javax.mail.UIDFolder
import javax.mail.event.MessageCountAdapter
import javax.mail.event.MessageCountEvent
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeUtility
import javax.mail.search.BodyTerm
import javax.mail.search.FromStringTerm
import javax.mail.search.HeaderTerm
import javax.mail.search.OrTerm
import javax.mail.search.SearchTerm
import javax.mail.search.SubjectTerm

data class FolderSnapshot(
    val name: String,
    val role: String,
    val unreadCount: Int,
)

data class IncomingMessage(
    val uid: Long,
    val messageId: String,
    val threadKey: String,
    val fromName: String,
    val fromAddress: String,
    val to: String,
    val cc: String,
    val subject: String,
    val bodyText: String,
    val snippet: String,
    val receivedAt: Long,
    val isSeen: Boolean,
    val isFlagged: Boolean,
    val hasAttachments: Boolean,
    val attachments: String,
    val size: Long,
)

data class SyncFolderData(
    val folders: List<FolderSnapshot>?,
    val messages: List<IncomingMessage>,
    val maxUid: Long?,
    val uidValidity: Long?,
    val unreadCount: Int,
    /** Все UID, реально присутствующие в папке на сервере (null — список получить не удалось). */
    val presentUids: Set<Long>? = null,
    /** Разделитель иерархии папок, который сообщил сервер. */
    val folderSeparator: String? = null,
)

data class OlderMessagesData(
    val messages: List<IncomingMessage>,
    /** true, если более старых UID в папке больше не осталось. */
    val reachedStart: Boolean,
)

data class ServerSearchData(
    val messages: List<IncomingMessage>,
    /** Сколько писем всего нашёл сервер (загружается только последняя страница). */
    val totalMatches: Int,
)

data class BatchMoveData(
    /** UID в исходной папке → UID в целевой (null, если сервер не сообщил новый UID). */
    val movedUids: Map<Long, Long?>,
    /** UID, которых уже нет в исходной папке. */
    val missingUids: Set<Long>,
)

data class DraftSaveData(
    val uid: Long,
    val uidValidity: Long?,
)

data class MailMindFoldersData(
    val parent: String,
    val children: Map<String, String>,
    val separator: String,
)

class IdleUnsupportedException : MailException(
    "Сервер не поддерживает IMAP IDLE. Почта продолжит проверяться по расписанию.",
)

/**
 * Ручка для остановки блокирующего IMAP IDLE из другого потока/корутины.
 * Закрытие сокета заставляет IMAPFolder.idle() немедленно завершиться.
 */
class ImapIdleHandle {
    @Volatile private var store: Store? = null
    @Volatile private var folder: IMAPFolder? = null

    @Volatile
    var closed: Boolean = false
        private set

    internal fun attachStore(value: Store) {
        store = value
        if (closed) runCatching { value.close() }
    }

    internal fun attachFolder(value: IMAPFolder) {
        folder = value
        if (closed) runCatching { value.forceClose() }
    }

    fun close() {
        if (closed) return
        closed = true
        runCatching { folder?.forceClose() }
        runCatching { store?.close() }
    }
}

/**
 * Тонкая обёртка над JavaMail. Каждая операция открывает своё соединение —
 * так проще пережить обрывы Mail.ru и Яндекса.
 */
class MailService(
    // Только для интеграционных тестов: например, доверие тестовому сертификату GreenMail.
    private val extraProperties: Map<String, String> = emptyMap(),
) {
    private val bodyExtractor = MimeBodyExtractor()

    suspend fun testConnection(connection: AccountConnection, password: String) =
        withContext(Dispatchers.IO) {
            try {
                withImap(connection, password) { store ->
                    val inbox = store.getFolder("INBOX")
                    if (!inbox.exists()) throw MailException("В ящике не найдена папка «Входящие».")
                }
                withSmtp(connection, password) { transport ->
                    // Успешный connect уже проверил адрес, порт, TLS и пароль приложения.
                    transport.close()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: MailException) {
                throw e
            } catch (e: Exception) {
                throw MailException(MailErrors.userMessage(e), e)
            }
        }

    suspend fun syncFolder(
        connection: AccountConnection,
        password: String,
        folderName: String,
        sinceUid: Long,
        knownUidValidity: Long?,
        limit: Int,
        includeFolders: Boolean,
    ): SyncFolderData = withContext(Dispatchers.IO) {
        try {
            withImap(connection, password) { store ->
                val folderSeparator = folderSeparator(store)
                val folders = if (includeFolders) {
                    runCatching { loadFolderSnapshots(store) }.getOrNull()
                } else {
                    null
                }

                val folder = store.getFolder(folderName)
                if (!folder.exists()) {
                    throw MailException("Папка «$folderName» не найдена на сервере.")
                }
                val uidFolder = folder as? UIDFolder
                if (limit > 0 && uidFolder == null) {
                    throw MailException("Сервер не поддерживает UID-адресацию писем.")
                }

                folder.open(Folder.READ_ONLY)
                try {
                    val validity = uidFolder?.let { runCatching { it.getUIDValidity() }.getOrNull() }
                    val since = if (
                        knownUidValidity != null && validity != null && knownUidValidity != validity
                    ) {
                        0L
                    } else {
                        sinceUid
                    }
                    val unread = runCatching { folder.unreadMessageCount }.getOrDefault(0)
                    val messages = if (limit > 0) {
                        fetchMessages(folder, uidFolder!!, folderName, since, limit)
                                .sortedBy { it.uid }
                    } else {
                        emptyList()
                    }
                    // Берём снимок UID после чтения новых писем: иначе письмо,
                    // пришедшее между снимком и загрузкой, казалось бы исчезнувшим.
                    val presentUids = uidFolder?.let { loadPresentUids(folder, it) }
                    val maxUid = messages.maxOfOrNull { it.uid }
                    val foldersWithUnread = folders?.map { snapshot ->
                        if (snapshot.name == folderName) snapshot.copy(unreadCount = unread) else snapshot
                    }
                    SyncFolderData(
                        folders = foldersWithUnread,
                        messages = messages,
                        maxUid = maxUid,
                        uidValidity = validity,
                        unreadCount = unread,
                        presentUids = presentUids,
                        folderSeparator = folderSeparator,
                    )
                } finally {
                    runCatching { folder.close(false) }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: MailException) {
            throw e
        } catch (e: Exception) {
            throw MailException(MailErrors.userMessage(e), e)
        }
    }

    /**
     * Держит папку INBOX в режиме IMAP IDLE. Блокируется до закрытия [handle]
     * или обрыва соединения. [onEvent] вызывается из потока IDLE и должен быть
     * неблокирующим — достаточно отправить сигнал в Channel.
     */
    suspend fun idleInbox(
        connection: AccountConnection,
        password: String,
        handle: ImapIdleHandle,
        onReady: () -> Unit = {},
        onEvent: () -> Unit,
    ): Unit = withContext(Dispatchers.IO) {
        var store: Store? = null
        var folder: IMAPFolder? = null
        try {
            val session = imapSession(connection)
            val createdStore = session.getStore("imap")
            store = createdStore
            handle.attachStore(createdStore)
            createdStore.connect(connection.imapHost, connection.imapPort, connection.email, password)
            if (handle.closed) return@withContext
            val inbox = createdStore.getFolder("INBOX")
            if (inbox !is IMAPFolder) throw IdleUnsupportedException()
            if (!inbox.exists()) throw MailException("В ящике не найдена папка «Входящие».")
            folder = inbox
            handle.attachFolder(inbox)
            inbox.open(Folder.READ_ONLY)
            inbox.addMessageCountListener(object : MessageCountAdapter() {
                override fun messagesAdded(e: MessageCountEvent) {
                    if (!handle.closed) onEvent()
                }

                override fun messagesRemoved(e: MessageCountEvent) {
                    // Письмо удалили или перенесли в другом клиенте — синхронизируем
                    // папку, чтобы локальный список тоже избавился от устаревшей строки.
                    if (!handle.closed) onEvent()
                }
            })
            onReady()
            var instantReturns = 0
            while (!handle.closed) {
                val started = System.nanoTime()
                inbox.idle()
                if (handle.closed) break
                val elapsedMs = (System.nanoTime() - started) / 1_000_000L
                if (elapsedMs < 500L) {
                    instantReturns += 1
                    if (instantReturns >= 5) throw IdleUnsupportedException()
                } else {
                    instantReturns = 0
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IdleUnsupportedException) {
            if (!handle.closed) throw e
        } catch (e: MailException) {
            if (!handle.closed) throw e
        } catch (e: Exception) {
            if (!handle.closed) throw MailException(MailErrors.userMessage(e), e)
        } finally {
            handle.close()
            runCatching { folder?.close(false) }
            runCatching { store?.close() }
        }
    }

    /**
     * Загружает следующую страницу более старых писем папки: UID меньше
     * [olderThanUid], от новых к старым. Курсор новых писем не меняется.
     */
    suspend fun loadOlderMessages(
        connection: AccountConnection,
        password: String,
        folderName: String,
        olderThanUid: Long,
        limit: Int,
    ): OlderMessagesData = ioOperation {
        withImap(connection, password) { store ->
            val folder = store.getFolder(folderName)
            if (!folder.exists()) throw MailException("Папка «$folderName» не найдена на сервере.")
            val uidFolder = folder as? UIDFolder
                ?: throw MailException("Сервер не поддерживает UID-адресацию писем.")
            if (limit <= 0) return@withImap OlderMessagesData(emptyList(), reachedStart = false)
            folder.open(Folder.READ_ONLY)
            try {
                val present = loadPresentUids(folder, uidFolder)
                    ?: throw MailException(
                        "Не удалось получить список писем папки «$folderName». Попробуйте ещё раз.",
                    )
                val older = present.asSequence()
                    .filter { it > 0 && it < olderThanUid }
                    .sortedDescending()
                    .toList()
                if (older.isEmpty()) {
                    return@withImap OlderMessagesData(emptyList(), reachedStart = true)
                }
                val page = older.take(limit)
                val fetched = uidFolder.getMessagesByUID(page.toLongArray())
                val byUid = HashMap<Long, Message>()
                fetched.forEachIndexed { index, message ->
                    if (message != null) byUid[page[index]] = message
                }
                val parsed = page.mapNotNull { uid ->
                    byUid[uid]?.let { parseMessage(it, uid, folderName) }
                }
                OlderMessagesData(parsed, reachedStart = older.size <= page.size)
            } finally {
                runCatching { folder.close(false) }
            }
        }
    }

    /**
     * Ищет на сервере в одной папке по отправителю, получателю, теме или телу.
     * Возвращает не более [limit] самых новых найденных писем.
     */
    suspend fun searchMessages(
        connection: AccountConnection,
        password: String,
        folderName: String,
        query: String,
        limit: Int,
    ): ServerSearchData = ioOperation {
        val text = query.trim()
        if (text.isEmpty()) return@ioOperation ServerSearchData(emptyList(), 0)
        withImap(connection, password) { store ->
            val folder = store.getFolder(folderName)
            if (!folder.exists()) throw MailException("Папка «$folderName» не найдена на сервере.")
            val uidFolder = folder as? UIDFolder
                ?: throw MailException("Сервер не поддерживает UID-адресацию писем.")
            folder.open(Folder.READ_ONLY)
            try {
                val terms: Array<SearchTerm> = arrayOf(
                    FromStringTerm(text),
                    SubjectTerm(text),
                    BodyTerm(text),
                )
                val matches = folder.search(OrTerm(terms)).orEmpty()
                val page = matches
                    .sortedByDescending { it.messageNumber }
                    .take(limit.coerceAtLeast(1))
                val parsed = page.mapNotNull { message ->
                    val uid = runCatching { uidFolder.getUID(message) }
                        .getOrNull()
                        ?.takeIf { it > 0 }
                        ?: return@mapNotNull null
                    parseMessage(message, uid, folderName)
                }
                ServerSearchData(parsed, totalMatches = matches.size)
            } finally {
                runCatching { folder.close(false) }
            }
        }
    }

    /** Скачивает содержимое вложения по индексу из списка имён, сохранённых при разборе письма. */
    suspend fun downloadAttachment(
        connection: AccountConnection,
        password: String,
        folderName: String,
        uid: Long,
        index: Int,
    ): MimeBodyExtractor.AttachmentContent = ioOperation {
        withImap(connection, password) { store ->
            val folder = store.getFolder(folderName)
            if (!folder.exists()) throw MailException("Папка «$folderName» не найдена на сервере.")
            val uidFolder = folder as? UIDFolder
                ?: throw MailException("Сервер не поддерживает UID-адресацию писем.")
            folder.open(Folder.READ_ONLY)
            try {
                val message = uidFolder.getMessageByUID(uid)
                    ?: throw MailException("Письмо не найдено на сервере. Возможно, оно уже перемещено или удалено.")
                bodyExtractor.readAttachment(message, index, MAX_ATTACHMENT_SIZE)
                    ?: throw MailException("Вложение не найдено в письме.")
            } finally {
                runCatching { folder.close(false) }
            }
        }
    }

    /** Загружает исходное HTML-тело письма с сервера; null — HTML-части нет. */
    suspend fun fetchHtmlMessage(
        connection: AccountConnection,
        password: String,
        folderName: String,
        uid: Long,
    ): String? = ioOperation {
        withImap(connection, password) { store ->
            val folder = store.getFolder(folderName)
            if (!folder.exists()) throw MailException("Папка «$folderName» не найдена на сервере.")
            val uidFolder = folder as? UIDFolder
                ?: throw MailException("Сервер не поддерживает UID-адресацию писем.")
            folder.open(Folder.READ_ONLY)
            try {
                val message = uidFolder.getMessageByUID(uid)
                    ?: throw MailException("Письмо не найдено на сервере. Возможно, оно уже перемещено или удалено.")
                bodyExtractor.extractHtmlDocument(message)
            } finally {
                runCatching { folder.close(false) }
            }
        }
    }

    private companion object {
        const val MAX_ATTACHMENT_SIZE = 25 * 1024 * 1024
    }

    private fun fetchMessages(
        folder: Folder,
        uidFolder: UIDFolder,
        folderName: String,
        sinceUid: Long,
        limit: Int,
    ): List<IncomingMessage> {
        val pairs = mutableListOf<Pair<Long, Message>>()
        if (sinceUid > 0) {
            val fetched = uidFolder.getMessagesByUID(sinceUid + 1, UIDFolder.LASTUID).orEmpty()
            for (message in fetched) {
                val uid = runCatching { uidFolder.getUID(message) }.getOrDefault(-1L)
                if (uid > sinceUid) pairs += uid to message
            }
        } else {
            val count = folder.messageCount
            if (count > 0) {
                val start = maxOf(1, count - limit + 1)
                folder.getMessages(start, count).forEach { message ->
                    val uid = runCatching { uidFolder.getUID(message) }.getOrDefault(-1L)
                    if (uid > 0) pairs += uid to message
                }
            }
        }
        return pairs.map { (uid, message) ->
            parseMessage(message, uid, folderName)
        }
    }

    /**
     * Возвращает полный набор UID папки, чтобы после синхронизации убрать
     * локальные письма, которые уже удалены или перемещены на сервере.
     * null означает, что список получить не удалось и чистить локальные данные нельзя.
     */
    private fun loadPresentUids(folder: Folder, uidFolder: UIDFolder): Set<Long>? {
        // UID SEARCH ALL возвращает только числа UID и не создаёт IMAPMessage
        // для каждого письма, в отличие от UID FETCH 1:* (getMessagesByUID).
        if (folder is IMAPFolder) {
            runCatching { loadUidsWithSearch(folder) }.getOrNull()?.let { return it }
        }
        // Запасной путь для не-IMAP реализации или если сервер отклонил SEARCH.
        return runCatching {
            val messages = uidFolder.getMessagesByUID(1L, UIDFolder.LASTUID)
                ?: return@runCatching null
            val uids = messages.mapNotNull { message ->
                runCatching { uidFolder.getUID(message) }.getOrNull()?.takeIf { it > 0 }
            }.toSet()
            if (uids.isEmpty() && messages.isNotEmpty()) null else uids
        }.getOrNull()
    }

    private fun loadUidsWithSearch(folder: IMAPFolder): Set<Long>? {
        val result = folder.doCommand { protocol ->
            val responses: Array<Response> = protocol.command("UID SEARCH ALL", null)
            val uids = LinkedHashSet<Long>()
            for (index in responses.indices) {
                val response = responses[index]
                if (response is IMAPResponse && response.keyEquals("SEARCH")) {
                    while (true) {
                        val uid = response.readLong()
                        if (uid < 0) break
                        if (uid > 0) uids += uid
                    }
                }
            }
            val last = responses.lastOrNull()
                ?: throw ProtocolException("UID SEARCH ALL: пустой ответ сервера")
            protocol.notifyResponseHandlers(responses)
            protocol.handleResult(last)
            uids
        }
        return (result as? Set<*>)?.filterIsInstance<Long>()?.toSet()
    }

    private fun parseMessage(message: Message, uid: Long, folderName: String): IncomingMessage {
        if (message is IMAPMessage) {
            runCatching { message.setPeek(true) }
        }
        val sentAt = runCatching { message.sentDate }.getOrNull()
            ?: runCatching { message.receivedDate }.getOrNull()
            ?: Date()
        val subject = runCatching { message.subject }.getOrNull()?.trim().orEmpty()
        val from = runCatching { message.from?.firstOrNull() }.getOrNull()
        val fromAddress = (from as? InternetAddress)?.address.orEmpty()
        val fromName = (from as? InternetAddress)?.personal?.let(::decodeHeader).orEmpty()
        val recipientsTo = runCatching { formatAddresses(message.getRecipients(Message.RecipientType.TO)) }
            .getOrDefault("")
        val recipientsCc = runCatching { formatAddresses(message.getRecipients(Message.RecipientType.CC)) }
            .getOrDefault("")
        val messageId = runCatching { message.getHeader("Message-ID")?.firstOrNull()?.trim() }
            .getOrNull()?.takeIf { it.isNotEmpty() }
            ?: "$folderName:$uid@mailmind.local"
        val references = runCatching {
            message.getHeader("References")?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
                ?: message.getHeader("In-Reply-To")?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        }.getOrNull()
        val threadKey = references?.split(Regex("\\s+"))?.lastOrNull()?.takeIf { it.isNotEmpty() }
            ?: messageId
        val flags = runCatching { message.flags }.getOrNull()
        val extracted = runCatching { bodyExtractor.extract(message) }.getOrNull()
        val bodyText = TextProcessing.prepareBody(extracted?.plain, extracted?.html)
        val attachments = extracted?.attachments.orEmpty()
        val snippet = TextProcessing.makeSnippet(bodyText, subject)
        return IncomingMessage(
            uid = uid,
            messageId = messageId,
            threadKey = threadKey,
            fromName = fromName,
            fromAddress = fromAddress,
            to = recipientsTo,
            cc = recipientsCc,
            subject = subject,
            bodyText = bodyText,
            snippet = snippet,
            receivedAt = sentAt.time,
            isSeen = flags?.contains(Flags.Flag.SEEN) == true,
            isFlagged = flags?.contains(Flags.Flag.FLAGGED) == true,
            hasAttachments = attachments.isNotEmpty() ||
                (extracted == null && runCatching { message.contentType }.getOrNull()?.lowercase()
                    ?.let { it.contains("multipart") } == true),
            attachments = attachments.joinToString("\n"),
            size = runCatching { message.size.toLong() }.getOrDefault(0L),
        )
    }

    private fun loadFolderSnapshots(store: Store): List<FolderSnapshot> {
        val root = store.defaultFolder
        val raw = LinkedHashMap<String, FolderSnapshot>()
        val candidates = mutableListOf<FolderRoleCandidate>()
        val listed = root.list("*").orEmpty()
        for (folder in listed) {
            val type = runCatching { folder.type }.getOrDefault(Folder.HOLDS_MESSAGES)
            if (type and Folder.HOLDS_MESSAGES == 0) continue
            val name = runCatching { folder.fullName }.getOrNull() ?: continue
            if (name.isBlank() || raw.containsKey(name)) continue
            val attributes = runCatching {
                (folder as? IMAPFolder)?.attributes?.toList().orEmpty()
            }.getOrDefault(emptyList())
            val unread = runCatching { folder.unreadMessageCount }.getOrDefault(0)
            raw[name] = FolderSnapshot(
                name = name,
                role = FolderRole.CUSTOM.key,
                unreadCount = unread,
            )
            candidates += FolderRoleCandidate(name, attributes)
        }
        val roles = FolderRoleDetector.assign(candidates, folderSeparator(store)?.firstOrNull())
        val result = raw.mapValuesTo(LinkedHashMap()) { (name, snapshot) ->
            snapshot.copy(role = (roles[name] ?: FolderRole.CUSTOM).key)
        }
        if (result.values.none { it.role == FolderRole.INBOX.key }) {
            runCatching {
                val inbox = store.getFolder("INBOX")
                if (inbox.exists()) {
                    result[inbox.fullName] = FolderSnapshot(
                        name = inbox.fullName,
                        role = FolderRole.INBOX.key,
                        unreadCount = runCatching { inbox.unreadMessageCount }.getOrDefault(0),
                    )
                }
            }
        }
        return result.values.toList()
    }

    private fun folderSeparator(store: Store): String? =
        runCatching { store.defaultFolder.separator.toString() }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() && it[0] != '\u0000' }

    suspend fun setFlag(
        connection: AccountConnection,
        password: String,
        folderName: String,
        uid: Long,
        flag: Flags.Flag,
        value: Boolean,
    ) = ioOperation {
        withImap(connection, password) { store ->
            val folder = store.getFolder(folderName)
            if (!folder.exists()) throw MailException("Папка «$folderName» не найдена на сервере.")
            folder.open(Folder.READ_WRITE)
            try {
                val uidFolder = folder as? UIDFolder
                    ?: throw MailException("Сервер не поддерживает UID-адресацию писем.")
                val message = uidFolder.getMessageByUID(uid)
                    ?: throw MailException("Письмо не найдено на сервере. Возможно, оно уже перемещено или удалено.")
                message.setFlag(flag, value)
            } finally {
                runCatching { folder.close(false) }
            }
        }
    }

    /**
     * Пакетно ставит или снимает флаг у нескольких писем одной папки.
     * Возвращает UID, которые реально нашлись и были обновлены на сервере.
     */
    suspend fun setFlags(
        connection: AccountConnection,
        password: String,
        folderName: String,
        uids: List<Long>,
        flag: Flags.Flag,
        value: Boolean,
    ): Set<Long> = ioOperation {
        if (uids.isEmpty()) return@ioOperation emptySet()
        withImap(connection, password) { store ->
            val folder = store.getFolder(folderName)
            if (!folder.exists()) throw MailException("Папка «$folderName» не найдена на сервере.")
            folder.open(Folder.READ_WRITE)
            try {
                val uidFolder = folder as? UIDFolder
                    ?: throw MailException("Сервер не поддерживает UID-адресацию писем.")
                val flags = Flags().apply { add(flag) }
                val updated = LinkedHashSet<Long>()
                for (batch in uids.distinct().chunked(200)) {
                    val fetched = uidFolder.getMessagesByUID(batch.toLongArray())
                    val existing = ArrayList<Message>()
                    val existingUids = ArrayList<Long>()
                    fetched.forEachIndexed { index, message ->
                        if (message != null) {
                            existing += message
                            existingUids += batch[index]
                        }
                    }
                    if (existing.isNotEmpty()) {
                        folder.setFlags(existing.toTypedArray(), flags, value)
                        updated += existingUids
                    }
                }
                updated
            } finally {
                runCatching { folder.close(false) }
            }
        }
    }

    /**
     * Безвозвратно удаляет выбранные UID одной папки: помечает \Deleted и делает
     * EXPUNGE. Уже отсутствующие на сервере UID пропускаются.
     */
    suspend fun deleteMessages(
        connection: AccountConnection,
        password: String,
        folderName: String,
        uids: List<Long>,
    ): Int = ioOperation {
        if (uids.isEmpty()) return@ioOperation 0
        withImap(connection, password) { store ->
            val folder = store.getFolder(folderName)
            if (!folder.exists()) throw MailException("Папка «$folderName» не найдена на сервере.")
            folder.open(Folder.READ_WRITE)
            try {
                val uidFolder = folder as? UIDFolder
                    ?: throw MailException("Сервер не поддерживает UID-адресацию писем.")
                val existing = ArrayList<Message>()
                for (batch in uids.distinct().chunked(200)) {
                    val fetched = uidFolder.getMessagesByUID(batch.toLongArray())
                    fetched.forEach { message -> if (message != null) existing += message }
                }
                if (existing.isEmpty()) return@withImap 0
                folder.setFlags(existing.toTypedArray(), Flags(Flags.Flag.DELETED), true)
                folder.expunge()
                existing.size
            } finally {
                runCatching { folder.close(false) }
            }
        }
    }

    suspend fun moveMessage(
        connection: AccountConnection,
        password: String,
        sourceFolder: String,
        uid: Long,
        targetFolder: String,
    ): Long? = ioOperation {
        withImap(connection, password) { store ->
            val source = store.getFolder(sourceFolder)
            if (!source.exists()) throw MailException("Исходная папка «$sourceFolder» не найдена.")
            val target = store.getFolder(targetFolder)
            if (!target.exists()) {
                target.create(Folder.HOLDS_MESSAGES)
            }
            val imapSource = source as? IMAPFolder
                ?: throw MailException("Сервер не поддерживает перемещение писем.")
            source.open(Folder.READ_WRITE)
            var targetOpened = false
            try {
                target.open(Folder.READ_WRITE)
                targetOpened = true
                val uidFolder = imapSource as UIDFolder
                val message = uidFolder.getMessageByUID(uid)
                    ?: throw MailException("Письмо не найдено на сервере. Возможно, оно уже перемещено.")
                var newUid: Long? = null
                try {
                    newUid = imapSource.moveUIDMessages(arrayOf(message), target)
                        ?.firstOrNull()?.uid?.takeIf { it > 0 }
                } catch (moveError: Exception) {
                    // Серверы без расширения MOVE поддерживают COPY + \Deleted.
                    val appended = imapSource.copyUIDMessages(arrayOf(message), target)
                        ?: throw moveError
                    newUid = appended.firstOrNull()?.uid?.takeIf { it > 0 }
                    message.setFlag(Flags.Flag.DELETED, true)
                    imapSource.expunge()
                }
                newUid
            } finally {
                if (targetOpened) runCatching { target.close(false) }
                runCatching { source.close(false) }
            }
        }
    }

    /**
     * Переносит пачку писем в одну папку за одно подключение и один IMAP-команду.
     * Это критично для Яндекса: он рвёт соединение при десятках быстрых логинов.
     */
    suspend fun moveMessages(
        connection: AccountConnection,
        password: String,
        sourceFolder: String,
        targetFolder: String,
        uids: List<Long>,
    ): BatchMoveData = ioOperation {
        val uniqueUids = uids.distinct()
        if (uniqueUids.isEmpty()) {
            return@ioOperation BatchMoveData(emptyMap(), emptySet())
        }
        withImap(connection, password) { store ->
            val source = store.getFolder(sourceFolder)
            if (!source.exists()) throw MailException("Исходная папка «$sourceFolder» не найдена.")
            val target = store.getFolder(targetFolder)
            if (!target.exists()) {
                val created = target.create(Folder.HOLDS_MESSAGES)
                if (!created) throw MailException("Не удалось создать папку «$targetFolder» на сервере.")
            }
            val imapSource = source as? IMAPFolder
                ?: throw MailException("Сервер не поддерживает перемещение писем.")
            source.open(Folder.READ_WRITE)
            var targetOpened = false
            try {
                target.open(Folder.READ_WRITE)
                targetOpened = true
                val uidFolder = imapSource as UIDFolder
                val found = mutableListOf<Pair<Long, Message>>()
                val missing = linkedSetOf<Long>()
                for (uid in uniqueUids) {
                    val message = uidFolder.getMessageByUID(uid)
                    if (message == null) {
                        missing += uid
                    } else {
                        found += uid to message
                    }
                }
                val moved = linkedMapOf<Long, Long?>()
                if (found.isNotEmpty()) {
                    val sourceMessages = found.map { it.second }.toTypedArray()
                    val appended = try {
                        imapSource.moveUIDMessages(sourceMessages, target)
                    } catch (moveError: Exception) {
                        // Серверы без MOVE поддерживают COPY + \Deleted.
                        val copied = imapSource.copyUIDMessages(sourceMessages, target)
                            ?: throw moveError
                        sourceMessages.forEach { runCatching { it.setFlag(Flags.Flag.DELETED, true) } }
                        imapSource.expunge()
                        copied
                    }
                    found.forEachIndexed { index, (uid, _) ->
                        moved[uid] = appended?.getOrNull(index)?.uid?.takeIf { it > 0 }
                    }
                }
                BatchMoveData(movedUids = moved, missingUids = missing)
            } finally {
                if (targetOpened) runCatching { target.close(false) }
                runCatching { source.close(false) }
            }
        }
    }

    suspend fun ensureFolder(
        connection: AccountConnection,
        password: String,
        folderName: String,
    ) = ioOperation {
        withImap(connection, password) { store ->
            val folder = store.getFolder(folderName)
            if (!folder.exists()) {
                val created = folder.create(Folder.HOLDS_MESSAGES)
                if (!created) throw MailException("Не удалось создать папку «$folderName» на сервере.")
            }
        }
    }

    /**
     * Создаёт (или находит) группу INBOX/MailMind и дочерние папки для категорий.
     * Возвращает полные серверные имена, разделитель берётся у сервера.
     */
    suspend fun ensureMailMindFolders(
        connection: AccountConnection,
        password: String,
        childNames: Map<String, String>,
    ): MailMindFoldersData = ioOperation {
        withImap(connection, password) { store ->
            val inbox = store.getFolder("INBOX")
            if (!inbox.exists()) throw MailException("В ящике не найдена папка «Входящие».")
            val separatorChar = runCatching { inbox.separator }
                .getOrNull()
                ?.takeUnless { it == '\u0000' }
                ?: '/'
            val separator = separatorChar.toString()
            val parentPath = "INBOX$separator${FolderSortTargets.MAILMIND_PARENT}"
            val parent = store.getFolder(parentPath)
            if (!parent.exists()) {
                val created = try {
                    parent.create(Folder.HOLDS_MESSAGES or Folder.HOLDS_FOLDERS)
                } catch (e: Exception) {
                    throw MailException(
                        "Не удалось создать папку «MailMind» внутри «Входящих». " +
                            "Возможно, сервер не поддерживает вложенные папки в INBOX.",
                        e,
                    )
                }
                if (!created) {
                    throw MailException("Не удалось создать папку «MailMind» внутри «Входящих».")
                }
            }
            val children = LinkedHashMap<String, String>()
            for ((key, childName) in childNames) {
                val path = parentPath + separator + childName
                val child = store.getFolder(path)
                if (!child.exists()) {
                    val created = try {
                        child.create(Folder.HOLDS_MESSAGES)
                    } catch (e: Exception) {
                        throw MailException("Не удалось создать папку «$path» на сервере.", e)
                    }
                    if (!created) {
                        throw MailException("Не удалось создать папку «$path» на сервере.")
                    }
                }
                children[key] = path
            }
            MailMindFoldersData(parent = parentPath, children = children, separator = separator)
        }
    }

    suspend fun deleteMessage(
        connection: AccountConnection,
        password: String,
        folderName: String,
        uid: Long,
    ) = ioOperation {
        withImap(connection, password) { store ->
            val folder = store.getFolder(folderName)
            if (!folder.exists()) throw MailException("Папка «$folderName» не найдена на сервере.")
            folder.open(Folder.READ_WRITE)
            try {
                val uidFolder = folder as? UIDFolder
                    ?: throw MailException("Сервер не поддерживает UID-адресацию писем.")
                val message = uidFolder.getMessageByUID(uid)
                    ?: throw MailException("Письмо уже отсутствует на сервере.")
                message.setFlag(Flags.Flag.DELETED, true)
                folder.expunge()
            } finally {
                runCatching { folder.close(false) }
            }
        }
    }

    suspend fun sendMessage(
        connection: AccountConnection,
        password: String,
        to: String,
        subject: String,
        body: String,
        inReplyTo: String?,
        cc: String = "",
        bcc: String = "",
    ): String = ioOperation {
        var sentMessageId = ""
        withSmtp(connection, password) { transport ->
            val session = smtpSession(connection)
            val message = buildOutgoingMessage(session, connection, to, subject, body, inReplyTo, cc = cc, bcc = bcc)
            try {
                transport.sendMessage(message, message.allRecipients)
                sentMessageId = runCatching { message.messageID }.getOrNull().orEmpty()
            } finally {
                runCatching { transport.close() }
            }
        }
        sentMessageId
    }

    /**
     * Добавляет копию отправленного письма в папку «Отправленные».
     * Если письмо с таким Message-ID там уже есть, повторно не добавляет.
     */
    suspend fun appendSentCopy(
        connection: AccountConnection,
        password: String,
        folderName: String,
        to: String,
        cc: String,
        subject: String,
        body: String,
        inReplyTo: String?,
        messageId: String,
    ): Boolean = ioOperation {
        withImap(connection, password) { store ->
            val folder = store.getFolder(folderName)
            if (!folder.exists()) throw MailException("Папка «$folderName» не найдена на сервере.")
            val imapFolder = folder as? IMAPFolder
                ?: throw MailException("Сервер не поддерживает сохранение копии в «Отправленные».")
            folder.open(Folder.READ_WRITE)
            try {
                val uidFolder = folder as? UIDFolder
                if (messageId.isNotBlank() && uidFolder != null &&
                    findMessageUid(folder, uidFolder, messageId, excludeUid = null) != null
                ) {
                    return@withImap false
                }
                val message = buildOutgoingMessage(
                    session = imapSession(connection),
                    connection = connection,
                    to = to,
                    cc = cc,
                    subject = subject,
                    body = body,
                    inReplyTo = inReplyTo,
                    messageId = messageId.takeIf { it.isNotBlank() },
                    draft = false,
                )
                imapFolder.appendUIDMessages(arrayOf(message))
                true
            } finally {
                runCatching { folder.close(false) }
            }
        }
    }

    /**
     * Сохраняет новую версию черновика в серверную папку черновиков.
     * Старая версия (oldUid) удаляется только после успешного APPEND новой.
     */
    suspend fun saveDraft(
        connection: AccountConnection,
        password: String,
        folderName: String,
        oldUid: Long?,
        messageId: String,
        to: String,
        subject: String,
        body: String,
        inReplyTo: String?,
        cc: String = "",
    ): DraftSaveData = ioOperation {
        withImap(connection, password) { store ->
            val folder = store.getFolder(folderName)
            if (!folder.exists()) throw MailException("Папка «$folderName» не найдена на сервере.")
            val imapFolder = folder as? IMAPFolder
                ?: throw MailException("Сервер не поддерживает сохранение черновиков.")
            val session = imapSession(connection)
            val message = buildOutgoingMessage(
                session = session,
                connection = connection,
                to = to,
                cc = cc,
                subject = subject,
                body = body,
                inReplyTo = inReplyTo,
                messageId = messageId,
                draft = true,
            )
            folder.open(Folder.READ_WRITE)
            try {
                val uidFolder = folder as? UIDFolder
                val appended = imapFolder.appendUIDMessages(arrayOf(message))
                var newUid = appended?.firstOrNull()?.uid?.takeIf { it > 0 }
                if (newUid == null) {
                    newUid = findMessageUid(folder, uidFolder, messageId, excludeUid = oldUid)
                }
                if (newUid == null) {
                    throw MailException(
                        "Черновик добавлен на сервер, но сервер не сообщил его UID. " +
                            "Обновите папку «Черновики».",
                    )
                }
                if (oldUid != null && oldUid > 0 && oldUid != newUid) {
                    val old = uidFolder?.getMessageByUID(oldUid)
                    if (old != null) {
                        old.setFlag(Flags.Flag.DELETED, true)
                        folder.expunge()
                    }
                }
                DraftSaveData(
                    uid = newUid,
                    uidValidity = runCatching { uidFolder?.getUIDValidity() }.getOrNull(),
                )
            } finally {
                runCatching { folder.close(false) }
            }
        }
    }

    /** Удаляет черновик с сервера без перемещения в корзину. */
    suspend fun deleteDraft(
        connection: AccountConnection,
        password: String,
        folderName: String,
        uid: Long,
    ) = ioOperation {
        withImap(connection, password) { store ->
            val folder = store.getFolder(folderName)
            if (!folder.exists()) return@withImap
            folder.open(Folder.READ_WRITE)
            try {
                val uidFolder = folder as? UIDFolder
                    ?: throw MailException("Сервер не поддерживает UID-адресацию писем.")
                val message = uidFolder.getMessageByUID(uid)
                if (message != null) {
                    message.setFlag(Flags.Flag.DELETED, true)
                    folder.expunge()
                }
            } finally {
                runCatching { folder.close(false) }
            }
        }
    }

    /**
     * Удаляет все письма папки на сервере в одном IMAP-подключении.
     * Используется для очистки «Корзины» и «Спама».
     */
    suspend fun deleteAllMessages(
        connection: AccountConnection,
        password: String,
        folderName: String,
    ): Int = ioOperation {
        withImap(connection, password) { store ->
            val folder = store.getFolder(folderName)
            if (!folder.exists()) return@withImap 0
            folder.open(Folder.READ_WRITE)
            try {
                val messages = folder.messages
                if (messages.isEmpty()) return@withImap 0
                folder.setFlags(messages, Flags(Flags.Flag.DELETED), true)
                folder.expunge()
                messages.size
            } finally {
                runCatching { folder.close(false) }
            }
        }
    }

    private fun findMessageUid(
        folder: Folder,
        uidFolder: UIDFolder?,
        messageId: String,
        excludeUid: Long?,
    ): Long? {
        if (uidFolder == null) return null
        return runCatching {
            folder.search(HeaderTerm("Message-ID", messageId))
                .mapNotNull { candidate ->
                    runCatching { uidFolder.getUID(candidate) }.getOrNull()
                        ?.takeIf { it > 0 && it != excludeUid }
                }
                .maxOrNull()
        }.getOrNull()
    }

    private suspend fun <T> ioOperation(block: () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: MailException) {
            throw e
        } catch (e: Exception) {
            throw MailException(MailErrors.userMessage(e), e)
        }
    }

    private fun <T> withImap(
        connection: AccountConnection,
        password: String,
        block: (Store) -> T,
    ): T {
        val session = imapSession(connection)
        val store = session.getStore("imap")
        try {
            store.connect(connection.imapHost, connection.imapPort, connection.email, password)
            return block(store)
        } finally {
            runCatching { if (store.isConnected) store.close() }
        }
    }

    private fun withSmtp(
        connection: AccountConnection,
        password: String,
        block: (Transport) -> Unit,
    ) {
        val session = smtpSession(connection)
        val transport = session.getTransport("smtp")
        try {
            transport.connect(connection.smtpHost, connection.smtpPort, connection.email, password)
            block(transport)
        } finally {
            runCatching { if (transport.isConnected) transport.close() }
        }
    }

    private fun imapSession(connection: AccountConnection): Session {
        val props = Properties()
        props["mail.store.protocol"] = "imap"
        props["mail.imap.host"] = connection.imapHost
        props["mail.imap.port"] = connection.imapPort.toString()
        props["mail.imap.connectiontimeout"] = "25000"
        props["mail.imap.timeout"] = "45000"
        props["mail.imap.writetimeout"] = "25000"
        if (connection.imapSecurity == ConnectionSecurity.SSL_TLS) {
            props["mail.imap.ssl.enable"] = "true"
        } else {
            props["mail.imap.ssl.enable"] = "false"
            props["mail.imap.starttls.enable"] = "true"
            props["mail.imap.starttls.required"] = "true"
        }
        props["mail.mime.decodetext.strict"] = "false"
        props["mail.mime.ignoreunknownencoding"] = "true"
        props["mail.mime.parameters.strict"] = "false"
        props.putAll(extraProperties)
        return Session.getInstance(props)
    }

    private fun smtpSession(connection: AccountConnection): Session {
        val props = Properties()
        props["mail.transport.protocol"] = "smtp"
        props["mail.smtp.host"] = connection.smtpHost
        props["mail.smtp.port"] = connection.smtpPort.toString()
        props["mail.smtp.auth"] = "true"
        props["mail.smtp.connectiontimeout"] = "25000"
        props["mail.smtp.timeout"] = "45000"
        props["mail.smtp.writetimeout"] = "25000"
        if (connection.smtpSecurity == ConnectionSecurity.SSL_TLS) {
            props["mail.smtp.ssl.enable"] = "true"
        } else {
            props["mail.smtp.ssl.enable"] = "false"
            props["mail.smtp.starttls.enable"] = "true"
            props["mail.smtp.starttls.required"] = "true"
        }
        props["mail.mime.decodetext.strict"] = "false"
        props["mail.mime.ignoreunknownencoding"] = "true"
        props["mail.mime.parameters.strict"] = "false"
        props.putAll(extraProperties)
        return Session.getInstance(props)
    }

    private fun buildOutgoingMessage(
        session: Session,
        connection: AccountConnection,
        to: String,
        subject: String,
        body: String,
        inReplyTo: String?,
        messageId: String? = null,
        draft: Boolean = false,
        cc: String = "",
        bcc: String = "",
    ): MimeMessage {
        val safeRecipients = to.replace("\r", " ").replace("\n", " ").trim()
        val parsedRecipients = try {
            InternetAddress.parse(safeRecipients, true)
        } catch (e: Exception) {
            if (draft) {
                emptyArray<InternetAddress>()
            } else {
                throw MailException("Проверьте адрес получателя.", e)
            }
        }
        val recipients = if (draft) {
            parsedRecipients.filter { it.address?.contains('@') == true }.toTypedArray()
        } else {
            parsedRecipients
        }
        if (!draft) {
            if (recipients.isEmpty()) throw MailException("Не указан получатель.")
            for (address in recipients) {
                if (!address.address.contains('@')) throw MailException("Проверьте адрес получателя.")
            }
        }
        val message = MimeMessage(session)
        val personalName = connection.displayName.trim().ifEmpty { null }
        val from = try {
            InternetAddress(connection.email, personalName, "UTF-8")
        } catch (e: UnsupportedEncodingException) {
            InternetAddress(connection.email)
        }
        message.setFrom(from)
        if (recipients.isNotEmpty()) {
            message.setRecipients(Message.RecipientType.TO, recipients)
        }
        val parsedCc = runCatching { InternetAddress.parse(cc.replace("\r", " ").replace("\n", " ").trim(), true) }
            .getOrElse {
                if (draft) emptyArray() else throw MailException("Проверьте адреса копии (Cc).", it)
            }
        if (parsedCc.isNotEmpty()) {
            message.setRecipients(Message.RecipientType.CC, parsedCc)
        }
        val parsedBcc = runCatching { InternetAddress.parse(bcc.replace("\r", " ").replace("\n", " ").trim(), true) }
            .getOrElse {
                if (draft) emptyArray() else throw MailException("Проверьте адреса скрытой копии (Bcc).", it)
            }
        if (parsedBcc.isNotEmpty()) {
            message.setRecipients(Message.RecipientType.BCC, parsedBcc)
        }
        if (!draft) {
            for (address in parsedCc + parsedBcc) {
                if (!address.address.contains('@')) throw MailException("Проверьте адреса копии.")
            }
        }
        val safeSubject = subject.replace("\r", " ").replace("\n", " ").trim()
        if (!draft || safeSubject.isNotEmpty()) {
            message.setSubject(safeSubject.ifBlank { "(без темы)" }, "UTF-8")
        }
        message.setText(body, "UTF-8")
        val replyTo = inReplyTo
            ?.replace("\r", "")
            ?.replace("\n", "")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        if (replyTo != null) {
            message.setHeader("In-Reply-To", replyTo)
            message.setHeader("References", replyTo)
        }
        message.saveChanges()
        // saveChanges() генерирует собственный Message-ID, поэтому стабильный
        // идентификатор черновика ставим после него.
        if (messageId != null) message.setHeader("Message-ID", messageId)
        if (draft) {
            message.setFlag(Flags.Flag.DRAFT, true)
            message.setFlag(Flags.Flag.SEEN, true)
        }
        return message
    }

    private fun formatAddresses(addresses: Array<Address>?): String =
        addresses.orEmpty().joinToString(", ") { address ->
            if (address is InternetAddress) {
                val name = decodeHeader(address.personal)
                if (name.isBlank()) address.address else "$name <${address.address}>"
            } else {
                address.toString()
            }
        }.trim()

    private fun decodeHeader(value: String?): String =
        value?.let { runCatching { MimeUtility.decodeText(it) }.getOrDefault(it) }?.trim().orEmpty()
}
