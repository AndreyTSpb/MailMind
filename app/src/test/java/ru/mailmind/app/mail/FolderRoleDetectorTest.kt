package ru.mailmind.app.mail

import org.junit.Assert.assertEquals
import org.junit.Test
import ru.mailmind.app.model.FolderRole

class FolderRoleDetectorTest {
    private fun candidate(name: String, vararg attributes: String) =
        FolderRoleCandidate(name, attributes.toList())

    @Test
    fun assignsOnlyOneSpamAndPrefersLocalizedSystemFolder() {
        val roles = FolderRoleDetector.assign(
            folders = listOf(
                candidate("INBOX"),
                candidate("INBOX/Apple"),
                candidate("Спам", "\\Junk", "\\HasNoChildren"),
                candidate("Junk", "\\Junk", "\\HasNoChildren"),
                candidate("INBOX/Спам"),
            ),
            separator = '/',
        )

        assertEquals(FolderRole.INBOX, roles["INBOX"])
        assertEquals(FolderRole.SPAM, roles["Спам"])
        assertEquals(FolderRole.CUSTOM, roles["Junk"])
        assertEquals(FolderRole.CUSTOM, roles["INBOX/Спам"])
        assertEquals(FolderRole.CUSTOM, roles["INBOX/Apple"])
        assertEquals(1, roles.values.count { it == FolderRole.SPAM })
    }

    @Test
    fun nestedLookalikesDoNotBecomeSystemFolders() {
        val roles = FolderRoleDetector.assign(
            folders = listOf(
                candidate("INBOX"),
                candidate("INBOX/Архив"),
                candidate("Архив"),
                candidate("Отправленные"),
                candidate("INBOX/Отправленные"),
                candidate("Черновики"),
                candidate("Корзина"),
                candidate("INBOX/Спам"),
            ),
            separator = '/',
        )

        assertEquals(FolderRole.ARCHIVE, roles["Архив"])
        assertEquals(FolderRole.CUSTOM, roles["INBOX/Архив"])
        assertEquals(FolderRole.SENT, roles["Отправленные"])
        assertEquals(FolderRole.CUSTOM, roles["INBOX/Отправленные"])
        assertEquals(FolderRole.DRAFTS, roles["Черновики"])
        assertEquals(FolderRole.TRASH, roles["Корзина"])
        assertEquals(FolderRole.CUSTOM, roles["INBOX/Спам"])
    }

    @Test
    fun specialUseAttributesWinOverNestedNames() {
        val roles = FolderRoleDetector.assign(
            folders = listOf(
                candidate("INBOX"),
                candidate("[Gmail]/Sent Mail", "\\Sent"),
                candidate("[Gmail]/Spam", "\\Junk"),
                candidate("INBOX/Sent"),
                candidate("INBOX/Spam"),
            ),
            separator = '/',
        )

        assertEquals(FolderRole.SENT, roles["[Gmail]/Sent Mail"])
        assertEquals(FolderRole.SPAM, roles["[Gmail]/Spam"])
        assertEquals(FolderRole.CUSTOM, roles["INBOX/Sent"])
        assertEquals(FolderRole.CUSTOM, roles["INBOX/Spam"])
        assertEquals(1, roles.values.count { it == FolderRole.SENT })
        assertEquals(1, roles.values.count { it == FolderRole.SPAM })
    }

    @Test
    fun worksWithServerSeparatorOtherThanSlash() {
        val roles = FolderRoleDetector.assign(
            folders = listOf(
                candidate("INBOX"),
                candidate("INBOX|MailMind|Work"),
                candidate("INBOX|Спам"),
                candidate("Junk", "\\Junk"),
            ),
            separator = '|',
        )

        assertEquals(FolderRole.INBOX, roles["INBOX"])
        assertEquals(FolderRole.SPAM, roles["Junk"])
        assertEquals(FolderRole.CUSTOM, roles["INBOX|MailMind|Work"])
        assertEquals(FolderRole.CUSTOM, roles["INBOX|Спам"])
    }
}
