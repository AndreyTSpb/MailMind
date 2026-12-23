package ru.mailmind.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.mailmind.app.model.ClassificationInput
import ru.mailmind.app.model.MailCategory

class LocalClassifierTest {
    private val classifier = LocalClassifier()

    private fun input(
        subject: String,
        body: String,
        from: String = "user@example.com",
        name: String = "Пользователь",
    ) = ClassificationInput(
        id = 1,
        fromName = name,
        fromAddress = from,
        subject = subject,
        bodyText = body,
        receivedAt = 1_700_000_000_000,
    )

    @Test
    fun newsletterIsPromoAndDoesNotNeedReply() {
        val result = classifier.classify(
            input(
                subject = "Скидка 30% только сегодня!",
                body = "Выгодное предложение. Отписаться можно по ссылке.",
                from = "news@shop.example",
                name = "Магазин",
            ),
        )
        assertEquals(MailCategory.PROMO, result.category)
        assertEquals(10, result.importance)
        assertFalse(result.needsReply)
    }

    @Test
    fun invoiceIsBillsAndKeepsHighImportance() {
        val result = classifier.classify(
            input(
                subject = "Счёт на оплату № 5",
                body = "Просим оплатить до 20 числа. Есть вопросы?",
                from = "buhgalter@company.example",
            ),
        )
        assertEquals(MailCategory.BILLS, result.category)
        assertTrue(result.importance >= 65)
        assertTrue(result.needsReply)
    }

    @Test
    fun noReplyVerificationCodeIsNotification() {
        val result = classifier.classify(
            input(
                subject = "Код подтверждения",
                body = "Ваш код: 1234. Никому его не сообщайте.",
                from = "no-reply@service.example",
            ),
        )
        assertEquals(MailCategory.NOTIFICATION, result.category)
        assertFalse(result.needsReply)
        assertTrue(result.importance in 50..60)
    }

    @Test
    fun workLetterIsClassifiedAsWork() {
        val result = classifier.classify(
            input(
                subject = "Встреча по проекту завтра",
                body = "Согласуйте документ, пожалуйста.",
                from = "colleague@company.example",
            ),
        )
        assertEquals(MailCategory.WORK, result.category)
        assertTrue(result.needsReply)
        assertTrue(result.importance >= 65)
    }

    @Test
    fun friendlyMessageIsPersonal() {
        val result = classifier.classify(
            input(
                subject = "Привет!",
                body = "Как дела? Давно не виделись.",
                from = "friend@example.org",
                name = "Маша",
            ),
        )
        assertEquals(MailCategory.PERSONAL, result.category)
        assertTrue(result.needsReply)
    }

    @Test
    fun obviousSpamIsSpamWithZeroImportance() {
        val result = classifier.classify(
            input(
                subject = "Выигрыш в лотерее!",
                body = "Получите приз прямо сейчас.",
                from = "unknown@spam.example",
            ),
        )
        assertEquals(MailCategory.SPAM, result.category)
        assertEquals(0, result.importance)
        assertFalse(result.needsReply)
    }

    @Test
    fun neutralMessageFallsBackToOther() {
        val result = classifier.classify(
            input(subject = "Информация", body = "Текст без признаков."),
        )
        assertEquals(MailCategory.OTHER, result.category)
        assertTrue(result.summary.isNotBlank())
        assertTrue(result.importance in 0..100)
    }

    @Test
    fun summaryUsesBodyWhenSubjectIsBlank() {
        val result = classifier.classify(
            input(subject = "", body = "Длинный текст письма без темы, который должен стать краткой сутью."),
        )
        assertTrue(result.summary.isNotBlank())
        assertTrue(result.summary.length <= 120)
        assertEquals(1, result.id)
    }
}
