package ru.mailmind.app.repository

import kotlinx.coroutines.CancellationException
import ru.mailmind.app.data.MessageDao
import ru.mailmind.app.data.SettingsStore
import ru.mailmind.app.notifications.MailNotifier

data class SyncReport(
    val newCount: Int,
    val agentProcessed: Int,
    val agentMoved: Int,
    val agentError: String? = null,
)

/**
 * Объединяет синхронизацию почты и ИИ-разбор. Используется и из UI, и из WorkManager.
 */
class SyncCoordinator(
    private val accountRepository: AccountRepository,
    private val mailRepository: MailRepository,
    private val agentRepository: AgentRepository,
    private val settings: SettingsStore,
    private val notifier: MailNotifier,
    private val messageDao: MessageDao,
) {
    suspend fun syncAccount(
        accountId: Long,
        folderName: String = MailRepository.INBOX,
        includeFolders: Boolean = true,
        processAgent: Boolean = true,
        notify: Boolean = false,
    ): SyncReport {
        val outcome = mailRepository.syncFolder(
            accountId = accountId,
            folderName = folderName,
            includeFolders = includeFolders,
        )
        val shouldNotify = notify && settings.notificationsEnabled() && outcome.newMessages.isNotEmpty()
        val onlyImportant = settings.notifyOnlyImportant()
        if (shouldNotify && !onlyImportant) {
            // Не ждём ИИ: уведомление о новом письме должно прийти сразу.
            notifier.notifyNewMessages(outcome.newMessages, onlyImportant = false)
        }
        var agentProcessed = 0
        var agentMoved = 0
        var agentError: String? = null
        if (processAgent && settings.autoProcess()) {
            val agentResult = try {
                agentRepository.processPending(accountId, autoSort = settings.autoSort())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AgentResult(0, 0, 0, e.message ?: "Ошибка ИИ-обработки.", settings.aiConfig() != null)
            }
            agentProcessed = agentResult.processed
            agentMoved = agentResult.moved
            agentError = agentResult.error
        }
        if (shouldNotify && onlyImportant) {
            val fresh = messageDao.getByIds(outcome.newMessages.map { it.id })
            notifier.notifyNewMessages(fresh, onlyImportant = true)
        }
        return SyncReport(
            newCount = outcome.newMessages.size,
            agentProcessed = agentProcessed,
            agentMoved = agentMoved,
            agentError = agentError,
        )
    }

    /** Полный фоновой проход по всем ящикам. Ошибки одного ящика не останавливают остальные. */
    suspend fun syncAllBackground() {
        for (account in accountRepository.accounts()) {
            try {
                syncAccount(
                    accountId = account.id,
                    folderName = MailRepository.INBOX,
                    includeFolders = true,
                    processAgent = true,
                    notify = true,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Ошибка уже записана в lastSyncError. Продолжаем со следующим ящиком.
            }
        }
    }
}
