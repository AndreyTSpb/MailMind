package ru.mailmind.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import ru.mailmind.app.sync.PushSyncController
import ru.mailmind.app.ui.MailMindRoot
import ru.mailmind.app.ui.theme.MailMindTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MailMindTheme { MailMindRoot() }
        }
    }

    override fun onStart() {
        super.onStart()
        // Activity видна пользователю — можно безопасно запустить foreground-службу.
        val app = application as MailMindApp
        lifecycleScope.launch {
            if (app.container.accountRepository.accounts().isNotEmpty()) {
                app.container.applyIdleSyncSetting()
            } else {
                // Без ящиков службе нечего слушать и незачем держать уведомление.
                PushSyncController.stop(this@MainActivity)
            }
        }
    }
}
