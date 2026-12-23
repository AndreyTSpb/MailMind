package ru.mailmind.app.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.mailmind.app.model.ClassificationInput

class AiPromptsTest {
    private val message = ClassificationInput(
        id = 42,
        fromName = "Иван",
        fromAddress = "ivan@example.com",
        subject = "Отчёт за квартал",
        bodyText = "СЕКРЕТНЫЙ_ТЕКСТ_ПИСЬМА",
        receivedAt = 1_700_000_000_000,
    )

    @Test
    fun systemPromptContainsCategoriesAndCustomRules() {
        val prompt = AiPrompts.system("Письма от банка — в счета")
        assertTrue(prompt.contains("work"))
        assertTrue(prompt.contains("Письма от банка — в счета"))
        assertTrue(prompt.contains("недоверенные"))
    }

    @Test
    fun bodyIsIncludedOnlyWhenSendBodiesIsTrue() {
        val withBody = AiPrompts.user(listOf(message), sendBodies = true)
        val withoutBody = AiPrompts.user(listOf(message), sendBodies = false)
        assertTrue(withBody.contains("СЕКРЕТНЫЙ_ТЕКСТ_ПИСЬМА"))
        assertFalse(withoutBody.contains("СЕКРЕТНЫЙ_ТЕКСТ_ПИСЬМА"))
        assertTrue(withoutBody.contains("Отчёт за квартал"))
        assertTrue(withoutBody.contains("\"id\":42"))
    }

    @Test
    fun blankSubjectIsReplaced() {
        val prompt = AiPrompts.user(
            listOf(message.copy(subject = "", fromName = "", fromAddress = "unknown@example.com")),
            sendBodies = false,
        )
        assertTrue(prompt.contains("(без темы)"))
        assertTrue(prompt.contains("unknown@example.com"))
    }
}
