package ru.mailmind.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderNamesTest {
    @Test
    fun yandexUsesShortAsciiFolderNames() {
        val yandexNames = MailCategory.entries.map { it.aiFolderNameFor(MailProvider.YANDEX) }
        assertEquals(7, yandexNames.toSet().size)
        assertTrue(yandexNames.all { name -> name.length <= 17 && name.all { it.code < 128 } })
        assertEquals("MailMind-Work", MailCategory.WORK.aiFolderNameFor(MailProvider.YANDEX))
        assertEquals("MailMind-Promo", MailCategory.PROMO.aiFolderNameFor(MailProvider.YANDEX))
        assertEquals("MailMind-Notify", MailCategory.NOTIFICATION.aiFolderNameFor(MailProvider.YANDEX))
    }

    @Test
    fun otherProvidersKeepHumanReadableFolderNames() {
        assertEquals("MailMind — Работа", MailCategory.WORK.aiFolderNameFor(MailProvider.MAIL_RU))
        assertEquals("MailMind — Работа", MailCategory.WORK.aiFolderNameFor(MailProvider.GMAIL))
        assertNotEquals(
            MailCategory.WORK.aiFolderNameFor(MailProvider.YANDEX),
            MailCategory.WORK.aiFolderNameFor(MailProvider.MAIL_RU),
        )
    }

    @Test
    fun mailMindChildrenLiveInsideInboxAndUseSafeNames() {
        assertEquals(
            "INBOX/MailMind/Work",
            FolderSortTargets.mailMindPath(MailProvider.YANDEX, MailCategory.WORK, "/"),
        )
        assertEquals(
            "INBOX/MailMind/Работа",
            FolderSortTargets.mailMindPath(MailProvider.MAIL_RU, MailCategory.WORK, "/"),
        )
        assertEquals("Рассылки", MailCategory.PROMO.mailMindChildNameFor(MailProvider.MAIL_RU))
        assertEquals(
            "INBOX|MailMind|Bills",
            FolderSortTargets.mailMindPath(MailProvider.YANDEX, MailCategory.BILLS, "|"),
        )
        val yandexChildren = MailCategory.entries
            .filter { it != MailCategory.SPAM }
            .map { it.mailMindChildNameFor(MailProvider.YANDEX) }
        assertTrue(yandexChildren.all { it.all { char -> char.code < 128 } })
        assertEquals(6, yandexChildren.toSet().size)
    }
}
