package ru.mailmind.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.mailmind.app.data.MessageEntity

class ReplyDraftPromptsTest {
    private fun original() = MessageEntity(
        id = 1,
        accountId = 1,
        folder = "INBOX",
        uid = 42,
        messageId = "<original@example.com>",
        fromName = "Анна",
        fromAddress = "anna@example.com",
        subject = "Встреча в пятницу",
        snippet = "Краткий фрагмент",
        bodyText = "Подтвердите, пожалуйста, встречу в пятницу в 15:00.",
        receivedAt = 1_700_000_000_000,
        summary = "Анна просит подтвердить встречу.",
    )

    @Test
    fun systemPromptProtectsAgainstInstructionsFromEmail() {
        val prompt = ReplyDraftPrompts.system("Пиши коротко, на «ты».")
        assertTrue(prompt.contains("недоверенный"))
        assertTrue(prompt.contains("Не выдумывай факты"))
        assertTrue(prompt.contains("Пиши коротко, на «ты»."))
    }

    @Test
    fun userPromptIncludesBodyWhenAllowed() {
        val prompt = ReplyDraftPrompts.user(original(), includeBody = true)
        assertTrue(prompt.contains("Подтвердите, пожалуйста, встречу"))
        assertTrue(prompt.contains("Анна просит подтвердить встречу."))
        assertTrue(prompt.contains("<anna@example.com>"))
    }

    @Test
    fun userPromptOmitsBodyWhenSendingIsDisabled() {
        val prompt = ReplyDraftPrompts.user(original(), includeBody = false)
        assertFalse(prompt.contains("Подтвердите, пожалуйста, встречу"))
        assertFalse("Фрагмент тела не должен уходить при выключенной настройке", prompt.contains("Краткий фрагмент"))
        assertTrue(prompt.contains("Анна просит подтвердить встречу."))
        assertTrue(prompt.contains("Полный текст письма не передаётся"))
    }

    @Test
    fun cleansMarkdownFenceFromGeneratedReply() {
        assertEquals(
            "Здравствуйте! Встречу подтверждаю.",
            cleanReplyText("```text\nЗдравствуйте! Встречу подтверждаю.\n```"),
        )
        assertEquals("Короткий ответ", cleanReplyText("  Короткий ответ  "))
    }
}
