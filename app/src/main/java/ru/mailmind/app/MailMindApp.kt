package ru.mailmind.app

import android.app.Application
import ru.mailmind.app.sync.SyncScheduler

class MailMindApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        if (container.settingsStore.backgroundSync()) {
            SyncScheduler.schedule(this)
        }
    }
}
