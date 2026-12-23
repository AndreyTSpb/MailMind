package ru.mailmind.app.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.mailmind.app.model.ConnectionSecurity
import ru.mailmind.app.model.MailProvider

class ProviderCatalogTest {
    @Test
    fun detectsProvidersByDomain() {
        assertEquals(MailProvider.MAIL_RU, ProviderCatalog.detectProvider("user@mail.ru"))
        assertEquals(MailProvider.MAIL_RU, ProviderCatalog.detectProvider("user@inbox.ru"))
        assertEquals(MailProvider.GMAIL, ProviderCatalog.detectProvider("user@gmail.com"))
        assertEquals(MailProvider.GMAIL, ProviderCatalog.detectProvider("user@googlemail.com"))
        assertEquals(MailProvider.YANDEX, ProviderCatalog.detectProvider("user@yandex.ru"))
        assertEquals(MailProvider.YANDEX, ProviderCatalog.detectProvider("user@ya.ru"))
        assertEquals(MailProvider.OTHER, ProviderCatalog.detectProvider("user@company.example"))
        assertEquals(MailProvider.OTHER, ProviderCatalog.detectProvider("not-an-email"))
    }

    @Test
    fun presetsUseExpectedServers() {
        val mailRu = ProviderCatalog.preset(MailProvider.MAIL_RU)!!
        assertEquals("imap.mail.ru", mailRu.imapHost)
        assertEquals(993, mailRu.imapPort)
        assertEquals("smtp.mail.ru", mailRu.smtpHost)
        assertEquals(465, mailRu.smtpPort)
        assertEquals(ConnectionSecurity.SSL_TLS, mailRu.security)

        val gmail = ProviderCatalog.preset(MailProvider.GMAIL)!!
        assertEquals("imap.gmail.com", gmail.imapHost)
        assertEquals("smtp.gmail.com", gmail.smtpHost)

        val yandex = ProviderCatalog.preset(MailProvider.YANDEX)!!
        assertEquals("imap.yandex.ru", yandex.imapHost)
        assertEquals("smtp.yandex.ru", yandex.smtpHost)
        assertEquals(null, ProviderCatalog.preset(MailProvider.OTHER))
    }

    @Test
    fun hintsMentionAppPasswords() {
        assertTrue(ProviderCatalog.hint(MailProvider.MAIL_RU).instruction.contains("внешнего приложения"))
        assertNotNull(ProviderCatalog.hint(MailProvider.GMAIL).appPasswordUrl)
        assertNotNull(ProviderCatalog.hint(MailProvider.YANDEX).appPasswordUrl)
        assertTrue(ProviderCatalog.hint(MailProvider.OTHER).helpUrl.isEmpty())
    }

    @Test
    fun connectionForFillsDisplayNameAndTrimsHosts() {
        val connection = ProviderCatalog.connectionFor(
            email = " user@example.com ",
            displayName = "  ",
            provider = MailProvider.OTHER,
            imapHost = " imap.example.com ",
            imapPort = 993,
            imapSecurity = ConnectionSecurity.SSL_TLS,
            smtpHost = " smtp.example.com ",
            smtpPort = 465,
            smtpSecurity = ConnectionSecurity.SSL_TLS,
        )
        assertEquals("user@example.com", connection.email)
        assertEquals("user", connection.displayName)
        assertEquals("imap.example.com", connection.imapHost)
        assertEquals("smtp.example.com", connection.smtpHost)
    }
}
