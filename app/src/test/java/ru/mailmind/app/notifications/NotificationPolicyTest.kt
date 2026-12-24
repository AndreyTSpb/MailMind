package ru.mailmind.app.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.mailmind.app.data.MessageEntity

class NotificationPolicyTest {
    private fun message(
        id: Long,
        importance: Int,
        seen: Boolean = false,
        subject: String = "Тема $id",
    ) = MessageEntity(
        id = id,
        accountId = 1,
        folder = "INBOX",
        uid = id,
        messageId = "<$id@example.com>",
        subject = subject,
        importance = importance,
        isSeen = seen,
    )

    @Test
    fun allNewModeIncludesEveryUnseenMessageEvenWithLowImportance() {
        val selected = NotificationPolicy.select(
            listOf(
                message(1, importance = 10),
                message(2, importance = 95),
                message(3, importance = 80, seen = true),
            ),
            onlyImportant = false,
        )
        assertEquals(listOf(2L, 1L), selected.map { it.id })
    }

    @Test
    fun importantOnlyModeRequiresThreshold() {
        val selected = NotificationPolicy.select(
            listOf(
                message(1, importance = 10),
                message(2, importance = 69),
                message(3, importance = 70),
                message(4, importance = 95, seen = true),
            ),
            onlyImportant = true,
        )
        assertEquals(listOf(3L), selected.map { it.id })
    }

    @Test
    fun titleDistinguishesSingleAndMultipleMessages() {
        assertEquals("Новое письмо", NotificationPolicy.title(1, onlyImportant = false))
        assertEquals("Новых писем: 3", NotificationPolicy.title(3, onlyImportant = false))
        assertEquals("Важное письмо", NotificationPolicy.title(1, onlyImportant = true))
        assertEquals("Важных писем: 2", NotificationPolicy.title(2, onlyImportant = true))
        assertTrue(NotificationPolicy.select(emptyList(), onlyImportant = false).isEmpty())
    }
}
