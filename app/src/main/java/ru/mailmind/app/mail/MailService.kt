package ru.mailmind.app.mail

import com.sun.mail.imap.IMAPFolder
import com.sun.mail.imap.IMAPMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.mailmind.app.model.AccountConnection
import ru.mailmind.app.model.ConnectionSecurity
import ru.mailmind.app.model.FolderRole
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
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeUtility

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
)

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
        val result = LinkedHashMap<String, FolderSnapshot>()
        val listed = root.list("*").orEmpty()
        for (folder in listed) {
            val type = runCatching { folder.type }.getOrDefault(Folder.HOLDS_MESSAGES)
            if (type and Folder.HOLDS_MESSAGES == 0) continue
            val name = runCatching { folder.fullName }.getOrNull() ?: continue
            if (name.isBlank() || result.containsKey(name)) continue
            val attributes = runCatching {
                (folder as? IMAPFolder)?.attributes?.toList().orEmpty()
            }.getOrDefault(emptyList())
            val unread = runCatching { folder.unreadMessageCount }.getOrDefault(0)
            result[name] = FolderSnapshot(
                name = name,
                role = detectRole(name, attributes).key,
                unreadCount = unread,
            )
        }
        if (result.keys.none { it.equals("INBOX", ignoreCase = true) }) {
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

    private fun detectRole(name: String, attributes: List<String>): FolderRole {
        val lowerName = name.lowercase()
        val attrs = attributes.map { it.lowercase() }
        return when {
            "\\inbox" in attrs || lowerName == "inbox" -> FolderRole.INBOX
            "\\sent" in attrs || lowerName.contains("sent") || lowerName.contains("отправлен") -> FolderRole.SENT
            "\\drafts" in attrs || lowerName.contains("draft") || lowerName.contains("черновик") -> FolderRole.DRAFTS
            "\\trash" in attrs || lowerName.contains("trash") || lowerName.contains("корзин") ||
                lowerName.contains("удален") || lowerName.contains("удалён") -> FolderRole.TRASH
            "\\junk" in attrs || lowerName.contains("junk") || lowerName.contains("spam") ||
                lowerName.contains("спам") -> FolderRole.SPAM
            "\\archive" in attrs || lowerName.contains("archive") || lowerName.contains("архив") -> FolderRole.ARCHIVE
            else -> FolderRole.CUSTOM
        }
    }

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
    ) = ioOperation {
        withSmtp(connection, password) { transport ->
            val session = smtpSession(connection)
            val message = buildOutgoingMessage(session, connection, to, subject, body, inReplyTo)
            try {
                transport.sendMessage(message, message.allRecipients)
            } finally {
                runCatching { transport.close() }
            }
        }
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
    ): MimeMessage {
        val safeRecipients = to.replace("\r", " ").replace("\n", " ").trim()
        val recipients = try {
            InternetAddress.parse(safeRecipients, true)
        } catch (e: Exception) {
            throw MailException("Проверьте адрес получателя.", e)
        }
        if (recipients.isEmpty()) throw MailException("Не указан получатель.")
        for (address in recipients) {
            if (!address.address.contains('@')) throw MailException("Проверьте адрес получателя.")
        }
        val message = MimeMessage(session)
        val personalName = connection.displayName.trim().ifEmpty { null }
        val from = try {
            InternetAddress(connection.email, personalName, "UTF-8")
        } catch (e: UnsupportedEncodingException) {
            InternetAddress(connection.email)
        }
        message.setFrom(from)
        message.setRecipients(Message.RecipientType.TO, recipients)
        val safeSubject = subject.replace("\r", " ").replace("\n", " ").trim()
        message.setSubject(safeSubject.ifBlank { "(без темы)" }, "UTF-8")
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
