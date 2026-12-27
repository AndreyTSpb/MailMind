package ru.mailmind.app.mail

import com.icegreen.greenmail.util.GreenMail
import com.icegreen.greenmail.util.ServerSetupTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import kotlin.jvm.JvmStatic
import ru.mailmind.app.model.AccountConnection
import ru.mailmind.app.model.ConnectionSecurity
import ru.mailmind.app.model.MailProvider
import javax.mail.Flags

/**
 * Полный цикл через настоящие IMAPS/SMTPS-серверы GreenMail:
 * проверка входа, отправка, разбор MIME, флаги и перемещение.
 */
class MailServiceIntegrationTest {
    private lateinit var service: MailService

    private val connection = AccountConnection(
        email = USER,
        displayName = "Тестовый пользователь",
        provider = MailProvider.OTHER,
        imapHost = "127.0.0.1",
        imapPort = ServerSetupTest.IMAPS.port,
        imapSecurity = ConnectionSecurity.SSL_TLS,
        smtpHost = "127.0.0.1",
        smtpPort = ServerSetupTest.SMTPS.port,
        smtpSecurity = ConnectionSecurity.SSL_TLS,
    )

    @Before
    fun setUp() {
        greenMail.purgeEmailFromAllMailboxes()
        service = MailService(
            extraProperties = mapOf(
                "mail.imap.ssl.trust" to "*",
                "mail.smtp.ssl.trust" to "*",
            ),
        )
    }

    @Test
    fun checksConnectionSendsMessageAndSyncsInboxWithoutMarkingSeen() = runBlocking {
        service.testConnection(connection, PASSWORD)

        service.sendMessage(
            connection = connection,
            password = PASSWORD,
            to = USER,
            subject = "Проверка MailMind",
            body = "Привет! Это тестовое письмо с текстом.",
            inReplyTo = null,
        )
        val received = greenMail.receivedMessages
        assertEquals(1, received.size)
        assertEquals("Проверка MailMind", received.single().subject)

        val sync = service.syncFolder(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            sinceUid = 0,
            knownUidValidity = null,
            limit = 40,
            includeFolders = true,
        )
        assertEquals(1, sync.messages.size)
        val message = sync.messages.single()
        assertEquals("Проверка MailMind", message.subject)
        assertTrue(message.bodyText.contains("тестовое письмо"))
        assertEquals(USER, message.fromAddress)
        assertFalse(message.isSeen)
        assertNotNull(message.messageId)
        assertEquals(USER, message.to)
        assertFalse(message.hasAttachments)
        assertTrue(sync.folders.orEmpty().any { it.name == "INBOX" && it.role == "INBOX" })
        assertEquals(1, sync.unreadCount)

        // Повторная синхронизация с курсором не должна возвращать старое письмо.
        val next = service.syncFolder(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            sinceUid = sync.maxUid ?: 0,
            knownUidValidity = sync.uidValidity,
            limit = 40,
            includeFolders = false,
        )
        assertTrue(next.messages.isEmpty())
    }

    @Test
    fun setsSeenFlagAndMovesMessageToNewFolder() = runBlocking {
        service.sendMessage(connection, PASSWORD, USER, "Перемещаемое письмо", "Текст", null)
        val sync = service.syncFolder(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            sinceUid = 0,
            knownUidValidity = null,
            limit = 40,
            includeFolders = true,
        )
        val message = sync.messages.single()
        service.setFlag(connection, PASSWORD, "INBOX", message.uid, Flags.Flag.SEEN, true)

        val afterSeen = service.syncFolder(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            sinceUid = 0,
            knownUidValidity = null,
            limit = 40,
            includeFolders = false,
        )
        assertTrue(afterSeen.messages.single().isSeen)

        service.ensureFolder(connection, PASSWORD, "MailMind — Архив")
        val newUid = service.moveMessage(
            connection = connection,
            password = PASSWORD,
            sourceFolder = "INBOX",
            uid = message.uid,
            targetFolder = "MailMind — Архив",
        )
        val archived = service.syncFolder(
            connection = connection,
            password = PASSWORD,
            folderName = "MailMind — Архив",
            sinceUid = 0,
            knownUidValidity = null,
            limit = 40,
            includeFolders = false,
        )
        assertEquals(1, archived.messages.size)
        assertEquals("Перемещаемое письмо", archived.messages.single().subject)
        if (newUid != null) {
            assertEquals(newUid, archived.messages.single().uid)
        }
        val inboxAfterMove = service.syncFolder(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            sinceUid = 0,
            knownUidValidity = null,
            limit = 40,
            includeFolders = false,
        )
        assertTrue(inboxAfterMove.messages.isEmpty())
    }

