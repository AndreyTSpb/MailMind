package ru.mailmind.app.model

enum class MailProvider(val title: String, val domains: List<String>) {
    MAIL_RU(
        title = "Mail.ru",
        domains = listOf("mail.ru", "inbox.ru", "list.ru", "bk.ru", "internet.ru"),
    ),
    GMAIL(
        title = "Gmail",
        domains = listOf("gmail.com", "googlemail.com"),
    ),
    YANDEX(
        title = "Яндекс Почта",
        domains = listOf("yandex.ru", "yandex.com", "yandex.net", "ya.ru"),
    ),
    OTHER(
        title = "Другой IMAP",
        domains = emptyList(),
    ),
}

enum class ConnectionSecurity(val title: String) {
    SSL_TLS("SSL/TLS"),
    STARTTLS("STARTTLS"),
}

enum class FolderRole(val key: String, val title: String) {
    INBOX("INBOX", "Входящие"),
    SENT("SENT", "Отправленные"),
    DRAFTS("DRAFTS", "Черновики"),
    ARCHIVE("ARCHIVE", "Архив"),
    SPAM("SPAM", "Спам"),
    TRASH("TRASH", "Корзина"),
    CUSTOM("CUSTOM", "Папка");

    companion object {
        fun fromKey(key: String?): FolderRole =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: CUSTOM
    }
}

/** Категории намеренно совпадают с категориями существующего MailSorter. */
enum class MailCategory(
    val key: String,
    val title: String,
    val aiFolderName: String,
) {
    WORK("work", "Работа", "MailMind — Работа"),
    PERSONAL("personal", "Личное", "MailMind — Личное"),
    BILLS("bills", "Счета", "MailMind — Счета"),
    PROMO("promo", "Рассылка", "MailMind — Рассылки"),
    NOTIFICATION("notification", "Уведомления", "MailMind — Уведомления"),
    SPAM("spam", "Спам", "MailMind — Спам"),
    OTHER("other", "Другое", "MailMind — Другое");

    companion object {
        fun fromKey(key: String?): MailCategory? =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) }

        /** Принимает как машинные ключи, так и русские названия из старых промптов. */
        fun fromAiValue(value: String?): MailCategory? {
            val normalized = value?.trim()?.lowercase()?.replace('ё', 'е') ?: return null
            return when (normalized) {
                "work", "работа", "рабочее" -> WORK
                "personal", "личное", "личный" -> PERSONAL
                "bills", "счета", "счёт", "счет", "финансы", "платежи" -> BILLS
                "promo", "рассылка", "реклама", "маркетинг", "newsletter" -> PROMO
                "notification", "уведомление", "уведомления", "сервис" -> NOTIFICATION
                "spam", "спам" -> SPAM
                "other", "другое", "другое/без категории" -> OTHER
                else -> null
            }
        }
    }
}

data class AccountConnection(
    val email: String,
    val displayName: String,
    val provider: MailProvider,
    val imapHost: String,
    val imapPort: Int,
    val imapSecurity: ConnectionSecurity,
    val smtpHost: String,
    val smtpPort: Int,
    val smtpSecurity: ConnectionSecurity,
)

data class ClassificationInput(
    val id: Long,
    val fromName: String,
    val fromAddress: String,
    val subject: String,
    val bodyText: String,
    val receivedAt: Long,
)

data class ClassificationResult(
    val id: Long,
    val importance: Int,
    val category: MailCategory,
    val needsReply: Boolean,
    val summary: String,
    val reason: String,
    val confidence: Double,
)

enum class AiBackend {
    /** Любой OpenAI-совместимый сервис с постоянным Bearer-ключом. */
    OPENAI_COMPATIBLE,
    /** GigaChat: ключ авторизации обменивается на OAuth access token. */
    GIGACHAT,
    /** llama.cpp, Ollama, LM Studio или другой сервер в локальной сети. */
    LOCAL,
}

data class AiConfig(
    val baseUrl: String,
    val model: String,
    val apiKey: String,
    val sendBodies: Boolean,
    val instructions: String,
    val backend: AiBackend = AiBackend.OPENAI_COMPATIBLE,
    val gigaScope: String = "GIGACHAT_API_PERS",
)

/**
 * Яндекс IMAP плохо принимает длинные имена папок (особенно с кириллицей и тире),
 * поэтому для него используются короткие ASCII-имена. Остальные сервисы сохраняют
 * привычные русские названия.
 */
fun MailCategory.aiFolderNameFor(provider: MailProvider): String = when {
    provider != MailProvider.YANDEX -> aiFolderName
    this == MailCategory.WORK -> "MailMind-Work"
    this == MailCategory.PERSONAL -> "MailMind-Personal"
    this == MailCategory.BILLS -> "MailMind-Bills"
    this == MailCategory.PROMO -> "MailMind-Promo"
    this == MailCategory.NOTIFICATION -> "MailMind-Notify"
    this == MailCategory.SPAM -> "MailMind-Spam"
    else -> "MailMind-Other"
}

/** Имя дочерней папки внутри INBOX/MailMind. Для Яндекса — короткое ASCII. */
fun MailCategory.mailMindChildNameFor(provider: MailProvider): String = when (provider) {
    MailProvider.YANDEX -> when (this) {
        MailCategory.WORK -> "Work"
        MailCategory.PERSONAL -> "Personal"
        MailCategory.BILLS -> "Bills"
        MailCategory.PROMO -> "Promo"
        MailCategory.NOTIFICATION -> "Notify"
        MailCategory.OTHER -> "Other"
        MailCategory.SPAM -> "Spam"
    }
    else -> when (this) {
        MailCategory.PROMO -> "Рассылки"
        else -> title
    }
}

/** Значения настройки «куда складывать категорию». */
object FolderSortTargets {
    const val NONE = "__none__"
    const val MAILMIND = "__mailmind__"
    const val MAILMIND_PARENT = "MailMind"

    fun isServiceValue(target: String?): Boolean = target == NONE || target == MAILMIND

    fun mailMindParentPath(separator: String): String =
        "INBOX$separator$MAILMIND_PARENT"

    fun mailMindPath(provider: MailProvider, category: MailCategory, separator: String): String =
        mailMindParentPath(separator) + separator + category.mailMindChildNameFor(provider)
}

fun String.toMailProvider(): MailProvider {
    val domain = substringAfterLast('@', "").lowercase()
    return MailProvider.entries.firstOrNull { it.domains.any { d -> domain == d || domain.endsWith(".$d") } }
        ?: MailProvider.OTHER
}
