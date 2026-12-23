package ru.mailmind.app.ai

import ru.mailmind.app.mail.TextProcessing
import ru.mailmind.app.model.ClassificationInput
import ru.mailmind.app.model.ClassificationResult
import ru.mailmind.app.model.MailCategory
import java.util.Locale

/**
 * Бесплатный офлайн-классификатор. Это не языковая модель: он нужен, чтобы
 * приложение оставалось полезным до настройки ИИ и не отправляло письма в облако.
 */
class LocalClassifier {
    fun classify(input: ClassificationInput): ClassificationResult {
        val subject = input.subject.trim()
        val from = input.fromAddress.trim().lowercase(Locale.ROOT)
        val localPart = from.substringBefore('@')
        val text = normalizeForMatch("$subject\n${input.bodyText}")
        val automated = AUTOMATED_LOCAL_PART.matches(localPart)
        val needsReply = detectNeedsReply(text) && !automated

        val summary = subject.ifBlank {
            TextProcessing.makeSnippet(input.bodyText, "Письмо без темы", 120)
        }.take(120).ifBlank { "Письмо без темы" }

        val (category, importance, reason, confidence) = when {
            containsAny(text, SPAM_WORDS) -> Classification(
                MailCategory.SPAM,
                0,
                "Похоже на спам: найдены характерные слова.",
                0.55,
            )

            hasPromoSignal(from, localPart, text) -> Classification(
                MailCategory.PROMO,
                10,
                "Признаки рассылки или рекламного предложения.",
                0.6,
            )

            containsAny(text, BILL_WORDS) -> {
                val urgent = containsAny(text, URGENT_WORDS)
                Classification(
                    MailCategory.BILLS,
                    clamp(65 + (if (urgent) 15 else 0) + (if (needsReply) 5 else 0)),
                    "Найдены слова о счёте, оплате или задолженности.",
                    0.55,
                )
            }

            automated || containsAny(text, NOTIFICATION_WORDS) -> {
                val security = containsAny(text, SECURITY_WORDS)
                Classification(
                    MailCategory.NOTIFICATION,
                    clamp(35 + if (security) 20 else 0),
                    "Автоматическое уведомление сервиса.",
                    0.55,
                )
            }

            containsAny(text, WORK_WORDS) -> {
                val urgent = containsAny(text, URGENT_WORDS)
                Classification(
                    MailCategory.WORK,
                    clamp(55 + (if (urgent) 10 else 0) + (if (needsReply) 10 else 0)),
                    "Рабочая лексика: проект, встреча, задача или документы.",
                    0.5,
                )
            }

            containsAny(text, PERSONAL_WORDS) || (needsReply && !automated) -> {
                Classification(
                    MailCategory.PERSONAL,
                    55 + if (needsReply) 10 else 0,
                    "Похоже на личное письмо от человека.",
                    0.5,
                )
            }

            else -> Classification(
                MailCategory.OTHER,
                40,
                "Недостаточно признаков для точной категории.",
                0.35,
            )
        }

        return ClassificationResult(
            id = input.id,
            importance = clamp(importance),
            category = category,
            needsReply = needsReply,
            summary = summary,
            reason = reason,
            confidence = confidence,
        )
    }

    private data class Classification(
        val category: MailCategory,
        val importance: Int,
        val reason: String,
        val confidence: Double,
    )

    private fun hasPromoSignal(from: String, localPart: String, text: String): Boolean {
        if (containsAny(text, PROMO_WORDS)) return true
        if (SPECIAL_MARKETING_LOCAL.matches(localPart)) return true
        val domain = from.substringAfter('@', "")
        return PROMO_DOMAIN_MARKERS.any { marker -> domain.contains(marker) || localPart.contains(marker) }
    }

    private fun detectNeedsReply(text: String): Boolean {
        if (containsAny(text, REPLY_WORDS)) return true
        if (!text.contains('?')) return false
        // Вопрос в рекламном письме («Хотите скидку?») не требует ответа.
        return !containsAny(text, PROMO_WORDS) && !containsAny(text, SPAM_WORDS)
    }

    private fun containsAny(text: String, words: List<String>): Boolean = words.any { text.contains(it) }

    private fun normalizeForMatch(value: String): String =
        value.lowercase(Locale.ROOT).replace('ё', 'е').replace('Ё', 'е')

    private fun clamp(value: Int): Int = value.coerceIn(0, 100)

    private companion object {
        val AUTOMATED_LOCAL_PART = Regex(
            "^(no-?reply|do-?not-?reply|mailer-daemon|postmaster|bounces?|notifications?|robot|auto-?reply)([+._-].*)?$",
        )
        val SPECIAL_MARKETING_LOCAL = Regex("^(news|newsletter|promo|marketing|digest|deals?)([+._-].*)?$")
        val PROMO_DOMAIN_MARKERS = listOf("news", "promo", "marketing", "mailmarketing")

        val SPAM_WORDS = listOf(
            "выигрыш", "выиграли", "лотере", "казино", "криптовалют", "пассивный доход",
            "заработок в интернете", "viagra", "ставки на спорт", "ваш приз", "получить приз",
        )
        val PROMO_WORDS = listOf(
            "скидк", "распродаж", "акци", "промокод", "купон", "выгодн", "только сегодня",
            "новинк", "подборк", "дайджест", "рассылк", "отписаться", "unsubscribe",
            "special offer", "discount", "newsletter", "маркетинг", "бесплатная доставка",
        )
        val BILL_WORDS = listOf(
            "счет на оплату", "счёт на оплату", "счет ", "счёт ", "оплат", "квитанц", "штраф",
            "задолженност", "платеж", "платёж", "invoice", "payment", "receipt", "statement",
            "банковская выписка", "баланс",
        )
        val NOTIFICATION_WORDS = listOf(
            "код подтверждения", "подтвердите", "подтверждение", "ваш заказ", "статус заказа",
            "заказ №", "уведомлен", "напоминаем", "напоминание", "сброс пароля", "новый вход",
            "регистрац", "доставлен", "трек-номер", "verification code",
        )
        val SECURITY_WORDS = listOf(
            "код подтверждения", "код для входа", "пароль", "безопасност", "новый вход",
            "двухфактор", "verification code", "password",
        )
        val WORK_WORDS = listOf(
            "проект", "встреч", "совещан", "договор", "заказчик", "отчет", "отчёт", "презентац",
            "задача", "дедлайн", "созвон", "коллег", "офис", "конференц", "интервью", "вакансия",
            "резюме", "документ", "согласован", "коммерческое предложение", "акт сверки",
        )
        val PERSONAL_WORDS = listOf(
            "привет", "здравствуй", "добрый день", "доброе утро", "добрый вечер", "как дела",
            "поздравля", "с днем рождения", "с днём рождения", "семья", "друг", "подруга",
            "надеюсь, у тебя", "как ты",
        )
        val URGENT_WORDS = listOf(
            "срочно", "сегодня", "до конца дня", "дедлайн", "просроч", "как можно скорее", "asap",
        )
        val REPLY_WORDS = listOf(
            "ответь", "ответьте", "подтверди", "подтвердите", "согласуй", "согласуйте",
            "перезвони", "нужен ответ", "жду ответ",
        )
    }
}