    @Test
    fun movesSeveralMessagesInOneBatchAndReportsMissingUids() = runBlocking {
        service.sendMessage(connection, PASSWORD, USER, "Первое письмо", "Текст 1", null)
        service.sendMessage(connection, PASSWORD, USER, "Второе письмо", "Текст 2", null)
        val sync = service.syncFolder(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            sinceUid = 0,
            knownUidValidity = null,
            limit = 40,
            includeFolders = true,
        )
        assertEquals(2, sync.messages.size)

        val uids = sync.messages.map { it.uid }
        val moved = service.moveMessages(
            connection = connection,
            password = PASSWORD,
            sourceFolder = "INBOX",
            targetFolder = "MailMind-Batch",
            uids = uids,
        )
        assertEquals(2, moved.movedUids.size)
        assertTrue(moved.missingUids.isEmpty())
        assertTrue(moved.movedUids.values.all { it != null && it > 0 })

        val target = service.syncFolder(
            connection = connection,
            password = PASSWORD,
            folderName = "MailMind-Batch",
            sinceUid = 0,
            knownUidValidity = null,
            limit = 40,
            includeFolders = false,
        )
        assertEquals(
            setOf("Первое письмо", "Второе письмо"),
            target.messages.map { it.subject }.toSet(),
        )
        val inboxAfterMove = service.syncFolder(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            sinceUid = 0,
            knownUidValidity = null,
            limit = 40,
            includeFolders = false,
        )
        assertTrue(inboxAfterMove.messages.isEmpty())

        val missing = service.moveMessages(
            connection = connection,
            password = PASSWORD,
            sourceFolder = "INBOX",
            targetFolder = "MailMind-Batch",
            uids = listOf(999_999L),
        )
        assertTrue(missing.movedUids.isEmpty())
        assertEquals(setOf(999_999L), missing.missingUids)
    }

    @Test
    fun idleInboxNotifiesAboutNewMessageAndStopsWhenClosed() = runBlocking {
        val handle = ImapIdleHandle()
        val ready = CompletableDeferred<Unit>()
        val event = CompletableDeferred<Unit>()
        val job = launch(Dispatchers.IO) {
            service.idleInbox(
                connection = connection,
                password = PASSWORD,
                handle = handle,
                onReady = { ready.complete(Unit) },
                onEvent = { event.complete(Unit) },
            )
        }
        try {
            withTimeout(30_000) { ready.await() }
            service.sendMessage(
                connection = connection,
                password = PASSWORD,
                to = USER,
                subject = "Push-письмо",
                body = "Пришло в режиме IDLE",
                inReplyTo = null,
            )
            withTimeout(30_000) { event.await() }
        } finally {
            handle.close()
        }
        withTimeout(10_000) { job.join() }
        assertTrue("IDLE должен завершиться после close", job.isCompleted)
        assertFalse("IDLE не должен падать с ошибкой", job.isCancelled)
    }

