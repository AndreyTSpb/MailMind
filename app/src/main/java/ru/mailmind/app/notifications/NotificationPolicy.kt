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

    /**
     * Проверяет, попадает ли локальное время [nowMinutes] в интервал тихих часов.
     * Интервал может переходить через полночь: 23:00–08:00. Если начало и конец
     * совпадают, тихие часы не действуют.
     */
    fun isQuietNow(nowMinutes: Int, startMinutes: Int, endMinutes: Int): Boolean {
        val now = Math.floorMod(nowMinutes, MINUTES_PER_DAY)
        val start = Math.floorMod(startMinutes, MINUTES_PER_DAY)
        val end = Math.floorMod(endMinutes, MINUTES_PER_DAY)
        if (start == end) return false
        return if (start < end) {
            now >= start && now < end
        } else {
            now >= start || now < end
        }
    }

    /**
     * Полная политика показа для одного ящика: глобальные/ящиковые переключатели,
     * тихие часы и фильтр «только важные» применяются до формирования уведомления.
     */
    fun shouldNotify(
        messages: List<MessageEntity>,
        onlyImportant: Boolean,
        accountEnabled: Boolean,
        quietHoursEnabled: Boolean,
        nowMinutes: Int,
        quietStartMinutes: Int,
        quietEndMinutes: Int,
    ): List<MessageEntity> {
        if (!accountEnabled) return emptyList()
        if (quietHoursEnabled && isQuietNow(nowMinutes, quietStartMinutes, quietEndMinutes)) {
            return emptyList()
        }
        return select(messages, onlyImportant)
    }

    private const val MINUTES_PER_DAY = 24 * 60
}
