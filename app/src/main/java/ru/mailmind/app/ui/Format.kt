package ru.mailmind.app.ui

import androidx.compose.ui.graphics.Color
import ru.mailmind.app.data.FolderEntity
import ru.mailmind.app.data.MessageEntity
import ru.mailmind.app.model.FolderRole
import ru.mailmind.app.model.MailCategory
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val RU: Locale = Locale.forLanguageTag("ru-RU")
private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm", RU)
private val dayFormatter = DateTimeFormatter.ofPattern("d MMM", RU)
private val fullFormatter = DateTimeFormatter.ofPattern("d MMMM yyyy, HH:mm", RU)
private val shortDateFormatter = DateTimeFormatter.ofPattern("dd.MM.yy", RU)

fun formatMailDate(epochMillis: Long): String {
    if (epochMillis <= 0) return ""
    val zone = ZoneId.systemDefault()
    val dateTime = Instant.ofEpochMilli(epochMillis).atZone(zone)
    val now = ZonedDateTime.now(zone)
    return when {
        dateTime.toLocalDate() == now.toLocalDate() -> timeFormatter.format(dateTime)
        dateTime.year == now.year -> dayFormatter.format(dateTime)
        else -> shortDateFormatter.format(dateTime)
    }
}

fun formatFullDate(epochMillis: Long): String {
    if (epochMillis <= 0) return ""
    return fullFormatter.format(Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()))
}

fun formatLastSync(epochMillis: Long?): String =
    if (epochMillis == null) "ещё не синхронизировался" else formatMailDate(epochMillis)

fun folderDisplayName(name: String, role: FolderRole): String =
    if (role == FolderRole.CUSTOM) name else role.title

fun folderDisplayName(folder: FolderEntity): String = folderDisplayName(folder.name, folder.roleEnum)

fun messageSenderLabel(message: MessageEntity): String =
    message.fromName.ifBlank { message.fromAddress }.ifBlank { "Неизвестный отправитель" }

fun categoryColor(category: MailCategory): Color = when (category) {
    MailCategory.WORK -> Color(0xFF1D4ED8)
    MailCategory.PERSONAL -> Color(0xFFBE185D)
    MailCategory.BILLS -> Color(0xFF047857)
    MailCategory.PROMO -> Color(0xFFC2410C)
    MailCategory.NOTIFICATION -> Color(0xFF0F766E)
    MailCategory.SPAM -> Color(0xFFB91C1C)
    MailCategory.OTHER -> Color(0xFF475569)
}

fun importanceLabel(importance: Int): String = when {
    importance >= 80 -> "Очень важно"
    importance >= AgentThreshold -> "Важно"
    importance >= 50 -> "Средняя важность"
    else -> "Низкая важность"
}

private const val AgentThreshold = 70
