package ru.mailmind.app.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import ru.mailmind.app.R
import ru.mailmind.app.data.MessageEntity

class MailNotifier(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Новые письма",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Уведомления о новых письмах MailMind."
        }
        manager.createNotificationChannel(channel)
    }

    /**
     * По умолчанию уведомляет о каждом новом непрочитанном письме. Режим
     * onlyImportant оставляет только письма с оценкой важности ИИ не ниже 70.
     */
    fun notifyNewMessages(
        messages: List<MessageEntity>,
        onlyImportant: Boolean,
        grouped: Boolean = true,
        accountId: Long = 0L,
        accountName: String? = null,
    ) {
        val fresh = NotificationPolicy.select(messages, onlyImportant)
        if (fresh.isEmpty()) return
        if (notificationProblem() != null) return
        if (grouped) {
            showGrouped(fresh, onlyImportant, accountId, accountName)
        } else {
            fresh.forEach { message -> showIndividual(message, accountName) }
        }
    }

    private fun showGrouped(
        fresh: List<MessageEntity>,
        onlyImportant: Boolean,
        accountId: Long,
        accountName: String?,
    ) {
        val lines = fresh.take(4).joinToString("\n") { message ->
            val sender = message.fromName.ifBlank { message.fromAddress }
            "$sender: ${message.subject.ifBlank { "(без темы)" }}"
        }
        val first = fresh.first()
        val sender = first.fromName.ifBlank { first.fromAddress }.ifBlank { "Неизвестный отправитель" }
        val builder = baseBuilder(NotificationPolicy.title(fresh.size, onlyImportant), accountName)
            .setContentText("$sender: ${first.subject.ifBlank { "(без темы)" }}")
            .setStyle(NotificationCompat.BigTextStyle().bigText(lines))
        safeNotify(groupNotificationId(accountId), builder)
    }

    private fun showIndividual(message: MessageEntity, accountName: String?) {
        val sender = message.fromName.ifBlank { message.fromAddress }.ifBlank { "Неизвестный отправитель" }
        val subject = message.subject.ifBlank { "(без темы)" }
        val builder = baseBuilder(sender, accountName)
            .setContentText(subject)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$sender: $subject"))
        val id = INDIVIDUAL_NOTIFICATION_BASE + message.id.toInt()
        safeNotify(id, builder)
    }

    private fun baseBuilder(title: String, accountName: String?): NotificationCompat.Builder {
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_mail)
            .setContentTitle(title)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_EMAIL)
        if (!accountName.isNullOrBlank()) {
            builder.setSubText(accountName)
        }
        launcherIntent()?.let { intent ->
            val pending = PendingIntent.getActivity(
                context,
                100,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.setContentIntent(pending)
        }
        return builder
    }

    private fun safeNotify(id: Int, builder: NotificationCompat.Builder) {
        try {
            NotificationManagerCompat.from(context).notify(id, builder.build())
        } catch (_: SecurityException) {
            // Разрешение могли отозвать между проверкой и показом.
        }
    }

    private fun groupNotificationId(accountId: Long): Int =
        if (accountId > 0) SUMMARY_NOTIFICATION_BASE + (accountId % 8000).toInt() else NOTIFICATION_ID

    /** Проверка, что Android действительно разрешает показать уведомление. */
    fun notificationProblem(): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return "Android не разрешил MailMind показывать уведомления. Включите их в настройках " +
                "уведомлений приложения."
        }
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            return "Уведомления MailMind выключены в системных настройках Android."
        }
        val channel = manager.getNotificationChannel(CHANNEL_ID)
        if (channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE) {
            return "Канал «Новые письма» выключен в системных настройках приложения."
        }
        return null
    }

    /** Показывает тестовое уведомление и возвращает текст для показа пользователю. */
    fun testNotification(): String {
        notificationProblem()?.let { return it }
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_mail)
            .setContentTitle("Проверка уведомлений MailMind")
            .setContentText("Если вы видите это уведомление, всё работает.")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "Если вы видите это уведомление, значит Android разрешает MailMind " +
                        "показывать уведомления. Новые письма будут приходить так же.",
                ),
            )
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_EMAIL)
        launcherIntent()?.let { intent ->
            val pending = PendingIntent.getActivity(
                context,
                101,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.setContentIntent(pending)
        }
        return try {
            NotificationManagerCompat.from(context).notify(TEST_NOTIFICATION_ID, builder.build())
            "Тестовое уведомление отправлено. Проверьте шторку уведомлений."
        } catch (_: SecurityException) {
            "Android запретил показ уведомлений приложению."
        }
    }

    private fun launcherIntent(): Intent? {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
        return intent.apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
    }

    companion object {
        const val CHANNEL_ID = "important_mail"
        const val NOTIFICATION_ID = 1001
        const val TEST_NOTIFICATION_ID = 1003
        private const val SUMMARY_NOTIFICATION_BASE = 1100
        private const val INDIVIDUAL_NOTIFICATION_BASE = 100_000
    }
}
