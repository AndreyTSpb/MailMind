package ru.mailmind.app.sync

import kotlinx.coroutines.flow.MutableStateFlow

data class PushSyncStatus(
    val running: Boolean = false,
    val connected: Int = 0,
    val total: Int = 0,
    val error: String? = null,
)

/** Текущее состояние push-службы для экрана настроек (в пределах процесса). */
object PushSyncStatusHolder {
    val state = MutableStateFlow(PushSyncStatus())
}
