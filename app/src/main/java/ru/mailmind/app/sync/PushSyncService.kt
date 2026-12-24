package ru.mailmind.app.sync

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.mailmind.app.MailMindApp
import ru.mailmind.app.data.AccountEntity
import ru.mailmind.app.mail.IdleUnsupportedException
import ru.mailmind.app.mail.ImapIdleHandle
import ru.mailmind.app.mail.MailErrors
import ru.mailmind.app.mail.MailException
import ru.mailmind.app.notifications.PushNotifier
import ru.mailmind.app.repository.MailRepository

private data class IdleAccountKey(
    val id: Long,
    val email: String,
    val imapHost: String,
    val imapPort: Int,
    val imapSecurity: String,
)

/**
 * Foreground-служба push-почты. Для каждого ящика держит одно IMAP-соединение
 * в режиме IDLE. При отключении настройки служба останавливается, а обычная
 * фоновая проверка через WorkManager продолжает работать каждые 15 минут.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PushSyncService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val stateLock = Any()
    private val connected = mutableSetOf<Long>()
    private val errors = mutableMapOf<Long, String>()
    private var totalAccounts = 0
    private var supervisor: Job? = null
    private var foregroundStarted = false
    private lateinit var app: MailMindApp
    private lateinit var notifier: PushNotifier

    override fun onCreate() {
        super.onCreate()
        app = application as MailMindApp
        notifier = PushNotifier(this)
        PushSyncStatusHolder.state.value = PushSyncStatus(running = true)
        startForegroundSafely("Подключаемся к почтовым ящикам…")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!app.container.settingsStore.idleSyncEnabled()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!foregroundStarted) {
            finish()
            return START_NOT_STICKY
        }
        ensureSupervisor()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundSafely(text: String) {
        try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
            ServiceCompat.startForeground(
                this,
                PushNotifier.NOTIFICATION_ID,
                notifier.build(text),
                type,
            )
            foregroundStarted = true
        } catch (e: Exception) {
            Log.w(TAG, "Не удалось запустить foreground-службу push-почты", e)
            foregroundStarted = false
        }
    }

    private fun ensureSupervisor() {
        if (supervisor?.isActive == true) return
        supervisor = scope.launch {
            app.container.accountRepository.observeAccounts()
                .map { accounts ->
                    accounts.map {
                        IdleAccountKey(
                            id = it.id,
                            email = it.email,
                            imapHost = it.imapHost,
                            imapPort = it.imapPort,
                            imapSecurity = it.imapSecurity,
                        )
                    }
                }
                .distinctUntilChanged()
                .collectLatest { keys ->
                    if (keys.isEmpty()) {
                        stopSelf()
                        return@collectLatest
                    }
                    synchronized(stateLock) {
                        connected.clear()
                        errors.clear()
                        totalAccounts = keys.size
                    }
                    updateNotification()
                    coroutineScope {
                        keys.forEach { key ->
                            launch { runIdleAccount(key.id) }
                        }
                    }
                }
        }
    }

    private suspend fun runIdleAccount(accountId: Long) {
        val accountRepository = app.container.accountRepository
        val mailService = app.container.mailService
        val coordinator = app.container.syncCoordinator
        var backoff = 2_000L
        while (currentCoroutineContext().isActive) {
            val account = accountRepository.getAccount(accountId) ?: return
            val password = accountRepository.password(accountId)
            if (password.isNullOrBlank()) {
                markError(account, "не найден пароль приложения")
                delay(60_000L)
                continue
            }
            val handle = ImapIdleHandle()
            val events = Channel<Unit>(Channel.CONFLATED)
            var wasReady = false
            try {
                coroutineScope {
                    val syncJob = launch {
                        for (ignored in events) {
                            delay(250L)
                            try {
                                coordinator.syncAccount(
                                    accountId = accountId,
                                    folderName = MailRepository.INBOX,
                                    includeFolders = false,
                                    processAgent = true,
                                    notify = true,
                                )
                                clearError(accountId)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                markError(account, e.message ?: "ошибка синхронизации")
                            }
                        }
                    }
                    // При отмене корутины или остановке службы закрываем сокет,
                    // чтобы разблокировать IMAPFolder.idle().
                    val closer = launch(Dispatchers.IO) {
                        try {
                            awaitCancellation()
                        } finally {
                            withContext(NonCancellable) { handle.close() }
                        }
                    }
                    try {
                        markConnecting(account)
                        mailService.idleInbox(
                            connection = account.toConnection(),
                            password = password,
                            handle = handle,
                            onReady = {
                                wasReady = true
                                markConnected(account)
                            },
                            onEvent = { events.trySend(Unit) },
                        )
                        throw MailException("Соединение IMAP IDLE закрыто сервером.")
                    } finally {
                        closer.cancel()
                        syncJob.cancel()
                        handle.close()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IdleUnsupportedException) {
                markError(account, "IMAP IDLE не поддерживается — проверка по расписанию")
                return
            } catch (e: Exception) {
                markError(account, MailErrors.userMessage(e))
                if (wasReady) {
                    backoff = 2_000L
                } else {
                    backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
                }
                delay(backoff)
            }
        }
    }

    private fun markConnecting(account: AccountEntity) {
        synchronized(stateLock) {
            connected.remove(account.id)
            errors.remove(account.id)
        }
        updateNotification()
    }

    private fun markConnected(account: AccountEntity) {
        synchronized(stateLock) {
            connected.add(account.id)
            errors.remove(account.id)
        }
        updateNotification()
    }

    private fun clearError(accountId: Long) {
        val changed = synchronized(stateLock) { errors.remove(accountId) != null }
        if (changed) updateNotification()
    }

    private fun markError(account: AccountEntity, message: String) {
        synchronized(stateLock) {
            connected.remove(account.id)
            errors[account.id] = "${account.email}: $message"
        }
        updateNotification()
    }

    private fun updateNotification() {
        val (snapshot, text) = synchronized(stateLock) {
            val firstError = errors.values.firstOrNull()
            val latestError = errors.values.lastOrNull()
            val title = when {
                totalAccounts == 0 -> "Нет подключённых почтовых ящиков."
                firstError != null && connected.isEmpty() ->
                    "Нет соединения с почтой. $firstError"
                firstError != null ->
                    "Подключено ${connected.size} из $totalAccounts. Ошибка: $firstError"
                connected.size >= totalAccounts ->
                    "Push-синхронизация активна. Ящиков: $totalAccounts."
                else -> "Подключаемся… $connected.size из $totalAccounts."
            }
            PushSyncStatus(
                running = true,
                connected = connected.size,
                total = totalAccounts,
                error = latestError,
            ) to title
        }
        PushSyncStatusHolder.state.value = snapshot
        notifier.update(text.take(500))
    }

    override fun onDestroy() {
        supervisor = null
        scope.cancel()
        PushSyncStatusHolder.state.value = PushSyncStatus()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun finish() {
        stopSelf()
    }

    companion object {
        private const val TAG = "PushSyncService"
        private const val MAX_BACKOFF_MS = 60_000L
    }
}