    @Test
    fun savesUpdatesAndDeletesDraftOnServer() = runBlocking {
        service.ensureFolder(connection, PASSWORD, "Drafts")
        val draftMessageId = "<draft-test-1@mailmind.local>"
        val first = service.saveDraft(
            connection = connection,
            password = PASSWORD,
            folderName = "Drafts",
            oldUid = null,
            messageId = draftMessageId,
            to = "recipient@example.com",
            subject = "Черновик ответа",
            body = "Первая версия текста",
            inReplyTo = "<original@example.com>",
        )
        assertTrue(first.uid > 0)
        val firstDrafts = service.syncFolder(
            connection = connection,
            password = PASSWORD,
            folderName = "Drafts",
            sinceUid = 0,
            knownUidValidity = null,
            limit = 40,
            includeFolders = false,
        )
        assertEquals(1, firstDrafts.messages.size)
        val firstDraft = firstDrafts.messages.single()
        assertEquals("Черновик ответа", firstDraft.subject)
        assertTrue(firstDraft.bodyText.contains("Первая версия"))
        assertEquals("recipient@example.com", firstDraft.to)
        assertEquals(draftMessageId, firstDraft.messageId)

        val second = service.saveDraft(
            connection = connection,
            password = PASSWORD,
            folderName = "Drafts",
            oldUid = first.uid,
            messageId = draftMessageId,
            to = "",
            subject = "Черновик ответа",
            body = "Вторая версия текста",
            inReplyTo = "<original@example.com>",
        )
        assertTrue(second.uid > 0)
        val secondDrafts = service.syncFolder(
            connection = connection,
            password = PASSWORD,
            folderName = "Drafts",
            sinceUid = 0,
            knownUidValidity = null,
            limit = 40,
            includeFolders = false,
        )
        assertEquals(1, secondDrafts.messages.size)
        assertEquals(second.uid, secondDrafts.messages.single().uid)
        assertTrue(secondDrafts.messages.single().bodyText.contains("Вторая версия"))
        assertTrue(secondDrafts.messages.single().to.isBlank())

        service.deleteDraft(connection, PASSWORD, "Drafts", second.uid)
        val afterDelete = service.syncFolder(
            connection = connection,
            password = PASSWORD,
            folderName = "Drafts",
            sinceUid = 0,
            knownUidValidity = null,
            limit = 40,
            includeFolders = false,
        )
        assertTrue(afterDelete.messages.isEmpty())
    }

    @Test
    fun deletesAllMessagesInFolderInOneOperation() = runBlocking {
        service.sendMessage(connection, PASSWORD, USER, "Спам 1", "Текст 1", null)
        service.sendMessage(connection, PASSWORD, USER, "Спам 2", "Текст 2", null)
        val before = service.syncFolder(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            sinceUid = 0,
            knownUidValidity = null,
            limit = 40,
            includeFolders = true,
        )
        assertEquals(2, before.messages.size)
        assertEquals(
            before.messages.map { it.uid }.toSet(),
            before.presentUids,
        )

        val deleted = service.deleteAllMessages(connection, PASSWORD, "INBOX")
        assertEquals(2, deleted)
        val after = service.syncFolder(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            sinceUid = 0,
            knownUidValidity = null,
            limit = 40,
            includeFolders = false,
        )
        assertTrue(after.messages.isEmpty())
        assertTrue(after.presentUids.orEmpty().isEmpty())
        assertEquals(0, service.deleteAllMessages(connection, PASSWORD, "INBOX"))
    }

    @Test
    fun createsNestedMailMindFoldersUsingServerSeparator() = runBlocking {
        val first = service.ensureMailMindFolders(
            connection = connection,
            password = PASSWORD,
            childNames = mapOf("WORK" to "Work", "BILLS" to "Bills"),
        )
        assertEquals("INBOX" + first.separator + "MailMind", first.parent)
        assertEquals(
            first.parent + first.separator + "Work",
            first.children["WORK"],
        )
        assertEquals(
            first.parent + first.separator + "Bills",
            first.children["BILLS"],
        )

        // Повторный вызов находит уже созданные папки и не падает.
        val second = service.ensureMailMindFolders(
            connection = connection,
            password = PASSWORD,
            childNames = mapOf("WORK" to "Work", "PROMO" to "Promo"),
        )
        assertEquals(first.parent, second.parent)
        assertEquals(first.children["WORK"], second.children["WORK"])
        assertEquals(
            second.parent + second.separator + "Promo",
            second.children["PROMO"],
        )

        val sync = service.syncFolder(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            sinceUid = 0,
            knownUidValidity = null,
            limit = 40,
            includeFolders = true,
        )
        assertEquals(second.separator, sync.folderSeparator)
        val roles = sync.folders.orEmpty().associate { it.name to it.role }
        assertEquals("CUSTOM", roles[first.parent])
        assertEquals("CUSTOM", roles[first.children["WORK"]])
        assertEquals("CUSTOM", roles[second.children["PROMO"]])
    }

