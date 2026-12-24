package ru.mailmind.app.notifications

import ru.mailmind.app.data.MessageEntity
import ru.mailmind.app.repository.AgentRepository

/** Какие новые письма показывать в уведомлении и как его озаглавить. */
object NotificationPolicy {
    fun select(messages: List<MessageEntity>, onlyImportant: Boolean): List<MessageEntity> =
        messages
            .filter { !it.isSeen }
            .filter { !onlyImportant || it.importance >= AgentRepository.IMPORTANT_THRESHOLD }
            .sortedByDescending { it.importance }

    fun title(count: Int, onlyImportant: Boolean): String = when {
        onlyImportant && count == 1 -> "Важное письмо"
        onlyImportant -> "Важных писем: $count"
        count == 1 -> "Новое письмо"
        else -> "Новых писем: $count"
    }
}
