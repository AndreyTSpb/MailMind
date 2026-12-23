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
import ru.mailmind.app.repository.AgentRepository

class MailNotifier(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        createChannel()
    }

    fun notifyImportant(messages: List<MessageEntity>) {
        val important = messages.filter {
            !it.isSeen && it.importance >= AgentRepository.IMPORTANT_THRESHOLD
        }.sortedByDescending { it.importance }
        if (important.isEmpty()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return

        val lines = important.take(3).joinToString("\n") { message ->
            val sender = message.fromName.ifBlank { message.fromAddress }
            "$sender: ${message.subject.ifBlank { "(без темы)" }}"
        }
        val title = if (important.size == 1) "Важное письмо" else "Важных писем: ${important.size}"
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_mail)
            .setContentTitle(title)
            .setContentText(important.first().let { "${it.fromName.ifBlank { it.fromAddress }}: ${it.subject}" })
            .setStyle(NotificationCompat.BigTextStyle().bigText(lines))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_EMAIL)
        launcherIntent()?.let { intent ->
            val pending = PendingIntent.getActivity(
                context,
                100,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.setContentIntent(pending)
        }
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, builder.build())
    }

    private fun launcherIntent(): Intent? {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
        return intent.apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Важная почта",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Уведомления о важных письмах, которые ИИ-агент оценил не ниже 70 из 100."
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "important_mail"
        const val NOTIFICATION_ID = 1001
    }
}
