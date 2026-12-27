package ru.mailmind.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.mailmind.app.data.FolderEntity
import ru.mailmind.app.model.FolderRole

class FolderTreeTest {
    private fun folder(
        name: String,
        role: FolderRole = FolderRole.CUSTOM,
        unread: Int = 0,
    ) = FolderEntity(
        accountId = 1,
        name = name,
        role = role.key,
        unreadCount = unread,
    )

    @Test
    fun showsInboxChildrenUnderIncomingAndKeepsServerHierarchy() {
        val rows = buildFolderTreeRows(
            folders = listOf(
                folder("INBOX", FolderRole.INBOX, unread = 2),
                folder("INBOX/Apple", unread = 1),
                folder("INBOX/MailMind", unread = 2),
                folder("INBOX/MailMind/Работа", unread = 3),
                folder("Отправленные", FolderRole.SENT),
                folder("Спам", FolderRole.SPAM),
                folder("Корзина", FolderRole.TRASH),
                folder("Junk"),
            ),
            separatorHint = '/',
        )

        assertEquals(
            listOf("Входящие", "Apple", "MailMind", "Работа", "Отправленные", "Спам", "Корзина", "Junk"),
            rows.map { it.label },
        )
        assertEquals(listOf(0, 1, 1, 2, 0, 0, 0, 0), rows.map { it.depth })
        assertTrue(rows.first { it.label == "MailMind" }.hasChildren)
        assertTrue(!rows.first { it.label == "Работа" }.hasChildren)
        assertEquals("Входящие › MailMind › Работа", rows.first { it.label == "Работа" }.pathLabel)
        assertEquals(5, rows.first { it.label == "MailMind" }.unreadTotal)
        assertEquals(8, rows.first { it.label == "Входящие" }.unreadTotal)
        // Вложенные папки не должны повторять системный заголовок «Входящие».
        assertEquals(1, rows.count { it.label == "Входящие" })
    }

    @Test
    fun infersPipeSeparatorWhenHintIsNotYetKnown() {
        val rows = buildFolderTreeRows(
            folders = listOf(
                folder("INBOX", FolderRole.INBOX),
                folder("INBOX|MailMind"),
                folder("INBOX|MailMind|Work"),
                folder("Other"),
            ),
            separatorHint = null,
        )

        assertEquals(listOf("Входящие", "MailMind", "Work", "Other"), rows.map { it.label })
        assertEquals(listOf(0, 1, 2, 0), rows.map { it.depth })
    }

    @Test
    fun hidesChildrenOfCollapsedFolderButKeepsItsRow() {
        val rows = buildFolderTreeRows(
            folders = listOf(
                folder("INBOX", FolderRole.INBOX),
                folder("INBOX/MailMind"),
                folder("INBOX/MailMind/Работа"),
                folder("INBOX/Apple"),
                folder("Отправленные", FolderRole.SENT),
            ),
            separatorHint = '/',
        )

        val collapsedInbox = visibleFolderRows(rows, setOf("INBOX")).map { it.label }
        assertEquals(listOf("Входящие", "Отправленные"), collapsedInbox)

        val collapsedMailMind = visibleFolderRows(rows, setOf("INBOX/MailMind")).map { it.label }
        assertEquals(listOf("Входящие", "Apple", "MailMind", "Отправленные"), collapsedMailMind)
    }
}
