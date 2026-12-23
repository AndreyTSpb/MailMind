package ru.mailmind.app.ui.agent

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import ru.mailmind.app.AppContainer
import ru.mailmind.app.data.AccountEntity
import ru.mailmind.app.data.CategoryCount
import ru.mailmind.app.model.MailCategory
import ru.mailmind.app.repository.AgentRepository
import ru.mailmind.app.repository.MailRepository

@OptIn(ExperimentalCoroutinesApi::class)
class AgentViewModel(private val container: AppContainer) : ViewModel() {
    private val settings = container.settingsStore
    private val mailRepository = container.mailRepository
    private val agentRepository = container.agentRepository
    private val accountRepository = container.accountRepository

    val activeAccount: StateFlow<AccountEntity?> = combine(
        accountRepository.observeAccounts(),
        settings.activeAccountId,
    ) { accounts, activeId ->
        accounts.firstOrNull { it.id == activeId } ?: accounts.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val unclassifiedCount: StateFlow<Int> = activeAccount
        .map { it?.id }
        .distinctUntilChanged()
        .flatMapLatest { id ->
            if (id == null) {
                flowOf(0)
            } else {
                mailRepository.observeUnclassifiedCount(id, MailRepository.INBOX)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val localClassifiedCount: StateFlow<Int> = activeAccount
        .map { it?.id }
        .distinctUntilChanged()
        .flatMapLatest { id ->
            if (id == null) {
                flowOf(0)
            } else {
                mailRepository.observeLocalClassifiedCount(id, MailRepository.INBOX)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val categoryCounts: StateFlow<Map<MailCategory, Int>> = activeAccount
        .map { it?.id }
        .distinctUntilChanged()
        .flatMapLatest { id ->
            if (id == null) {
                flowOf(emptyList<CategoryCount>())
            } else {
                mailRepository.observeCategoryCounts(id, MailRepository.INBOX)
            }
        }
        .map { counts ->
            counts.mapNotNull { item ->
                MailCategory.fromKey(item.category)?.let { category -> category to item.count }
            }.toMap()
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val autoProcess = MutableStateFlow(settings.autoProcess())
    val autoSort = MutableStateFlow(settings.autoSort())
    val aiActive = MutableStateFlow(settings.isAiActive())
    val aiModel = MutableStateFlow(settings.aiModel())
    val processing = MutableStateFlow(false)
    val statusMessage = MutableStateFlow<String?>(null)
    val errorMessage = MutableStateFlow<String?>(null)

    fun reloadSettings() {
        autoProcess.value = settings.autoProcess()
        autoSort.value = settings.autoSort()
        aiActive.value = settings.isAiActive()
        aiModel.value = settings.aiModel()
    }

    fun setAutoProcess(value: Boolean) {
        settings.setAutoProcess(value)
        autoProcess.value = value
    }

    fun setAutoSort(value: Boolean) {
        settings.setAutoSort(value)
        autoSort.value = value
    }

    fun processNow() {
        val account = activeAccount.value ?: return
        if (processing.value) return
        processing.value = true
        errorMessage.value = null
        statusMessage.value = null
        viewModelScope.launch {
            try {
                val result = agentRepository.processPending(
                    accountId = account.id,
                    limit = AgentRepository.PROCESS_LIMIT,
                    autoSort = autoSort.value && aiActive.value,
                )
                errorMessage.value = result.error
                statusMessage.value = when {
                    result.processed == 0 && result.moved == 0 && result.error == null ->
                        "Нет писем для разбора."
                    else -> buildString {
                        append("Обработано писем: ${result.processed}")
                        if (result.moved > 0) append(", перенесено: ${result.moved}")
                        if (result.failed > 0) append(", не удалось: ${result.failed}")
                        append(".")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                statusMessage.value = null
                errorMessage.value = e.message ?: "Не удалось обработать почту."
            } finally {
                processing.value = false
            }
        }
    }
}
