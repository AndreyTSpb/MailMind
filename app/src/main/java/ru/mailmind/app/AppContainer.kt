package ru.mailmind.app

import android.content.Context
import ru.mailmind.app.ai.AiClassifier
import ru.mailmind.app.ai.AiClient
import ru.mailmind.app.ai.LocalClassifier
import ru.mailmind.app.ai.ReplyDraftGenerator
import ru.mailmind.app.data.AppDatabase
import ru.mailmind.app.data.SecretStore
import ru.mailmind.app.data.SettingsStore
import ru.mailmind.app.mail.MailService
import ru.mailmind.app.notifications.MailNotifier
import ru.mailmind.app.repository.AccountRepository
import ru.mailmind.app.repository.AgentRepository
import ru.mailmind.app.repository.MailRepository
import ru.mailmind.app.repository.SyncCoordinator
import ru.mailmind.app.sync.SyncScheduler
import ru.mailmind.app.sync.PushSyncController

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    val database: AppDatabase = AppDatabase.create(appContext)
    val secretStore: SecretStore = SecretStore(appContext)
    val settingsStore: SettingsStore = SettingsStore(appContext, secretStore)
    val accountRepository: AccountRepository = AccountRepository(database.accountDao(), secretStore)
    val mailService: MailService = MailService()
    val mailRepository: MailRepository = MailRepository(
        folderDao = database.folderDao(),
        messageDao = database.messageDao(),
        classificationCacheDao = database.classificationCacheDao(),
        accountRepository = accountRepository,
        settings = settingsStore,
        mailService = mailService,
        appFilesDir = appContext.filesDir,
    )
    val aiClient: AiClient = AiClient()
    val aiClassifier: AiClassifier = AiClassifier(aiClient)
    val replyDraftGenerator: ReplyDraftGenerator = ReplyDraftGenerator(aiClient)
    val localClassifier: LocalClassifier = LocalClassifier()
    val agentRepository: AgentRepository = AgentRepository(
        messageDao = database.messageDao(),
        classificationCacheDao = database.classificationCacheDao(),
        folderDao = database.folderDao(),
        accountRepository = accountRepository,
        settings = settingsStore,
        aiClassifier = aiClassifier,
        localClassifier = localClassifier,
        mailRepository = mailRepository,
    )
    val notifier: MailNotifier = MailNotifier(appContext)
    val syncCoordinator: SyncCoordinator = SyncCoordinator(
        accountRepository = accountRepository,
        mailRepository = mailRepository,
        agentRepository = agentRepository,
        settings = settingsStore,
        notifier = notifier,
        messageDao = database.messageDao(),
    )

    fun applyBackgroundSyncSetting(enabled: Boolean) {
        SyncScheduler.apply(appContext, enabled)
    }

    /** Запускает push-службу, если настройка включена, иначе останавливает её. */
    fun applyIdleSyncSetting() {
        PushSyncController.apply(appContext)
    }
}