    @Test
    fun loadsOlderMessagesInPagesWithoutChangingNewerUids() = runBlocking {
        for (index in 1..5) {
            service.sendMessage(
                connection = connection,
                password = PASSWORD,
                to = USER,
                subject = "Сообщение $index",
                body = "Текст сообщения $index",
                inReplyTo = null,
            )
        }
        val initial = service.syncFolder(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            sinceUid = 0,
            knownUidValidity = null,
            limit = 2,
            includeFolders = true,
        )
        assertEquals(2, initial.messages.size)
        assertEquals(listOf("Сообщение 4", "Сообщение 5"), initial.messages.map { it.subject })
        assertEquals(5L, initial.maxUid)

        val firstPage = service.loadOlderMessages(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            olderThanUid = initial.messages.minOf { it.uid },
            limit = 2,
        )
        assertEquals(listOf("Сообщение 3", "Сообщение 2"), firstPage.messages.map { it.subject })
        assertFalse(firstPage.reachedStart)

        val secondPage = service.loadOlderMessages(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            olderThanUid = firstPage.messages.minOf { it.uid },
            limit = 2,
        )
        assertEquals(listOf("Сообщение 1"), secondPage.messages.map { it.subject })
        assertTrue(secondPage.reachedStart)

        val noMore = service.loadOlderMessages(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            olderThanUid = secondPage.messages.minOf { it.uid },
            limit = 2,
        )
        assertTrue(noMore.messages.isEmpty())
        assertTrue(noMore.reachedStart)
    }

    @Test
    fun searchesMessagesOnServerBySubjectAndSender() = runBlocking {
        service.sendMessage(connection, PASSWORD, USER, "Quarterly report", "Numbers inside", null)
        service.sendMessage(connection, PASSWORD, USER, "Lunch plans", "Meet at noon", null)
        service.sendMessage(connection, PASSWORD, USER, "Project report", "More numbers", null)

        val report = service.searchMessages(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            query = "report",
            limit = 40,
        )
        assertEquals(2, report.totalMatches)
        assertEquals(setOf("Quarterly report", "Project report"), report.messages.map { it.subject }.toSet())

        val sender = service.searchMessages(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            query = USER,
            limit = 1,
        )
        assertEquals(3, sender.totalMatches)
        assertEquals(1, sender.messages.size)

        val none = service.searchMessages(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            query = "definitely-no-such-word",
            limit = 40,
        )
        assertEquals(0, none.totalMatches)
        assertTrue(none.messages.isEmpty())
    }

    @Test
    fun setsAndClearsSeenFlagForSeveralMessagesInBatch() = runBlocking {
        repeat(3) { index ->
            service.sendMessage(
                connection = connection,
                password = PASSWORD,
                to = USER,
                subject = "Пакетное письмо ${index + 1}",
                body = "Текст ${index + 1}",
                inReplyTo = null,
            )
        }
        val initial = service.syncFolder(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            sinceUid = 0,
            knownUidValidity = null,
            limit = 40,
            includeFolders = false,
        )
        val uids = initial.messages.map { it.uid }
        assertEquals(3, uids.size)
        val batch = uids.take(2)

        val updated = service.setFlags(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            uids = batch,
            flag = Flags.Flag.SEEN,
            value = true,
        )
        assertEquals(batch.toSet(), updated)
        val afterSet = service.syncFolder(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            sinceUid = 0,
            knownUidValidity = null,
            limit = 40,
            includeFolders = false,
        ).messages.associateBy { it.uid }
        assertTrue(batch.all { afterSet[it]?.isSeen == true })
        assertEquals(false, afterSet[uids.last()]?.isSeen)

        val cleared = service.setFlags(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            uids = listOf(batch.first()),
            flag = Flags.Flag.SEEN,
            value = false,
        )
        assertEquals(setOf(batch.first()), cleared)
        val afterClear = service.syncFolder(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            sinceUid = 0,
            knownUidValidity = null,
            limit = 40,
            includeFolders = false,
        ).messages.associateBy { it.uid }
        assertEquals(false, afterClear[batch.first()]?.isSeen)
        assertEquals(true, afterClear[batch.last()]?.isSeen)
    }

