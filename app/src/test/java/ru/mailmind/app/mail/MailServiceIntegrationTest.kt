package ru.mailmind.app.mail

import com.icegreen.greenmail.util.GreenMail
import com.icegreen.greenmail.util.ServerSetupTest
import kotlinx.coroutines.runBlocking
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
