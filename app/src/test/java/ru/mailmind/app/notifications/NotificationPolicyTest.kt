package ru.mailmind.app.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun quietHoursWithinOneDayRespectStartAndEndBoundaries() {
        val start = 9 * 60
        val end = 18 * 60
        assertFalse(NotificationPolicy.isQuietNow(8 * 60 + 59, start, end))
        assertTrue(NotificationPolicy.isQuietNow(9 * 60, start, end))
        assertTrue(NotificationPolicy.isQuietNow(17 * 60 + 59, start, end))
        assertFalse(NotificationPolicy.isQuietNow(18 * 60, start, end))
        assertFalse(NotificationPolicy.isQuietNow(7 * 60, start, end))
    }

    @Test
    fun quietHoursCanCrossMidnight() {
        val start = 23 * 60
        val end = 8 * 60
        assertTrue(NotificationPolicy.isQuietNow(23 * 60, start, end))
        assertTrue(NotificationPolicy.isQuietNow(0, start, end))
        assertTrue(NotificationPolicy.isQuietNow(7 * 60 + 59, start, end))
        assertFalse(NotificationPolicy.isQuietNow(8 * 60, start, end))
        assertFalse(NotificationPolicy.isQuietNow(22 * 60 + 59, start, end))
    }

    @Test
    fun equalQuietBoundsDoNotSilenceNotifications() {
        assertFalse(NotificationPolicy.isQuietNow(12 * 60, 100, 100))
        assertFalse(NotificationPolicy.isQuietNow(100, 100, 100))
    }

    @Test
    fun shouldNotifyRespectsAccountSwitchAndQuietHours() {
        val messages = listOf(message(1, importance = 10), message(2, importance = 90))
        assertTrue(
            NotificationPolicy.shouldNotify(
                messages = messages,
                onlyImportant = false,
                accountEnabled = false,
                quietHoursEnabled = false,
                nowMinutes = 12 * 60,
                quietStartMinutes = 23 * 60,
                quietEndMinutes = 8 * 60,
            ).isEmpty(),
        )
        assertTrue(
            NotificationPolicy.shouldNotify(
                messages = messages,
                onlyImportant = false,
                accountEnabled = true,
                quietHoursEnabled = true,
                nowMinutes = 23 * 60 + 30,
                quietStartMinutes = 23 * 60,
                quietEndMinutes = 8 * 60,
            ).isEmpty(),
        )
        assertEquals(
            listOf(2L, 1L),
            NotificationPolicy.shouldNotify(
                messages = messages,
                onlyImportant = false,
                accountEnabled = true,
                quietHoursEnabled = true,
                nowMinutes = 12 * 60,
                quietStartMinutes = 23 * 60,
                quietEndMinutes = 8 * 60,
            ).map { it.id },
        )
        assertEquals(
            listOf(2L),
            NotificationPolicy.shouldNotify(
                messages = messages,
                onlyImportant = true,
                accountEnabled = true,
                quietHoursEnabled = false,
                nowMinutes = 23 * 60 + 30,
                quietStartMinutes = 23 * 60,
                quietEndMinutes = 8 * 60,
            ).map { it.id },
        )
    }
}