    @Test
    fun deletesSeveralMessagesPermanentlyWithoutTouchingOthers() = runBlocking {
        repeat(3) { index ->
            service.sendMessage(
                connection = connection,
                password = PASSWORD,
                to = USER,
                subject = "Удаляемое письмо ${index + 1}",
                body = "Текст ${index + 1}",
                inReplyTo = null,
            )
        }
        val initial = service.syncFolder(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            sinceUid = 0,
            knownUidValidity = null,
            limit = 40,
            includeFolders = false,
        )
        val uids = initial.messages.map { it.uid }
        assertEquals(3, uids.size)
        val removed = uids.take(2)

        val deleted = service.deleteMessages(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            uids = removed,
        )
        assertEquals(2, deleted)
        val after = service.syncFolder(
            connection = connection,
            password = PASSWORD,
            folderName = "INBOX",
            sinceUid = 0,
            knownUidValidity = null,
            limit = 40,
            includeFolders = false,
        )
        assertEquals(listOf(uids.last()), after.messages.map { it.uid })
        assertEquals(setOf(uids.last()), after.presentUids)
        assertEquals(0, service.deleteMessages(connection, PASSWORD, "INBOX", removed))
    }

    @Test
    fun sendsWithCcAndBccAndAppendsSentCopyWithoutDuplicate() = runBlocking {
        val messageId = service.sendMessage(
            connection = connection,
            password = PASSWORD,
            to = USER,
            subject = "Копия письма",
            body = "Текст с копией",
            inReplyTo = null,
            cc = USER,
            bcc = USER,
        )
        assertTrue(messageId.isNotBlank())
        assertTrue(greenMail.receivedMessages.isNotEmpty())

        service.ensureFolder(connection, PASSWORD, "Sent")
        val appended = service.appendSentCopy(
            connection = connection,
            password = PASSWORD,
            folderName = "Sent",
            to = USER,
            cc = USER,
            subject = "Копия письма",
            body = "Текст с копией",
            inReplyTo = null,
            messageId = messageId,
        )
        assertTrue(appended)
        val duplicate = service.appendSentCopy(
            connection = connection,
            password = PASSWORD,
            folderName = "Sent",
            to = USER,
            cc = USER,
            subject = "Копия письма",
            body = "Текст с копией",
            inReplyTo = null,
            messageId = messageId,
        )
        assertFalse(duplicate)
        val sent = service.syncFolder(
            connection = connection,
            password = PASSWORD,
            folderName = "Sent",
            sinceUid = 0,
            knownUidValidity = null,
            limit = 40,
            includeFolders = false,
        )
        assertEquals(1, sent.messages.size)
        assertEquals("Копия письма", sent.messages.single().subject)
    }

    companion object {
        private const val USER = "user@example.com"
        private const val PASSWORD = "app-password"
        private lateinit var greenMail: GreenMail

        @JvmStatic
        @BeforeClass
        fun startMailServers() {
            greenMail = GreenMail(arrayOf(ServerSetupTest.IMAPS, ServerSetupTest.SMTPS))
            greenMail.start()
            greenMail.setUser(USER, USER, PASSWORD)
        }

        @JvmStatic
        @AfterClass
        fun stopMailServers() {
            if (::greenMail.isInitialized) greenMail.stop()
        }
    }
}
