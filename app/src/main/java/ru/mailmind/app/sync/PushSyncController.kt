package ru.mailmind.app.sync

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import ru.mailmind.app.MailMindApp

/** Включает/выключает foreground-службу IMAP IDLE согласно настройке. */
object PushSyncController {
    private const val TAG = "PushSyncController"

    fun apply(context: Context) {
        val app = context.applicationContext as? MailMindApp ?: return
        val intent = Intent(app, PushSyncService::class.java)
        if (!app.container.settingsStore.idleSyncEnabled()) {
            runCatching { app.stopService(intent) }
            return
        }
        try {
            ContextCompat.startForegroundService(app, intent)
        } catch (e: Exception) {
            // На Android 12+ запуск из фона может быть запрещён; при следующем
            // открытии приложения onStart повторит попытку.
            Log.w(TAG, "Не удалось запустить push-синхронизацию", e)
        }
    }

    fun stop(context: Context) {
        val app = context.applicationContext ?: return
        runCatching { app.stopService(Intent(app, PushSyncService::class.java)) }
    }
}
